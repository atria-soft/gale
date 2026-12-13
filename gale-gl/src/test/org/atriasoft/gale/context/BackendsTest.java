package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;
import org.atriasoft.gale.window.sdl.SdlWindowProvider;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The choice of the render backend and of the window (RENDER_API.md section 6): the providers declared in META-INF/services,
 * the defaults, and the refusals with the names available. Nothing is opened.
 */
class BackendsTest {
	private static List<String> backendNames() {
		final List<String> names = new ArrayList<>();
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			names.add(backend.name());
		}
		return names;
	}

	private static List<String> windowNames() {
		final List<String> names = new ArrayList<>();
		for (final WindowBackendProvider window : Backends.windowBackends()) {
			names.add(window.name());
		}
		return names;
	}

	/**
	 * The backends of gale with the vulkan one replaced by a fake of the same name, priority and API: the real one probes by
	 * loading the Vulkan loader and the driver of the machine, which mvn test never does.
	 */
	private static List<RenderBackendProvider> backendsWithFakeVulkan() {
		final List<RenderBackendProvider> backends = new ArrayList<>();
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			backends.add(backend.name().equals("vulkan") ? new FakeBackend("vulkan", backend.priority(), backend.api(), () -> null) : backend);
		}
		return backends;
	}

	/**
	 * The sdl window of gale stood in for: the real one loads SDL3 to tell whether it is a default (defaultFor), which mvn test
	 * never does (decision V9). It shows Vulkan only, with the priority of the real one, and counts the questions.
	 */
	private static class FakeSdlWindow implements WindowBackendProvider {
		private final boolean installed;
		private final String reason;
		private final boolean showsOpenGl;
		private int asked;

		FakeSdlWindow(final boolean installed) {
			this(installed, null);
		}

		/** @param reason why it cannot open (SDL3 without a display), null for none */
		FakeSdlWindow(final boolean installed, final String reason) {
			this(installed, reason, false);
		}

		/**
		 * @param reason why it cannot open (SDL3 without a display), null for none
		 * @param showsOpenGl whether it shows OpenGL too (lot S1.4), without being its default window
		 */
		FakeSdlWindow(final boolean installed, final String reason, final boolean showsOpenGl) {
			this.installed = installed;
			this.reason = reason;
			this.showsOpenGl = showsOpenGl;
		}

		@Override
		public String unavailable(final RenderApi api) {
			return supports(api) ? this.reason : null;
		}

		@Override
		public String name() {
			return "sdl";
		}

		@Override
		public int priority() {
			return SdlWindowProvider.PRIORITY;
		}

		@Override
		public boolean supports(final RenderApi api) {
			return api == RenderApi.VULKAN || this.showsOpenGl && api == RenderApi.OPENGL;
		}

		@Override
		public boolean defaultFor(final RenderApi api) {
			this.asked++;
			return api == RenderApi.VULKAN && this.installed;
		}

		@Override
		public WindowBackend create() {
			throw new UnsupportedOperationException("never opened here");
		}
	}

	/**
	 * The windows of gale, the sdl one replaced by a fake.
	 * @param sdl3Installed whether the fake loads SDL3 (the default window of Vulkan), else Vulkan has no default window
	 */
	private static List<WindowBackendProvider> windows(final boolean sdl3Installed) {
		return BackendsTest.windows(new FakeSdlWindow(sdl3Installed));
	}

	private static List<WindowBackendProvider> windows(final FakeSdlWindow sdl) {
		final List<WindowBackendProvider> windows = new ArrayList<>();
		boolean replaced = false;
		for (final WindowBackendProvider window : Backends.windowBackends()) {
			if (window.name().equals("sdl")) {
				windows.add(sdl);
				replaced = true;
			} else {
				windows.add(window);
			}
		}
		assertTrue(replaced, "the sdl window is declared");
		return windows;
	}

	private static Backends.Selection select(final String backend, final String window) {
		return Backends.select(backend, window, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(false));
	}

	private static String refusal(final String backend, final String window) {
		return assertThrows(IllegalArgumentException.class, () -> BackendsTest.select(backend, window)).getMessage();
	}

	@Test
	void theProvidersOfGaleAreFoundByServiceLoaderHighestPriorityFirst() {
		// listed only: the probe (unavailable()) of the real vulkan loads the driver of the machine, it is never called here
		assertEquals(List.of("vulkan", "gl", "null"), BackendsTest.backendNames());
		final List<Integer> priorities = new ArrayList<>();
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			priorities.add(backend.priority());
		}
		assertEquals(3, priorities.size());
		assertTrue(priorities.get(0) > priorities.get(1) && priorities.get(1) > priorities.get(2), priorities.toString());
		assertEquals(List.of("sdl", "awt", "headless"), BackendsTest.windowNames());
	}

	@Test
	void openGlInTheAwtWindowByDefault() {
		final Backends.Selection selection = BackendsTest.select(null, " ");
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
	}

	@Test
	void theNullBackendTakesTheHeadlessWindow() {
		final Backends.Selection selection = BackendsTest.select(" Null ", null);
		assertEquals("null", selection.backend().name());
		assertEquals("headless", selection.window().name());
		assertEquals("headless", BackendsTest.select("null", "HEADLESS").window().name());
	}

	@Test
	void anUnknownBackendIsRefusedWithTheNamesAvailable() {
		final String message = BackendsTest.refusal("metal", null);
		assertTrue(message.contains("'metal'") && message.contains("-Dgale.backend") && message.contains("vulkan, gl, null"), message);
	}

	@Test
	void withoutSdl3VulkanIsShownByTheHeadlessWindowOnRequestOnly() {
		final List<RenderBackendProvider> backends = BackendsTest.backendsWithFakeVulkan();
		final String message = assertThrows(IllegalArgumentException.class, () -> Backends.select("vulkan", null, backends, BackendsTest.windows(false)))
				.getMessage();
		assertTrue(message.contains("VULKAN") && message.contains("-Dgale.window=NAME") && message.contains("headless"), message);
		final Backends.Selection selection = Backends.select("vulkan", "headless", backends, BackendsTest.windows(false));
		assertEquals("vulkan", selection.backend().name());
		assertEquals("headless", selection.window().name());
	}

	@Test
	void vulkanTakesTheSdlWindowByDefaultWhenSdl3IsInstalled() {
		final List<RenderBackendProvider> backends = BackendsTest.backendsWithFakeVulkan();
		final Backends.Selection selection = Backends.select("vulkan", null, backends, BackendsTest.windows(true));
		assertEquals("vulkan", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		// on request: headless off screen, sdl by its name; sdl shows nothing but Vulkan
		assertEquals("headless", Backends.select("vulkan", "headless", backends, BackendsTest.windows(true)).window().name());
		assertEquals("sdl", Backends.select("vulkan", "SDL", backends, BackendsTest.windows(false)).window().name());
		final String sdlGl = assertThrows(IllegalArgumentException.class, () -> Backends.select("gl", "sdl", backends, BackendsTest.windows(true))).getMessage();
		assertTrue(sdlGl.contains("cannot show the render API OPENGL") && sdlGl.contains("windows for it awt"), sdlGl);
	}

	@Test
	void vulkanIsTheDefaultAndOpenGlNeverAsksTheSdlWindow() {
		// vulkan (200) above gl (100) since R6bis: the real priorities, a fake probe that can run, the window of vulkan is sdl
		final FakeSdlWindow sdl = new FakeSdlWindow(true);
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(sdl));
		assertEquals("vulkan", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		// named, OpenGL never asks whether SDL3 is the default (SDL3 is never loaded for it)
		final FakeSdlWindow other = new FakeSdlWindow(true);
		final Backends.Selection gl = Backends.select("gl", null, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(other));
		assertEquals("gl", gl.backend().name());
		assertEquals("awt", gl.window().name());
		assertEquals(0, other.asked);
		assertEquals("headless", Backends.select("null", null, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(other)).window().name());
		assertEquals(0, other.asked);
		// without SDL3 the default falls back to gl in AWT
		assertEquals("gl", BackendsTest.select(null, null).backend().name());
	}

	@Test
	void vulkanAboveOpenGlTakesTheSdlWindowWhenSdl3IsInstalledElseFallsBack() {
		// what R6bis will do: vulkan above gl
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals(1, vulkan.probes);
		assertEquals(1, gl.probes, "OpenGL is probed once, to know that it can stand behind the window of Vulkan if that fails to open");
		assertEquals(List.of(), announced);
		// without SDL3: vulkan is skipped unprobed, gl in the AWT window, announced
		final Backends.Selection fallback = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add);
		assertEquals("gl", fallback.backend().name());
		assertEquals("awt", fallback.window().name());
		assertEquals(1, vulkan.probes);
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'vulkan' (VULKAN) is skipped, no window shows it by default"), announced.get(0));
	}

	@Test
	void aMachineWithoutDisplayFallsBackAndTheAnnouncementGivesTheReasonOfTheWindow() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final String why = "SDL3 cannot initialise its video (No available video device)";
		// sdl3 is installed but cannot show a window: defaultFor says no, the reason follows it
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(false, why)), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals(0, vulkan.probes);
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("no window shows it by default (the window 'sdl' cannot open (" + why + "))"), announced.get(0));
		// vulkan asked for by name: the refusal gives the reason too
		final String refused = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("vulkan", null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(new FakeSdlWindow(false, why)), announced::add)).getMessage();
		assertTrue(refused.contains("by default") && refused.contains(why), refused);
	}

	@Test
	void anUnknownWindowIsRefusedWithTheNamesAvailable() {
		final String message = BackendsTest.refusal(null, "sdl3");
		assertTrue(message.contains("'sdl3'") && message.contains("-Dgale.window") && message.contains("awt, headless"), message);
	}

	@Test
	void aWindowThatCannotShowTheApiOfTheBackendIsRefused() {
		final String headlessGl = BackendsTest.refusal("gl", "headless");
		assertTrue(headlessGl.contains("OPENGL") && headlessGl.contains("windows for it awt"), headlessGl);
		final String awtNull = BackendsTest.refusal("null", "awt");
		assertTrue(awtNull.contains("NONE") && awtNull.contains("windows for it headless"), awtNull);
	}

	/** A backend that names an API and makes nothing: the choice depends on its API only. */
	private static RenderBackendProvider backendOf(final String name, final RenderApi api) {
		return new RenderBackendProvider() {
			@Override
			public String name() {
				return name;
			}

			@Override
			public int priority() {
				return 50;
			}

			@Override
			public RenderApi api() {
				return api;
			}

			@Override
			public RenderDevice create(final WindowBackend window) {
				throw new UnsupportedOperationException("never opened here");
			}
		};
	}

	@Test
	void withoutSdl3AVulkanBackendHasNoDefaultWindowButTheHeadlessOneOnRequest() {
		final List<RenderBackendProvider> vulkan = List.of(BackendsTest.backendOf("vk-test", RenderApi.VULKAN));
		final String message = assertThrows(IllegalArgumentException.class, () -> Backends.select("vk-test", null, vulkan, BackendsTest.windows(false)))
				.getMessage();
		assertTrue(message.contains("VULKAN") && message.contains("by default") && message.contains("-Dgale.window") && message.contains("windows for it sdl, headless"),
				message);
		assertEquals("headless", Backends.select("vk-test", "headless", vulkan, BackendsTest.windows(false)).window().name());
		final String awt = assertThrows(IllegalArgumentException.class, () -> Backends.select("vk-test", "awt", vulkan, BackendsTest.windows(false))).getMessage();
		assertTrue(awt.contains("cannot show the render API VULKAN") && awt.contains("windows for it sdl, headless"), awt);
		// the null backend keeps the headless window as its default
		assertEquals("headless", Backends.select("null", null, Backends.renderBackends(), BackendsTest.windows(false)).window().name());
	}

	@Test
	void theNullBackendIsNeverChosenByDefault() {
		final List<RenderBackendProvider> nullOnly = new ArrayList<>();
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			if (backend.name().equals("null")) {
				nullOnly.add(backend);
			}
		}
		final String message = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, null, nullOnly, BackendsTest.windows(false))).getMessage();
		assertTrue(message.contains("-Dgale.backend=null"), message);
	}

	@Test
	void aClassPathWithoutAnyServiceFileIsReportedAsSuch() {
		final String noBackend = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, null, List.of(), BackendsTest.windows(false))).getMessage();
		assertTrue(noBackend.contains("No render backend found on the class path")
				&& noBackend.contains("META-INF/services/org.atriasoft.gale.render.RenderBackendProvider"), noBackend);
		final String noWindow = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("null", null, Backends.renderBackends(), List.of())).getMessage();
		assertTrue(noWindow.contains("No window found on the class path")
				&& noWindow.contains("META-INF/services/org.atriasoft.gale.window.WindowBackendProvider"), noWindow);
	}

	/** A backend with its priority and a probe that gives a reason (null: it can run) and counts its calls. */
	private static final class FakeBackend implements RenderBackendProvider {
		private final String name;
		private final int priority;
		private final RenderApi api;
		private final Supplier<String> probe;
		private final Supplier<String> unsuitable;
		private int probes;

		FakeBackend(final String name, final int priority, final RenderApi api, final Supplier<String> probe) {
			this(name, priority, api, probe, () -> null);
		}

		/** @param unsuitable the reason it should not be taken by default (R6bis), null for none */
		FakeBackend(final String name, final int priority, final RenderApi api, final Supplier<String> probe, final Supplier<String> unsuitable) {
			this.name = name;
			this.priority = priority;
			this.api = api;
			this.probe = probe;
			this.unsuitable = unsuitable;
		}

		@Override
		public String unsuitableByDefault() {
			return this.unsuitable.get();
		}

		@Override
		public String name() {
			return this.name;
		}

		@Override
		public int priority() {
			return this.priority;
		}

		@Override
		public RenderApi api() {
			return this.api;
		}

		@Override
		public String unavailable() {
			this.probes++;
			return this.probe.get();
		}

		@Override
		public RenderDevice create(final WindowBackend window) {
			throw new UnsupportedOperationException("never opened here");
		}
	}

	/** What R6bis will do: vulkan above gl, the null backend last (in the order renderBackends gives). */
	private static List<RenderBackendProvider> preferred(final FakeBackend vulkan, final FakeBackend gl) {
		return List.of(vulkan, gl, BackendsTest.nullBackend());
	}

	private static RenderBackendProvider nullBackend() {
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			if (backend.name().equals("null")) {
				return backend;
			}
		}
		throw new AssertionError("the null backend is declared");
	}

	private static Backends.Selection choose(final String backend, final List<RenderBackendProvider> backends, final List<String> announced) {
		return Backends.select(backend, null, backends, BackendsTest.windows(true), announced::add);
	}

	@Test
	void aBackendOfTheHighestPriorityThatCanRunIsChosenWithoutAnnouncement() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add);
		assertEquals("vulkan", selection.backend().name());
		assertEquals("headless", selection.window().name());
		assertEquals(List.of(), announced);
		assertEquals(1, vulkan.probes);
		// the backends below are never probed: a probe costs an instance
		assertEquals(0, gl.probes);
	}

	@Test
	void aBackendWithoutDefaultWindowIsSkippedWithoutProbeAndAnnounced() {
		// without SDL3 vulkan has no default window: it is not probed, the next backend is taken and the skip is announced
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(0, vulkan.probes);
		assertEquals(1, gl.probes);
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'vulkan' (VULKAN) is skipped") && announced.get(0).contains("no window shows it by default")
				&& announced.get(0).contains("'gl' (OPENGL) is used instead"), announced.get(0));
	}

	@Test
	void aBackendTheWindowAskedCannotShowIsSkippedWithoutProbe() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// awt shows OpenGL only: vulkan is skipped unprobed
		final Backends.Selection selection = Backends.select(null, "awt", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(0, vulkan.probes);
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the window 'awt' cannot show it"), announced.get(0));
		// headless shows vulkan, not OpenGL: gl is not probed, whatever vulkan says
		final FakeBackend broken = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "no loader");
		final FakeBackend glAfter = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final String message = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, "headless", BackendsTest.preferred(broken, glAfter), BackendsTest.windows(false), announced::add)).getMessage();
		assertTrue(message.contains("No render backend can run") && message.contains("'vulkan' cannot run (no loader)")
				&& message.contains("'gl' (OPENGL) is skipped, the window 'headless' cannot show it"), message);
		assertEquals(0, glAfter.probes);
	}

	@Test
	void aBackendAskedForIsNotProbedWhenTheWindowCannotShowIt() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final String named = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("vulkan", "awt", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add)).getMessage();
		assertTrue(named.contains("cannot show the render API VULKAN") && named.contains("windows for it sdl, headless"), named);
		final String byDefault = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("vulkan", null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add)).getMessage();
		assertTrue(byDefault.contains("VULKAN") && byDefault.contains("by default") && byDefault.contains("-Dgale.window=NAME"), byDefault);
		assertEquals(0, vulkan.probes);
		assertEquals(List.of(), announced);
	}

	@Test
	void anUnknownWindowIsRefusedBeforeAnyProbe() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final String message = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, "sdl3", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), line -> {
				})).getMessage();
		assertTrue(message.contains("Unknown window 'sdl3'"), message);
		assertEquals(0, vulkan.probes);
		assertEquals(0, gl.probes);
	}

	@Test
	void aBackendThatCannotRunIsSkippedAndTheFallbackAnnouncedOnce() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN,
				() -> "vulkan: no Vulkan device fits\n  llvmpipe (CPU): no timelineSemaphore\n  other (GPU): apiVersion 1.2");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = BackendsTest.choose(" ", BackendsTest.preferred(vulkan, gl), announced);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		final String line = announced.get(0);
		assertFalse(line.contains("\n"), line);
		assertTrue(line.contains("'vulkan' cannot run") && line.contains("no Vulkan device fits") && line.contains("no timelineSemaphore")
				&& line.contains("'gl' (OPENGL) is used instead") && line.contains("-Dgale.backend=NAME"), line);
		assertEquals(1, vulkan.probes);
		assertEquals(1, gl.probes);
	}

	@Test
	void theLogCarriesTheAnnouncementWhenNoConsumerIsGiven() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "no loader");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final Logger logger = (Logger) LoggerFactory.getLogger(Backends.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true));
			assertEquals("gl", selection.backend().name());
		} finally {
			logger.detachAppender(appender);
		}
		assertEquals(1, appender.list.size(), appender.list.toString());
		assertEquals(Level.WARN, appender.list.get(0).getLevel());
		final String line = appender.list.get(0).getFormattedMessage();
		assertTrue(line.contains("'vulkan' cannot run (no loader)") && line.contains("'gl' (OPENGL) is used instead"), line);
	}

	@Test
	void aBackendAskedForThatCannotRunIsRefusedWithTheReasonAndNeverReplaced() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "vulkan: no Vulkan loader: libvulkan.so.1 (not found)");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final String message = assertThrows(IllegalArgumentException.class,
				() -> BackendsTest.choose("Vulkan", BackendsTest.preferred(vulkan, gl), announced)).getMessage();
		assertTrue(message.contains("'vulkan'") && message.contains("-Dgale.backend") && message.contains("cannot run")
				&& message.contains("no other is taken in its place") && message.contains("no Vulkan loader: libvulkan.so.1 (not found)"), message);
		assertEquals(List.of(), announced);
		assertEquals(0, gl.probes);
	}

	@Test
	void aBackendAskedForThatCanRunIsChosenWithoutAnnouncementNorOtherProbe() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> "no display");
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select("vulkan", "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false),
				announced::add);
		assertEquals("vulkan", selection.backend().name());
		assertEquals("headless", selection.window().name());
		assertEquals(List.of(), announced);
		assertEquals(0, gl.probes);
		// the null backend has nothing to probe: asking for it never fails on a probe
		assertEquals("null", BackendsTest.choose("null", BackendsTest.preferred(vulkan, gl), announced).backend().name());
	}

	@Test
	void noBackendThatCanRunListsEveryReason() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "no loader");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> "no display");
		final List<String> announced = new ArrayList<>();
		final String message = assertThrows(IllegalArgumentException.class, () -> BackendsTest.choose(null, BackendsTest.preferred(vulkan, gl), announced))
				.getMessage();
		assertTrue(message.contains("No render backend can run") && message.contains("'vulkan' cannot run (no loader)")
				&& message.contains("'gl' cannot run (no display)"), message);
		assertEquals(List.of(), announced);
	}

	@Test
	void aProbeThatThrowsOrSaysNothingIsAReason() {
		final FakeBackend broken = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> {
			throw new IllegalStateException("native access denied");
		});
		final FakeBackend blank = new FakeBackend("blank", 150, RenderApi.VULKAN, () -> "  ");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		assertEquals("gl", BackendsTest.choose(null, List.of(broken, blank, gl), announced).backend().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the probe of the backend failed: java.lang.IllegalStateException: native access denied")
				&& announced.get(0).contains("'blank' cannot run (no reason given)"), announced.get(0));
		final String refusal = assertThrows(IllegalArgumentException.class, () -> BackendsTest.choose("vulkan", List.of(broken, gl), announced)).getMessage();
		assertTrue(refusal.contains("the probe of the backend failed"), refusal);
	}

	@Test
	void theWindowIsChosenForTheBackendOfTheFallback() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "no loader");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final Backends.Selection selection = Backends.select(null, "AWT", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), line -> {
		});
		assertEquals("awt", selection.window().name());
		assertEquals(1, gl.probes);
		// headless cannot show OpenGL: the refusal keeps the reason why vulkan was skipped, the window asked is never bent
		final String message = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), line -> {
				})).getMessage();
		assertTrue(message.contains("'vulkan' cannot run (no loader)") && message.contains("'gl' (OPENGL) is skipped"), message);
		assertEquals(1, gl.probes);
	}

	private static Backends.Selection preference(final String backend, final String window, final String preferred, final FakeSdlWindow sdl,
			final List<String> announced) {
		final FakeBackend vulkan = new FakeBackend("vulkan", 50, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		return Backends.select(backend, window, preferred, List.of(gl, vulkan, BackendsTest.nullBackend()), BackendsTest.windows(sdl), announced::add);
	}

	@Test
	void thePreferenceOfTheApplicationIsHonouredWhenTheWindowShowsTheApiAndCanOpen() {
		final List<String> announced = new ArrayList<>();
		final FakeSdlWindow sdl = new FakeSdlWindow(true, null, true);
		final Backends.Selection selection = BackendsTest.preference(null, null, "sdl", sdl, announced);
		assertEquals("gl", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals(List.of(), announced);
		// the preference is not the default of OpenGL: the window is never asked whether it is
		assertEquals(0, sdl.asked);
		// the name is read like -Dgale.window: case and blanks ignored
		assertEquals("sdl", BackendsTest.preference(null, null, " SDL ", sdl, announced).window().name());
		assertEquals("gl", BackendsTest.preference("gl", null, "sdl", sdl, announced).backend().name());
		assertEquals("sdl", BackendsTest.preference("gl", null, "sdl", sdl, announced).window().name());
		assertEquals(List.of(), announced);
		// a preference for the default window changes nothing, and none (null, blank) is the choice of before
		assertEquals("awt", BackendsTest.preference(null, null, "awt", sdl, announced).window().name());
		assertEquals("awt", BackendsTest.preference(null, null, null, sdl, announced).window().name());
		assertEquals("awt", BackendsTest.preference(null, null, "  ", sdl, announced).window().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void aPreferredWindowThatCannotOpenFallsBackToTheDefaultWindowWithOneWarningThatGivesTheReason() {
		final List<String> announced = new ArrayList<>();
		final String why = "SDL3 cannot initialise its video (No available video device)";
		final Backends.Selection selection = BackendsTest.preference(null, null, "sdl", new FakeSdlWindow(true, why, true), announced);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the preferred window 'sdl' cannot open (" + why + ")") && announced.get(0).contains("the window 'awt' (OPENGL) is used instead"),
				announced.get(0));
		// a backend named is no different: the window falls back, one line
		announced.clear();
		final Backends.Selection named = BackendsTest.preference("gl", null, "sdl", new FakeSdlWindow(true, why, true), announced);
		assertEquals("awt", named.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains(why), announced.get(0));
		// a probe that throws is a reason too
		announced.clear();
		final WindowBackendProvider broken = new FakeSdlWindow(true, null, true) {
			@Override
			public String unavailable(final RenderApi api) {
				throw new IllegalStateException("native access denied");
			}
		};
		final List<WindowBackendProvider> windows = new ArrayList<>(BackendsTest.windows(true));
		windows.replaceAll(window -> window.name().equals("sdl") ? broken : window);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		assertEquals("awt", Backends.select(null, null, "sdl", List.of(gl), windows, announced::add).window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the probe of the window failed") && announced.get(0).contains("native access denied"), announced.get(0));
	}

	@Test
	void theWarningOfTheWindowJoinsTheOneOfTheBackendInASingleLine() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "no Vulkan 1.3 device");
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final String why = "SDL3 cannot initialise its video (No available video device)";
		// the window answers for both APIs: vulkan is probed (and cannot run), gl takes the default window
		final Backends.Selection selection = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(true, null, true) {
					@Override
					public String unavailable(final RenderApi api) {
						return api == RenderApi.OPENGL ? why : null;
					}
				}), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'vulkan' cannot run (no Vulkan 1.3 device)") && announced.get(0).contains("'gl' (OPENGL) is used instead")
				&& announced.get(0).contains("the preferred window 'sdl' cannot open (" + why + ")"), announced.get(0));
	}

	@Test
	void theReasonOfTheWindowIsNotSaidTwiceWhenVulkanIsSkippedForItAndItIsPreferred() {
		// what R6bis will do: vulkan above gl, SDL3 cannot open and is the preference: its reason is in the skip of vulkan already
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final String why = "SDL3 cannot initialise its video (No available video device)";
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(false, why, true)), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		final String line = announced.get(0);
		assertEquals(1, BackendsTest.occurrences(line, why), line);
		assertTrue(line.contains("'vulkan' (VULKAN) is skipped, no window shows it by default (the window 'sdl' cannot open (" + why + "))")
				&& line.contains("the preferred window 'sdl' cannot open (for the reason given above)")
				&& line.contains("the window 'awt' (OPENGL) is used instead"), line);
	}

	private static int occurrences(final String text, final String part) {
		int count = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
			count++;
		}
		return count;
	}

	@Test
	void onlyAWindowTakenForThePreferenceHasAFallbackToTheDefaultWindowOfTheApi() {
		final List<String> announced = new ArrayList<>();
		final FakeSdlWindow sdl = new FakeSdlWindow(true, null, true);
		// the preference is taken: AWT stands behind it, for a window that passes its probe and then fails to open
		final Backends.Selection preferred = BackendsTest.preference(null, null, "sdl", sdl, announced);
		assertEquals("sdl", preferred.window().name());
		assertEquals("awt", preferred.fallback().name());
		assertEquals("awt", BackendsTest.preference("gl", null, "sdl", sdl, announced).fallback().name());
		// pinned by -Dgale.window (or --window): never replaced
		assertNull(BackendsTest.preference(null, "sdl", "sdl", sdl, announced).fallback());
		assertNull(BackendsTest.preference(null, "sdl", null, sdl, announced).fallback());
		assertNull(BackendsTest.preference("gl", "sdl", "awt", sdl, announced).fallback());
		// the default window of OpenGL itself: nothing to fall back to (and no other backend below it)
		assertNull(Backends.select(null, null, null, List.of(new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null), BackendsTest.nullBackend()),
				BackendsTest.windows(sdl), announced::add).fallback());
		assertNull(Backends.select(null, null, "awt", List.of(new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null), BackendsTest.nullBackend()),
				BackendsTest.windows(sdl), announced::add).fallback());
		// the window that replaces a preference that cannot open has no fallback either
		assertNull(BackendsTest.preference(null, null, "sdl", new FakeSdlWindow(true, "no display", true), announced).fallback());
		assertEquals(1, announced.size(), announced.toString());
		announced.clear();
		// SDL is the only default window of Vulkan: nothing stands behind it
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final Backends.Selection onVulkan = Backends.select(null, null, "sdl", List.of(vulkan, BackendsTest.nullBackend()), BackendsTest.windows(true),
				announced::add);
		assertEquals("sdl", onVulkan.window().name());
		assertNull(onVulkan.fallback());
		assertEquals(List.of(), announced);
	}

	@Test
	void theWindowOfTheSystemPropertyAlwaysWinsOverThePreference() {
		final List<String> announced = new ArrayList<>();
		final FakeSdlWindow sdl = new FakeSdlWindow(true, null, true);
		// -Dgale.window=awt with a preference for sdl: AWT, the preference is not even probed
		final FakeSdlWindow unavailable = new FakeSdlWindow(true, "no display", true);
		assertEquals("awt", BackendsTest.preference(null, "awt", "sdl", unavailable, announced).window().name());
		assertEquals("awt", BackendsTest.preference("gl", "AWT", "sdl", sdl, announced).window().name());
		// and the other way
		assertEquals("sdl", BackendsTest.preference(null, "sdl", "awt", sdl, announced).window().name());
		assertEquals(List.of(), announced);
		// a window asked that cannot show the API is refused, the preference does not bend it
		final String refused = assertThrows(IllegalArgumentException.class, () -> BackendsTest.preference("gl", "headless", "sdl", sdl, announced)).getMessage();
		assertTrue(refused.contains("'headless'") && refused.contains("OPENGL"), refused);
		assertTrue(announced.isEmpty(), announced.toString());
	}

	@Test
	void aPreferredWindowThatCannotShowTheApiGivesTheDefaultWindowOfTheApiWithoutWarning() {
		final List<String> announced = new ArrayList<>();
		// the sdl of before S1.4 shows Vulkan only: OpenGL, named, goes to AWT
		final FakeSdlWindow vulkanOnly = new FakeSdlWindow(true, "no display");
		assertEquals("awt", BackendsTest.preference("gl", null, "sdl", vulkanOnly, announced).window().name());
		// the null backend: the headless window, the preference does not matter (a test, a build machine)
		final Backends.Selection none = BackendsTest.preference("null", null, "sdl", new FakeSdlWindow(true, "no display", true), announced);
		assertEquals("null", none.backend().name());
		assertEquals("headless", none.window().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void anUnknownPreferredWindowFallsBackWithOneWarningNamingTheWindowsAvailable() {
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = BackendsTest.preference(null, null, "sdl3", new FakeSdlWindow(true, null, true), announced);
		assertEquals("awt", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the preferred window 'sdl3' is unknown") && announced.get(0).contains("awt, headless"), announced.get(0));
	}

	@Test
	void theBackendsOfGaleOtherThanVulkanNeedNoProbe() {
		// gl has no context before its window opens, and the null backend draws nothing; the probe of vulkan makes an instance
		// and loads the driver of the machine (never run here), tools/vk-fallback-check.sh runs it on lavapipe
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			if (!backend.name().equals("vulkan")) {
				assertEquals(null, backend.unavailable(), backend.name());
			}
		}
	}

	private static final String SOFTWARE = "the Vulkan device it would take is a software one (llvmpipe, cpu)";

	private static FakeBackend softwareVulkan() {
		return new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null, () -> BackendsTest.SOFTWARE);
	}

	@Test
	void theDefaultTakesOpenGlInsteadOfVulkanOnASoftwareDeviceWithOneWarning() {
		final FakeBackend vulkan = BackendsTest.softwareVulkan();
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the render backend 'vulkan' is not taken by default (" + BackendsTest.SOFTWARE + ")")
				&& announced.get(0).contains("the render backend 'gl' (OPENGL) is used instead"), announced.get(0));
	}

	@Test
	void aSoftwareVulkanNamedIsTakenWithoutAnnouncement() {
		final FakeBackend vulkan = BackendsTest.softwareVulkan();
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select("vulkan", null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void aSoftwareVulkanIsTakenByDefaultWhenOpenGlIsNotThere() {
		final FakeBackend vulkan = BackendsTest.softwareVulkan();
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, List.of(vulkan, BackendsTest.nullBackend()), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals(List.of(), announced);
		// OpenGL cannot show the window that was asked: still the last resort
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final Backends.Selection headless = Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", headless.backend().name());
		assertEquals("headless", headless.window().name());
	}

	@Test
	void aSoftwareVulkanIsTakenByDefaultWhenOpenGlCannotRunEither() {
		final FakeBackend vulkan = BackendsTest.softwareVulkan();
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> "no OpenGL 4.5");
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", selection.backend().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'gl' cannot run (no OpenGL 4.5)") && !announced.get(0).contains("not taken by default"), announced.get(0));
	}

	@Test
	void aSoftwareVulkanKeepsThePreferredSdlWindowForOpenGl() {
		final FakeBackend vulkan = BackendsTest.softwareVulkan();
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(true, null, true)), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals("awt", selection.fallback().name());
		assertEquals(1, announced.size(), announced.toString());
	}

	@Test
	void aProbeOfTheDefaultThatThrowsIsNothingAgainstTheBackend() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null, () -> {
			throw new IllegalStateException("boom");
		});
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		assertEquals("vulkan", Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add).backend().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void theDefaultWindowAwtPinnedMakesTheDefaultChoiceTakeOpenGl() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, "awt", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(0, vulkan.probes);
		// a pinned window is a choice of the user: one line says the backend was passed over, no error
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'vulkan' (VULKAN) is skipped, the window 'awt' cannot show it"), announced.get(0));
	}

	@Test
	void aPreferredAwtWindowMakesTheDefaultChoiceTakeOpenGlWithoutAWord() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, "awt", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		assertEquals(0, vulkan.probes);
		assertEquals(List.of(), announced);
		// the same with SDL3 that shows OpenGL too: the preference for awt still means OpenGL
		assertEquals("gl", Backends.select(null, null, "AWT", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(new FakeSdlWindow(true, null, true)),
				announced::add).backend().name());
		assertEquals(List.of(), announced);
		// Vulkan alone (no OpenGL on the class path): the preference of awt cannot be honoured, the default window is taken
		final Backends.Selection alone = Backends.select(null, null, "awt", List.of(vulkan, BackendsTest.nullBackend()), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", alone.backend().name());
		assertEquals("sdl", alone.window().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void aPreferredSdlWindowThatCannotOpenGivesOpenGlInAwtNeverVulkanInAwt() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// SDL3 missing: Vulkan has no window, gl in the window of the preference, which cannot open: AWT, one line
		final Backends.Selection missing = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(false, "SDL3 cannot be loaded", true)), announced::add);
		assertEquals("gl", missing.backend().name());
		assertEquals("awt", missing.window().name());
		assertEquals(1, announced.size(), announced.toString());
		announced.clear();
		// SDL3 there and its probe says nothing: Vulkan in SDL, and if the window fails to open, OpenGL in AWT stands behind it
		final Backends.Selection taken = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(true, null, true)), announced::add);
		assertEquals("vulkan", taken.backend().name());
		assertEquals("sdl", taken.window().name());
		assertEquals("awt", taken.fallback().name());
		assertEquals("gl", taken.fallbackBackend().name());
		assertEquals(List.of(), announced);
		// Vulkan alone: nothing stands behind it
		final Backends.Selection alone = Backends.select(null, null, "sdl", List.of(vulkan, BackendsTest.nullBackend()),
				BackendsTest.windows(new FakeSdlWindow(true, null, true)), announced::add);
		assertNull(alone.fallback());
		assertNull(alone.fallbackBackend());
		// a window pinned has no fallback, and a backend named neither
		assertNull(Backends.select(null, "sdl", "sdl", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(new FakeSdlWindow(true, null, true)),
				announced::add).fallbackBackend());
		assertNull(Backends.select("vulkan", null, "sdl", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(new FakeSdlWindow(true, null, true)),
				announced::add).fallbackBackend());
	}

	@Test
	void theDefaultWindowOfVulkanHasOpenGlInAwtBehindItWhenNobodyPinnedAWindow() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// an application that never calls setPreferredWindow (the samples of ewol and ege): SDL3 passes its probe and SDL_CreateWindow may still fail
		final Backends.Selection taken = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", taken.backend().name());
		assertEquals("sdl", taken.window().name());
		assertEquals("awt", taken.fallback().name());
		assertEquals("gl", taken.fallbackBackend().name());
		assertEquals(List.of(), announced);
		// a window pinned, or a backend named: refused, never replaced
		assertNull(Backends.select(null, "sdl", null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add).fallbackBackend());
		assertNull(Backends.select("vulkan", null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add).fallbackBackend());
		// Vulkan alone, or with OpenGL that cannot run: nothing behind it
		assertNull(Backends.select(null, null, null, List.of(vulkan, BackendsTest.nullBackend()), BackendsTest.windows(true), announced::add).fallbackBackend());
		final FakeBackend brokenGl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> "no OpenGL 4.5");
		assertNull(Backends.select(null, null, null, BackendsTest.preferred(vulkan, brokenGl), BackendsTest.windows(true), announced::add).fallbackBackend());
		// OpenGL taken by default in AWT: no Vulkan behind it
		assertNull(Backends.select(null, null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add).fallbackBackend());
	}

	@Test
	void aSoftwareVulkanOnTheHeadlessWindowIsTakenWithoutAWarning() {
		final FakeBackend vulkan = BackendsTest.softwareVulkan();
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection headless = Backends.select(null, "headless", null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", headless.backend().name());
		assertEquals("headless", headless.window().name());
		assertEquals(List.of(), announced, "OpenGL was never a candidate for the headless window: nothing to say");
		// OpenGL that cannot run is news, though: it is the reason the software device is taken
		final FakeBackend brokenGl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> "no OpenGL 4.5");
		final Backends.Selection sdl = Backends.select(null, null, null, BackendsTest.preferred(vulkan, brokenGl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", sdl.backend().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the render backend 'gl' cannot run (no OpenGL 4.5)"), announced.get(0));
	}

	@Test
	void vulkanNamedWithTheAwtWindowIsRefusedBeforeAnyProbe() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final String refused = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("vulkan", "awt", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), line -> {
				})).getMessage();
		assertTrue(refused.contains("'awt'") && refused.contains("cannot show the render API VULKAN"), refused);
		assertEquals(0, vulkan.probes);
		// a preference for awt does not bend a backend named either
		assertEquals("vulkan", Backends.select("vulkan", null, "awt", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), line -> {
		}).backend().name());
	}

	@Test
	void headlessIsNeverTheDefaultWindowOfVulkan() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// no SDL3: Vulkan is skipped (headless shows it but is not its default), OpenGL in AWT
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("awt", selection.window().name());
		// asked for, headless draws Vulkan off screen
		assertEquals("headless", Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add).window().name());
		assertEquals("vulkan", Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add).backend().name());
	}
}
