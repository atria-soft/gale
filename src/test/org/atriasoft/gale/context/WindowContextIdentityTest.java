package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowIcons;
import org.atriasoft.gale.window.WindowIdentity;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The name and the icon of the application through a context: read only by a window that shows an icon, rendered off the GUI
 * thread when they change while it runs, forgotten when the run ends.
 */
@Timeout(60)
@ExtendWith(FacadeModeGuard.class)
class WindowContextIdentityTest {
	/** What a window recorded of what the context gave it. */
	private static final class Seen {
		final AtomicReference<WindowConfig> config = new AtomicReference<>();
		final List<List<BufferedImage>> icons = new CopyOnWriteArrayList<>();
		final List<String> iconThreads = new CopyOnWriteArrayList<>();
	}

	/** A headless window that says whether it shows an icon and records the config and the icons it is given. */
	private static WindowBackend window(final boolean usesIcons, final Seen seen) {
		final HeadlessWindow real = new HeadlessWindow();
		return (WindowBackend) Proxy.newProxyInstance(WindowBackend.class.getClassLoader(), new Class<?>[] { WindowBackend.class },
				(proxy, method, args) -> {
					switch (method.getName()) {
					case "usesIcons":
						return usesIcons;
					case "setIcons":
						seen.iconThreads.add(Thread.currentThread().getName());
						@SuppressWarnings("unchecked")
						final List<BufferedImage> given = (List<BufferedImage>) args[0];
						seen.icons.add(given);
						return null;
					case "open":
						seen.config.set((WindowConfig) args[0]);
						break;
					default:
						break;
					}
					try {
						return method.invoke(real, args);
					} catch (final InvocationTargetException ex) {
						throw ex.getCause();
					}
				});
	}

	/** Stops at its third frame; asks the icons it is given, one after the other, and waits for each to reach the window. */
	private static final class IconApplication extends GaleApplication {
		private final Seen seen;
		private final Uri[] changes;
		private int drawn = 0;

		IconApplication(final Seen seen, final Uri... changes) {
			this.seen = seen;
			this.changes = changes;
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.drawn++;
			if (this.drawn <= this.changes.length) {
				setIcon(this.changes[this.drawn - 1]);
			}
			if (this.seen.icons.size() >= this.changes.length && this.drawn >= 3) {
				context.stop(0);
				return;
			}
			if (this.seen.icons.size() < this.drawn && this.drawn <= this.changes.length) {
				// give the worker the time to render and the GUI thread to receive
				try {
					Thread.sleep(50);
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}
			markDrawingIsNeeded();
		}
	}

	@AfterEach
	void forget() {
		WindowIdentity.clear();
	}

	private static Uri svg() {
		Gale.init();
		return new Uri("DATA", "window/icon.svg", "gale");
	}

	@Test
	void aWindowWithoutIconsIsGivenTheNameButNotTheIconFile() {
		final Seen seen = new Seen();
		Gale.setApplicationName("Showcase");
		Gale.setIcon(WindowContextIdentityTest.svg());
		final IconApplication application = new IconApplication(seen);
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), WindowContextIdentityTest.window(false, seen)).run());
		assertEquals("Showcase", seen.config.get().applicationName());
		assertTrue(seen.config.get().icons().isEmpty(), "no file read for a window that shows no icon");
		assertTrue(seen.icons.isEmpty());
	}

	@Test
	void aWindowWithIconsGetsThemAtOpeningThenOffTheGuiThreadWhileItRuns() {
		final Seen seen = new Seen();
		Gale.setIcon(WindowContextIdentityTest.svg());
		final IconApplication application = new IconApplication(seen, WindowContextIdentityTest.svg(), null);
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), WindowContextIdentityTest.window(true, seen)).run());
		assertEquals(WindowIcons.SIZES.size(), seen.config.get().icons().size(), "the icon of the opening");
		assertEquals(2, seen.icons.size());
		assertEquals(WindowIcons.SIZES.size(), seen.icons.get(0).size(), "the icon changed while it runs");
		assertTrue(seen.icons.get(1).isEmpty(), "null takes the icon off");
		for (final String thread : seen.iconThreads) {
			assertNotEquals("galeIcons", thread, "the window gets the images on the GUI thread, not on the worker");
		}
	}

	@Test
	void theNameAndTheIconAreForgottenWhenTheRunEnds() {
		final Seen seen = new Seen();
		Gale.setApplicationName("Showcase");
		Gale.setIcon(WindowContextIdentityTest.svg());
		new WindowContext(new IconApplication(seen), new String[0], new NullBackendProvider(), WindowContextIdentityTest.window(false, seen)).run();
		assertNull(WindowIdentity.applicationName());
		assertNull(WindowIdentity.icon());
		// a run that follows does not inherit them
		final Seen next = new Seen();
		new WindowContext(new IconApplication(next), new String[0], new NullBackendProvider(), WindowContextIdentityTest.window(true, next)).run();
		assertNull(next.config.get().applicationName());
		assertTrue(next.config.get().icons().isEmpty());
	}
}
