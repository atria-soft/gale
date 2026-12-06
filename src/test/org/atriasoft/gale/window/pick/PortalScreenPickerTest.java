package org.atriasoft.gale.window.pick;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The portal picker against a fake {@link PortalBus} (no real D-Bus; {@code DBusPortalBusTest} runs the real library on a
 * private bus): the order of the calls, what it makes of each answer, each way the portal can be unusable, and how a cancel or
 * a silence ends.
 */
@Timeout(30)
class PortalScreenPickerTest {
	private static final String PORTAL_OWNER = ":1.7";
	private static final String ME = ":1.42";

	/** A bus that records its calls and plays what the test gives it. */
	private static final class FakePortalBus implements PortalBus {
		final List<String> calls = new CopyOnWriteArrayList<>();
		final CountDownLatch closed = new CountDownLatch(1);
		PortalBusException ownerFailure;
		PortalBusException subscribeFailure;
		PortalBusException pickFailure;
		/** The path the portal answers to the call; null for the one a portal that follows the token gives. */
		String answeredPath;
		/** Played during the call to PickColor, once the request exists (the answer may come before the reply). */
		Consumer<FakePortalBus> duringPick = bus -> {
		};
		private Consumer<PortalReply> listener;
		private String token;

		@Override
		public String uniqueName() {
			return ME;
		}

		@Override
		public String portalOwner() throws PortalBusException {
			this.calls.add("portalOwner");
			if (this.ownerFailure != null) {
				throw this.ownerFailure;
			}
			return PORTAL_OWNER;
		}

		@Override
		public void subscribeResponse(final String sender, final String requestPath, final Consumer<PortalReply> onReply)
				throws PortalBusException {
			this.calls.add("subscribe " + sender + " " + requestPath);
			if (this.subscribeFailure != null) {
				throw this.subscribeFailure;
			}
			this.listener = onReply;
		}

		@Override
		public String pickColor(final String requestToken) throws PortalBusException {
			this.calls.add("pickColor");
			this.token = requestToken;
			if (this.pickFailure != null) {
				throw this.pickFailure;
			}
			this.duringPick.accept(this);
			return this.answeredPath != null ? this.answeredPath : PortalScreenPicker.requestPath(ME, requestToken);
		}

		/** The portal answers, as its owner does. */
		void respond(final long code, final double red, final double green, final double blue) {
			emit(PORTAL_OWNER, code, red, green, blue);
		}

		void emit(final String sender, final long code, final double red, final double green, final double blue) {
			this.listener.accept(new PortalReply(sender, code, Map.of("color", List.of(red, green, blue))));
		}

		@Override
		public void close() {
			this.closed.countDown();
		}

		String token() {
			return this.token;
		}
	}

	private static PortalBusFactory factory(final FakePortalBus bus) {
		return new PortalBusFactory() {
			@Override
			public boolean isAvailable() {
				return true;
			}

			@Override
			public PortalBus open() {
				return bus;
			}
		};
	}

	private static ColorPickResult await(final CompletableFuture<ColorPickResult> future) throws Exception {
		return future.get(10, TimeUnit.SECONDS);
	}

	private static PortalScreenPicker on(final FakePortalBus bus, final Duration timeout) {
		return new PortalScreenPicker(factory(bus), timeout);
	}

	@Test
	void theResponseIsListenedForBeforePickColorIsCalled() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		bus.duringPick = fake -> fake.respond(0, 1.0, 0.5, 0.0);
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		on(bus, Duration.ofSeconds(20)).pick(result::complete);
		final ColorPickResult picked = await(result);
		assertTrue(picked.isPicked());
		assertEquals(new Color(1.0f, 0.5f, 0.0f, 1.0f), picked.color());
		assertEquals(3, bus.calls.size());
		assertEquals("portalOwner", bus.calls.get(0));
		assertEquals("subscribe " + PORTAL_OWNER + " " + PortalScreenPicker.requestPath(ME, bus.token()), bus.calls.get(1));
		assertEquals("pickColor", bus.calls.get(2));
		assertTrue(bus.token().startsWith("gale"));
		assertTrue(bus.closed.await(10, TimeUnit.SECONDS), "the connection stays open after the answer");
	}

	@Test
	void theRequestPathFollowsThePortalRules() {
		assertEquals("/org/freedesktop/portal/desktop/request/1_42/gale1", PortalScreenPicker.requestPath(":1.42", "gale1"));
	}

	@Test
	void aSignalNotSentByThePortalIsIgnored() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		bus.duringPick = fake -> {
			fake.emit(":1.99", 0, 1.0, 1.0, 1.0);
			fake.respond(0, 0.0, 0.0, 1.0);
		};
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		on(bus, Duration.ofSeconds(20)).pick(result::complete);
		assertEquals(new Color(0.0f, 0.0f, 1.0f, 1.0f), await(result).color());
	}

	@Test
	void aPortalThatDoesNotFollowTheTokenIsListenedForOnItsOwnPath() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		bus.answeredPath = "/org/freedesktop/portal/desktop/request/1_42/other";
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		on(bus, Duration.ofMillis(300)).pick(result::complete);
		assertEquals(ColorPickResult.Status.CANCELLED, await(result).status());
		assertEquals(4, bus.calls.size());
		assertEquals("subscribe " + PORTAL_OWNER + " " + bus.answeredPath, bus.calls.get(3));
	}

	@Test
	void theUserCancelsInThePortal() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		bus.duringPick = fake -> fake.respond(1, 0, 0, 0);
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		on(bus, Duration.ofSeconds(20)).pick(result::complete);
		assertEquals(ColorPickResult.Status.CANCELLED, await(result).status());
	}

	@Test
	void thePortalEndsTheRequestWithAnotherCode() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		bus.duringPick = fake -> fake.respond(2, 0, 0, 0);
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		on(bus, Duration.ofSeconds(20)).pick(result::complete);
		final ColorPickResult failed = await(result);
		assertEquals(ColorPickResult.Status.FAILED, failed.status());
		assertTrue(failed.message().contains("code 2"));
	}

	@Test
	void aCancelByTheApplicationClosesTheConnectionSoThePortalClosesTheRequest() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		final CompletableFuture<Boolean> asked = new CompletableFuture<>();
		bus.duringPick = fake -> asked.complete(true);
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		final ColorPickHandle handle = on(bus, Duration.ofSeconds(20)).pick(result::complete);
		assertTrue(asked.get(10, TimeUnit.SECONDS));
		handle.cancel();
		handle.cancel();
		assertEquals(ColorPickResult.Status.CANCELLED, await(result).status());
		assertTrue(bus.closed.await(10, TimeUnit.SECONDS), "the connection stays open after a cancel");
	}

	@Test
	void noAnswerInTimeCountsAsACancel() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		on(bus, Duration.ofMillis(300)).pick(result::complete);
		assertEquals(ColorPickResult.Status.CANCELLED, await(result).status());
		assertTrue(bus.closed.await(10, TimeUnit.SECONDS));
	}

	@Test
	void aPortalThatIsThereButCannotBeUsedIsUnsupportedSoTheNextWayTakesOver() throws Exception {
		// no reply in time, NoReply, TimedOut, Spawn.* and ServiceUnknown all reach the picker as an error of the call
		final FakePortalBus noPickColor = new FakePortalBus();
		noPickColor.pickFailure = new PortalBusException("the portal has no color picker: No reply within specified time");
		final FakePortalBus noOwner = new FakePortalBus();
		noOwner.ownerFailure = new PortalBusException("no portal on the session bus");
		final FakePortalBus noListening = new FakePortalBus();
		noListening.subscribeFailure = new PortalBusException("cannot listen for the answer of the portal");
		for (final FakePortalBus bus : List.of(noPickColor, noOwner, noListening)) {
			final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
			on(bus, Duration.ofSeconds(20)).pick(result::complete);
			assertEquals(ColorPickResult.Status.UNSUPPORTED, await(result).status());
			assertTrue(bus.closed.await(10, TimeUnit.SECONDS));
		}
	}

	@Test
	void aPortalThatCannotBeUsedHandsOverToTheFallbackOfTheChain() throws Exception {
		final FakePortalBus bus = new FakePortalBus();
		bus.pickFailure = new PortalBusException("Spawn.ChildExited");
		final List<String> started = new ArrayList<>();
		final ScreenPicker fallback = new ScreenPicker() {
			@Override
			public boolean isSupported() {
				return true;
			}

			@Override
			public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
				started.add("fallback");
				onResult.accept(ColorPickResult.pickedRgb(0x336699));
				return ColorPickHandle.NONE;
			}
		};
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		new ChainedScreenPicker(List.of(on(bus, Duration.ofSeconds(20)), fallback)).pick(result::complete);
		assertTrue(await(result).isPicked());
		assertEquals(List.of("fallback"), started);
	}

	@Test
	void aBusThatCannotBeOpenedIsUnsupported() throws Exception {
		final PortalBusFactory gone = new PortalBusFactory() {
			@Override
			public boolean isAvailable() {
				return true;
			}

			@Override
			public PortalBus open() throws PortalBusException {
				throw new PortalBusException("the session bus cannot be used");
			}
		};
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		new PortalScreenPicker(gone, Duration.ofSeconds(1)).pick(result::complete);
		assertEquals(ColorPickResult.Status.UNSUPPORTED, await(result).status());
	}

	@Test
	void noBusMeansUnsupportedWithoutAThread() throws Exception {
		final PortalScreenPicker none = new PortalScreenPicker(DBusPortalBus.factory(null), Duration.ofSeconds(1));
		assertFalse(none.isSupported());
		final CompletableFuture<ColorPickResult> result = new CompletableFuture<>();
		none.pick(result::complete);
		assertEquals(ColorPickResult.Status.UNSUPPORTED, await(result).status());
		assertFalse(new PortalScreenPicker(DBusPortalBus.factory("unix:path=/nonexistent/gale/bus"), Duration.ofSeconds(1))
				.isSupported());
	}

	@Test
	void theSessionBusAddressComesFromTheEnvironmentThenFromTheRuntimeDirectory(@TempDir final Path runtime) throws Exception {
		assertEquals("unix:abstract=/tmp/dbus-x,guid=1",
				DBusPortalBus.sessionBusAddress(Map.of("DBUS_SESSION_BUS_ADDRESS", "unix:abstract=/tmp/dbus-x,guid=1"), 1000));
		assertNull(DBusPortalBus.sessionBusAddress(Map.of("XDG_RUNTIME_DIR", runtime.toString()), 1000));
		Files.createFile(runtime.resolve("bus"));
		assertEquals("unix:path=" + runtime.resolve("bus"),
				DBusPortalBus.sessionBusAddress(Map.of("XDG_RUNTIME_DIR", runtime.toString(), "DBUS_SESSION_BUS_ADDRESS", " "), 1000));
		assertNull(DBusPortalBus.sessionBusAddress(Map.of(), -1));
	}

	@Test
	void anAddressIsUsableWhenItsSocketIsThereOrItsKindCannotBeChecked(@TempDir final Path dir) throws Exception {
		final Path socket = Files.createFile(dir.resolve("bus"));
		assertTrue(DBusPortalBus.isUsable("unix:path=" + socket + ",guid=1"));
		assertTrue(DBusPortalBus.isUsable("unix:abstract=/tmp/dbus-x"));
		assertTrue(DBusPortalBus.isUsable("tcp:host=localhost,port=1"));
		assertFalse(DBusPortalBus.isUsable("unix:path=" + dir.resolve("missing")));
		assertFalse(DBusPortalBus.isUsable(null));
		assertFalse(DBusPortalBus.isUsable(" "));
	}
}
