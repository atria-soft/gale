package org.atriasoft.gale.window.pick;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Picks a color through the freedesktop portal, {@code org.freedesktop.portal.Screenshot.PickColor}: the desktop shows its own
 * picker over the whole screen, which is the only way under Wayland. The call is made on a connection of our own to the
 * session bus ({@link PortalBus}, dbus-java) that stays open until the {@code Response} signal comes: the portal closes the
 * requests of a caller that disconnects, so a {@code gdbus call} (which exits at the reply) would cancel the pick at once.
 * Closing the connection is also how a cancel ends the request.
 *
 * <p>The documented order of the portals is kept: the listening for {@code Request.Response} on the path of the request (made
 * known by the {@code handle_token}) is set <em>before</em> {@code PickColor} is called, so a quick answer is not lost, and
 * only a signal sent by the process that owns the portal is read.</p>
 *
 * <p>Without a session bus, or when the portal is there but cannot be used (no {@code Screenshot} interface or no
 * {@code PickColor}, a service that does not start, an error or no reply to the call), the result is
 * {@link ColorPickResult#unsupported()}: the next way of the chain takes over. Once the portal has given a request, no answer
 * within the timeout ({@value #DEFAULT_TIMEOUT_SECONDS} seconds, the property {@code gale.pick.timeoutSeconds}) ends as a
 * cancel.</p>
 */
public final class PortalScreenPicker implements ScreenPicker {
	private static final Logger LOGGER = LoggerFactory.getLogger(PortalScreenPicker.class);
	/** How long the user may take, by default. */
	static final int DEFAULT_TIMEOUT_SECONDS = 300;
	private static final String REQUEST_PREFIX = "/org/freedesktop/portal/desktop/request/";

	private final PortalBusFactory factory;
	private final Duration timeout;

	/**
	 * The portal of the session bus named by the environment of this process. {@code -Dgale.pick.portal=false} turns it off
	 * (the next way of the chain is then used).
	 */
	public PortalScreenPicker() {
		this(Boolean.parseBoolean(System.getProperty("gale.pick.portal", "true"))
				? DBusPortalBus.factory(DBusPortalBus.sessionBusAddress(System.getenv(), DBusPortalBus.currentUserId()))
				: DBusPortalBus.factory(null),
				Duration.ofSeconds(Integer.getInteger("gale.pick.timeoutSeconds", DEFAULT_TIMEOUT_SECONDS)));
	}

	/**
	 * A picker on a given bus (tests make a fake one).
	 * @param factory where the bus is
	 * @param timeout how long to wait for the user
	 */
	PortalScreenPicker(final PortalBusFactory factory, final Duration timeout) {
		this.factory = factory;
		this.timeout = timeout;
	}

	/**
	 * The object path of the request that a call with a token makes, as the portals document it: the unique name of the
	 * caller without its colon and with underscores for the dots, then the token.
	 * @param uniqueName the unique name of the connection, like {@code :1.42}
	 * @param token the {@code handle_token}
	 * @return {@code /org/freedesktop/portal/desktop/request/1_42/token}
	 */
	static String requestPath(final String uniqueName, final String token) {
		final String sender = (uniqueName.startsWith(":") ? uniqueName.substring(1) : uniqueName).replace('.', '_');
		return REQUEST_PREFIX + sender + "/" + token;
	}

	@Override
	public boolean isSupported() {
		return this.factory.isAvailable();
	}

	@Override
	public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
		final OneShot once = new OneShot(onResult);
		if (!isSupported()) {
			once.accept(ColorPickResult.unsupported());
			return ColorPickHandle.NONE;
		}
		final Run run = new Run(once);
		final Thread thread = new Thread(run::run, "gale-pick-portal");
		thread.setDaemon(true);
		thread.start();
		return run;
	}

	/** One pick under way, on its thread; the handle that stops it. */
	private final class Run implements ColorPickHandle {
		private final OneShot once;
		/** What the thread waits on: the signals, and the stop of a cancel. */
		private final BlockingQueue<PortalReply> replies = new LinkedBlockingQueue<>();
		private PortalBus bus;
		private boolean cancelled = false;

		Run(final OneShot once) {
			this.once = once;
		}

		@Override
		public void cancel() {
			final PortalBus current;
			synchronized (this) {
				this.cancelled = true;
				current = this.bus;
			}
			if (current != null) {
				current.close();
			}
			this.once.accept(ColorPickResult.cancelled());
			// wakes the thread that waits
			this.replies.add(new PortalReply("", -1, Map.of()));
		}

		private synchronized boolean isCancelled() {
			return this.cancelled;
		}

		void run() {
			final PortalBus opened;
			try {
				opened = PortalScreenPicker.this.factory.open();
			} catch (final PortalBusException ex) {
				// the bus itself cannot be reached: nothing to pick with here
				LOGGER.info("the session bus cannot be used: {}", ex.getMessage());
				this.once.accept(ColorPickResult.unsupported());
				return;
			}
			synchronized (this) {
				this.bus = opened;
			}
			try (PortalBus connected = opened) {
				if (isCancelled()) {
					return;
				}
				final String owner;
				final String handle;
				try {
					owner = connected.portalOwner();
					final String token = "gale" + Long.toHexString(ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE);
					final String expected = requestPath(connected.uniqueName(), token);
					// listen first: the answer may come before the reply of the call
					connected.subscribeResponse(owner, expected, this.replies::add);
					handle = connected.pickColor(token);
					if (!expected.equals(handle)) {
						// a portal that did not follow the token: listen on the path it gave
						connected.subscribeResponse(owner, handle, this.replies::add);
					}
				} catch (final PortalBusException ex) {
					// the portal is there but gave no request: the next way may work
					if (isCancelled()) {
						this.once.accept(ColorPickResult.cancelled());
					} else {
						LOGGER.info("the portal cannot pick a color: {}", ex.getMessage());
						this.once.accept(ColorPickResult.unsupported());
					}
					return;
				}
				waitForResponse(owner);
			} catch (final Throwable ex) {
				if (isCancelled()) {
					// a closed connection under the thread that waited: the cancel closed it
					this.once.accept(ColorPickResult.cancelled());
				} else {
					LOGGER.warn("the portal pick failed", ex);
					this.once.accept(ColorPickResult.failed(String.valueOf(ex.getMessage())));
				}
			}
		}

		private void waitForResponse(final String owner) throws InterruptedException {
			final long deadline = System.nanoTime() + PortalScreenPicker.this.timeout.toNanos();
			while (true) {
				final PortalReply reply = this.replies.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
				if (reply == null) {
					LOGGER.info("the portal gave no color in {} s: counted as a cancel", PortalScreenPicker.this.timeout.toSeconds());
					this.once.accept(ColorPickResult.cancelled());
					return;
				}
				if (isCancelled()) {
					return;
				}
				if (!owner.equals(reply.sender())) {
					LOGGER.warn("a response of {} to the request of the portal {} is ignored", reply.sender(), owner);
					continue;
				}
				this.once.accept(PortalResponse.parse(reply));
				return;
			}
		}
	}
}
