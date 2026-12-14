package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntFunction;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;
import org.atriasoft.gale.window.WindowIdentity;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The window a context opens (lot S1.7): a window that was only preferred and fails to open is replaced by the default window of the
 * API with one WARN, a window that was asked for is not; the preference of the application over the one of {@code Gale}; a
 * preference that comes after the choice is told.
 */
@Timeout(60)
class WindowContextFallbackTest {
	/** The window a fake provider makes: it fails at its opening, or is a headless one, and counts its closings. */
	private static final class Made {
		final AtomicInteger opened = new AtomicInteger();
		final AtomicInteger closed = new AtomicInteger();
		final AtomicInteger created = new AtomicInteger();
		final AtomicReference<WindowBackend> window = new AtomicReference<>();
		final List<WindowBackend> windows = new ArrayList<>();
		/** False: the window opens without a surface (the headless one has none for OpenGL), for a test that only looks at which window opens. */
		boolean surface = true;
	}

	private static WindowBackendProvider provider(final String name, final RuntimeException failure, final Made made) {
		return WindowContextFallbackTest.numberedProvider(name, number -> failure, made);
	}

	/** @param failures the failure of the opening of the window number n (0 for the first one made), null for none */
	private static WindowBackendProvider numberedProvider(final String name, final IntFunction<RuntimeException> failures, final Made made) {
		return new WindowBackendProvider() {
			@Override
			public String name() {
				return name;
			}

			@Override
			public int priority() {
				return 100;
			}

			@Override
			public boolean supports(final RenderApi api) {
				return true;
			}

			@Override
			public WindowBackend create() {
				final RuntimeException failure = failures.apply(made.created.getAndIncrement());
				final HeadlessWindow real = new HeadlessWindow();
				final WindowBackend window = (WindowBackend) Proxy.newProxyInstance(WindowBackend.class.getClassLoader(),
						new Class<?>[] { WindowBackend.class }, (proxy, method, args) -> {
							switch (method.getName()) {
							case "name":
								return name;
							case "open":
								made.opened.incrementAndGet();
								if (failure != null) {
									throw failure;
								}
								if (!made.surface) {
									return null;
								}
								break;
							case "close":
								made.closed.incrementAndGet();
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
				made.window.set(window);
				made.windows.add(window);
				return window;
			}
		};
	}

	/** Stops at its first frame. */
	private static final class StopApplication extends GaleApplication {
		@Override
		public void onDraw(final GaleContext context) {
			context.stop(0);
		}
	}

	/** What a logger said while a test ran. */
	private static final class Watch implements AutoCloseable {
		private final Logger logger;
		final ListAppender<ILoggingEvent> events = new ListAppender<>();

		Watch(final Class<?> source) {
			this.logger = (Logger) LoggerFactory.getLogger(source);
			this.events.start();
			this.logger.addAppender(this.events);
		}

		List<String> lines(final Level level) {
			final List<String> lines = new ArrayList<>();
			for (final ILoggingEvent event : this.events.list) {
				if (event.getLevel() == level) {
					lines.add(event.getFormattedMessage());
				}
			}
			return lines;
		}

		@Override
		public void close() {
			this.logger.detachAppender(this.events);
		}
	}

	@AfterEach
	void forget() {
		WindowIdentity.clear();
	}

	private static final RenderBackendProvider NONE = new NullBackendProvider();

	@Test
	void aPreferredWindowThatFailsToOpenAfterItsProbeIsReplacedByTheDefaultWindowWithOneWarning() {
		final Made sdl = new Made();
		final Made headless = new Made();
		final Backends.Selection selection = new Backends.Selection(WindowContextFallbackTest.NONE,
				WindowContextFallbackTest.provider("sdl", new RenderException("sdl", "SDL_CreateWindow failed: no OpenGL here", ""), sdl),
				WindowContextFallbackTest.provider("headless", null, headless));
		final WindowContext context;
		try (Watch warnings = new Watch(WindowContext.class)) {
			context = WindowContext.create(new StopApplication(), new String[0], preferred -> selection);
			assertEquals(1, warnings.lines(Level.WARN).size(), warnings.lines(Level.WARN).toString());
			final String line = warnings.lines(Level.WARN).get(0);
			assertTrue(line.contains("window 'sdl' failed to open") && line.contains("no OpenGL here")
					&& line.contains("the window 'headless'") && line.contains("-Dgale.window=NAME"), line);
			assertEquals(List.of(), warnings.lines(Level.ERROR));
		}
		assertEquals(1, sdl.opened.get());
		assertEquals(1, sdl.closed.get(), "the failed window is closed before the other opens");
		assertEquals(1, headless.opened.get());
		assertSame(headless.window.get(), context.getWindow());
		assertEquals(0, context.run());
	}

	@Test
	void aPreferredWindowOfVulkanThatFailsToOpenGivesTheWindowOfTheNextBackendNeverVulkanInTheFallbackWindow() {
		final Made sdl = new Made();
		final Made fallback = new Made();
		final RenderBackendProvider vulkan = new RenderBackendProvider() {
			@Override
			public String name() {
				return "vulkan";
			}

			@Override
			public int priority() {
				return 200;
			}

			@Override
			public RenderApi api() {
				return RenderApi.VULKAN;
			}

			@Override
			public org.atriasoft.gale.render.RenderDevice create(final WindowBackend window) {
				throw new AssertionError("Vulkan must not be made in the fallback window");
			}
		};
		final Backends.Selection selection = new Backends.Selection(vulkan,
				WindowContextFallbackTest.provider("sdl", new RenderException("sdl", "SDL_CreateWindow failed: no display", ""), sdl),
				WindowContextFallbackTest.provider("headless", null, fallback), WindowContextFallbackTest.NONE);
		try (Watch warnings = new Watch(WindowContext.class)) {
			final WindowContext context = WindowContext.create(new StopApplication(), new String[0], preferred -> selection);
			assertEquals(1, warnings.lines(Level.WARN).size(), warnings.lines(Level.WARN).toString());
			final String line = warnings.lines(Level.WARN).get(0);
			assertTrue(line.contains("window 'sdl' failed to open") && line.contains("the window 'headless' (NONE) is used instead")
					&& line.contains("with the render backend 'null' in place of 'vulkan'"), line);
			assertSame(fallback.window.get(), context.getWindow());
			assertEquals(0, context.run());
		}
		assertEquals(1, sdl.closed.get());
	}

	@Test
	void aVulkanWindowThatFailsToOpenIsRetriedInAnotherWindowOfTheSameSdlProviderWithOpenGl() {
		// the S5.4 case: the default window of Vulkan and the default window of OpenGL are the same provider (SDL3's), so the fallback
		// is that provider again, a new window, with the backend of OpenGL in place of Vulkan
		final Made sdl = new Made();
		sdl.surface = false;
		final RenderBackendProvider vulkan = WindowContextFallbackTest.fakeBackend("vulkan", 200, RenderApi.VULKAN);
		final RenderBackendProvider gl = WindowContextFallbackTest.fakeBackend("gl", 100, RenderApi.OPENGL);
		final WindowBackendProvider provider = WindowContextFallbackTest.numberedProvider("sdl",
				number -> number == 0 ? new RenderException("sdl", "SDL_CreateWindow failed: no Vulkan surface", "") : null, sdl);
		final Backends.Selection selection = new Backends.Selection(vulkan, provider, provider, gl);
		final WindowContext context;
		try (Watch warnings = new Watch(WindowContext.class)) {
			context = WindowContext.create(new StopApplication(), new String[0], preferred -> selection);
			assertEquals(1, warnings.lines(Level.WARN).size(), warnings.lines(Level.WARN).toString());
			final String line = warnings.lines(Level.WARN).get(0);
			assertTrue(line.contains("window 'sdl' failed to open") && line.contains("no Vulkan surface") && line.contains("the window 'sdl' (OPENGL) is used instead")
					&& line.contains("with the render backend 'gl' in place of 'vulkan'"), line);
			assertEquals(List.of(), warnings.lines(Level.ERROR));
		}
		assertEquals(2, sdl.created.get(), "a new window of the same provider");
		assertEquals(2, sdl.opened.get());
		assertEquals(1, sdl.closed.get(), "the failed window is closed before the new one opens");
		assertNotSame(sdl.windows.get(0), sdl.windows.get(1));
		assertSame(sdl.windows.get(1), context.getWindow());
	}

	private static RenderBackendProvider fakeBackend(final String name, final int priority, final RenderApi api) {
		return new RenderBackendProvider() {
			@Override
			public String name() {
				return name;
			}

			@Override
			public int priority() {
				return priority;
			}

			@Override
			public RenderApi api() {
				return api;
			}

			@Override
			public org.atriasoft.gale.render.RenderDevice create(final WindowBackend window) {
				throw new AssertionError("no device is made here");
			}
		};
	}

	@Test
	void aWindowThatWasAskedForIsNeverReplacedAndItsFailureNamesTheOtherWindows() {
		final Made sdl = new Made();
		final RuntimeException failure = new RenderException("sdl", "SDL_CreateWindow failed: no OpenGL here", "");
		final Backends.Selection selection = new Backends.Selection(WindowContextFallbackTest.NONE,
				WindowContextFallbackTest.provider("sdl", failure, sdl), null);
		try (Watch warnings = new Watch(WindowContext.class)) {
			final RuntimeException thrown = assertThrows(RenderException.class,
					() -> WindowContext.create(new StopApplication(), new String[0], preferred -> selection));
			assertSame(failure, thrown);
			assertEquals(List.of(), warnings.lines(Level.WARN));
			assertEquals(1, warnings.lines(Level.ERROR).size(), warnings.lines(Level.ERROR).toString());
			assertTrue(warnings.lines(Level.ERROR).get(0).contains("'sdl' cannot open") && warnings.lines(Level.ERROR).get(0).contains("no OpenGL here"),
					warnings.lines(Level.ERROR).get(0));
		}
		assertEquals(1, sdl.closed.get());
	}

	@Test
	void aFailedFallbackThrowsItsOwnFailureWithTheFirstOneSuppressed() {
		final RenderException first = new RenderException("sdl", "SDL_CreateWindow failed", "");
		final IllegalStateException second = new IllegalStateException("no display either");
		final Backends.Selection selection = new Backends.Selection(WindowContextFallbackTest.NONE,
				WindowContextFallbackTest.provider("sdl", first, new Made()), WindowContextFallbackTest.provider("headless", second, new Made()));
		GaleContext.setContext(null);
		final IllegalStateException thrown = assertThrows(IllegalStateException.class,
				() -> WindowContext.create(new StopApplication(), new String[0], preferred -> selection));
		assertSame(second, thrown);
		assertEquals(List.of(first), List.of(thrown.getSuppressed()));
		// the failed contexts leave nothing behind: no static context
		assertNull(GaleContext.getContext());
	}

	@Test
	void theWindowThatOpensIsTheOneOfTheSelectionWhenNothingFails() {
		final Made sdl = new Made();
		final Made headless = new Made();
		final Backends.Selection selection = new Backends.Selection(WindowContextFallbackTest.NONE,
				WindowContextFallbackTest.provider("sdl", null, sdl), WindowContextFallbackTest.provider("headless", null, headless));
		try (Watch warnings = new Watch(WindowContext.class)) {
			final WindowContext context = WindowContext.create(new StopApplication(), new String[0], preferred -> selection);
			assertSame(sdl.window.get(), context.getWindow());
			assertNotSame(headless.window.get(), context.getWindow());
			assertEquals(List.of(), warnings.lines(Level.WARN));
			context.run();
		}
		assertEquals(0, headless.opened.get());
	}

	@Test
	void thePreferenceOfTheApplicationWinsOverTheOneOfGaleAndBothReachTheChoice() {
		final AtomicReference<String> seen = new AtomicReference<>("not asked");
		final IllegalStateException stop = new IllegalStateException("stop");
		final GaleApplication application = new StopApplication();
		final Function<String, Backends.Selection> selector = preferred -> {
			seen.set(preferred);
			throw stop;
		};
		// nothing asked
		assertSame(stop, assertThrows(IllegalStateException.class, () -> WindowContext.create(application, new String[0], selector)));
		assertNull(seen.get());
		// a main with no application (ewol makes its own inside run): Gale.setPreferredWindow reaches the choice
		Gale.setPreferredWindow(" sdl ");
		assertSame(stop, assertThrows(IllegalStateException.class, () -> WindowContext.create(application, new String[0], selector)));
		assertEquals("sdl", seen.get());
		// the application's own preference comes first
		application.setPreferredWindow("headless");
		assertSame(stop, assertThrows(IllegalStateException.class, () -> WindowContext.create(application, new String[0], selector)));
		assertEquals("headless", seen.get());
		// and a preference of the application only
		WindowIdentity.clear();
		assertSame(stop, assertThrows(IllegalStateException.class, () -> WindowContext.create(application, new String[0], selector)));
		assertEquals("headless", seen.get());
	}

	@Test
	void aPreferenceSetAfterTheChoiceIsToldAndIgnoredAtTheNextRun() {
		final GaleApplication application = new StopApplication();
		try (Watch late = new Watch(WindowIdentity.class)) {
			// before the choice: silent
			Gale.setPreferredWindow("sdl");
			application.setPreferredWindow("sdl");
			assertEquals(List.of(), late.lines(Level.WARN));
			// the choice is made
			final Backends.Selection selection = new Backends.Selection(WindowContextFallbackTest.NONE,
					WindowContextFallbackTest.provider("sdl", new IllegalStateException("stop"), new Made()), null);
			assertThrows(IllegalStateException.class, () -> WindowContext.create(application, new String[0], preferred -> selection));
			Gale.setPreferredWindow("headless");
			application.setPreferredWindow("headless");
			assertEquals(2, late.lines(Level.WARN).size(), late.lines(Level.WARN).toString());
			assertTrue(late.lines(Level.WARN).get(0).contains("'headless'") && late.lines(Level.WARN).get(0).contains("before Gale.run"), late.lines(Level.WARN).get(0));
			// forgetting a preference is not a late preference, nor is the end of the run
			Gale.setPreferredWindow(null);
			application.setPreferredWindow(" ");
			assertEquals(2, late.lines(Level.WARN).size(), late.lines(Level.WARN).toString());
			WindowIdentity.clear();
			Gale.setPreferredWindow("sdl");
			assertEquals(2, late.lines(Level.WARN).size(), late.lines(Level.WARN).toString());
		}
	}
}
