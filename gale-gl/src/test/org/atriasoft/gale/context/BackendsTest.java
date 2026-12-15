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
	 * never does (decision V9). It shows Vulkan and OpenGL (lot S5.4: the default of both when it is installed), with the priority of
	 * the real one, and counts the questions.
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
			this(installed, reason, true);
		}

		/**
		 * @param reason why it cannot open (SDL3 without a display), null for none
		 * @param showsOpenGl whether it shows OpenGL too (lot S1.4; the sdl of before it shows Vulkan only)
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
			// as the real one: a default when SDL3 loads and starts its video (no reason)
			try {
				return supports(api) && this.installed && unavailable(api) == null;
			} catch (final RuntimeException e) {
				return false;
			}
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

	/**
	 * Another window that is a default of OpenGL (a stand-in: SDL3 is the only real one since lot S5.4): it lets the choice of a
	 * backend run on a machine where SDL3 is not installed, to look at what the choice does without the default window of Vulkan.
	 */
	private static final class FakeGlWindow implements WindowBackendProvider {
		@Override
		public String name() {
			return "gltest";
		}

		@Override
		public int priority() {
			return 50;
		}

		@Override
		public boolean supports(final RenderApi api) {
			return api == RenderApi.OPENGL;
		}

		@Override
		public WindowBackend create() {
			throw new UnsupportedOperationException("never opened here");
		}
	}

	/**
	 * A window that shows OpenGL only and is never a default (what the AWT window was, between lot S5.4 and S5.6): a window to ask for by
	 * name, or to prefer; between the sdl window and the headless one by its priority.
	 */
	private static final class FakeGlOnlyWindow implements WindowBackendProvider {
		@Override
		public String name() {
			return "glonly";
		}

		@Override
		public int priority() {
			return 100;
		}

		@Override
		public boolean supports(final RenderApi api) {
			return api == RenderApi.OPENGL;
		}

		@Override
		public boolean defaultFor(final RenderApi api) {
			return false;
		}

		@Override
		public WindowBackend create() {
			throw new UnsupportedOperationException("never opened here");
		}
	}

	/** The windows of gale (the sdl one a fake) and a default window of OpenGL beside them. */
	private static List<WindowBackendProvider> windowsWithGl(final boolean sdl3Installed) {
		return BackendsTest.windowsWithGl(new FakeSdlWindow(sdl3Installed));
	}

	private static List<WindowBackendProvider> windowsWithGl(final FakeSdlWindow sdl) {
		final List<WindowBackendProvider> windows = new ArrayList<>(BackendsTest.windows(sdl));
		windows.add(new FakeGlWindow());
		return windows;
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
		// the windows of gale are the sdl one and the headless one: a window that shows OpenGL only stands between them
		windows.add(1, new FakeGlOnlyWindow());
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
		assertEquals(List.of("sdl", "headless"), BackendsTest.windowNames());
	}

	@Test
	void openGlInTheSdlWindowByDefaultAndNoOtherWindowTakesItsPlace() {
		final Backends.Selection selection = Backends.select("gl", " ", BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(true));
		assertEquals("gl", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		// without SDL3 OpenGL has no default window: a window that shows it without being a default is a window to ask for by name
		final String message = assertThrows(IllegalArgumentException.class, () -> BackendsTest.select("gl", " ")).getMessage();
		assertTrue(message.contains("OPENGL") && message.contains("by default") && message.contains("-Dgale.window=NAME")
				&& message.contains("windows for it sdl, glonly"), message);
		assertEquals("glonly", BackendsTest.select("gl", "GLONLY").window().name());
	}

	@Test
	void aWindowThatShowsOpenGlOnlyIsNeverADefaultWindowOfTheOtherApis() {
		final WindowBackendProvider glOnly = new FakeGlOnlyWindow();
		assertTrue(glOnly.supports(RenderApi.OPENGL));
		assertFalse(glOnly.defaultFor(RenderApi.OPENGL));
		assertFalse(glOnly.defaultFor(RenderApi.VULKAN));
		assertFalse(glOnly.defaultFor(RenderApi.NONE));
	}

	@Test
	void theAwtWindowIsRefusedWithAMessageThatNamesSdl3AndTheWayToOpenGl() {
		// lot S5.6: -Dgale.window=awt, in any case, whatever the backend (even the null one or none asked), names the removal and the way out
		for (final String backend : new String[] { null, "gl", "vulkan", "null" }) {
			for (final String window : new String[] { "awt", " AWT ", "Awt" }) {
				final String message = BackendsTest.refusal(backend, window);
				assertTrue(message.contains("AWT window is removed") && message.contains("SDL3") && message.contains("-Dgale.window=sdl")
						&& message.contains("-Dgale.backend=gl") && !message.contains("available"), message);
			}
		}
		// the name is not one of the windows any more: an application that prefers it gets the warning of the unknown names, and runs
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, "awt", BackendsTest.preferred(new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null),
				new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null)), BackendsTest.windows(true), announced::add);
		assertEquals("sdl", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the preferred window 'awt' is unknown"), announced.get(0));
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
		// on request: headless off screen, sdl by its name
		assertEquals("headless", Backends.select("vulkan", "headless", backends, BackendsTest.windows(true)).window().name());
		assertEquals("sdl", Backends.select("vulkan", "SDL", backends, BackendsTest.windows(false)).window().name());
		assertEquals("sdl", Backends.select("gl", "sdl", backends, BackendsTest.windows(true)).window().name());
	}

	@Test
	void vulkanAndOpenGlHaveTheSdlWindowAsTheirDefaultAndTheNullBackendNeverAsksIt() {
		// vulkan (200) above gl (100) since R6bis: the real priorities, a fake probe that can run, the window of vulkan is sdl
		final FakeSdlWindow sdl = new FakeSdlWindow(true);
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(sdl));
		assertEquals("vulkan", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		// named, OpenGL takes SDL3 as its default window since lot S5.4
		final FakeSdlWindow other = new FakeSdlWindow(true);
		final Backends.Selection gl = Backends.select("gl", null, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(other));
		assertEquals("gl", gl.backend().name());
		assertEquals("sdl", gl.window().name());
		final int asked = other.asked;
		assertTrue(asked > 0);
		// the null backend has the headless window: SDL3 is never asked (never loaded for it)
		assertEquals("headless", Backends.select("null", null, BackendsTest.backendsWithFakeVulkan(), BackendsTest.windows(other)).window().name());
		assertEquals(asked, other.asked);
		// without SDL3 no backend that draws has a default window: the refusal gives the reasons, no other window is taken in its place
		final String none = assertThrows(IllegalArgumentException.class, () -> BackendsTest.select(null, null)).getMessage();
		assertTrue(none.contains("by default") && none.contains("SDL3") && none.contains("-Dgale.window=headless") && !none.contains("-Dgale.window=awt"), none);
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
		// without SDL3: vulkan is skipped unprobed, gl in the other default window of OpenGL (not a window that shows OpenGL without being a default), announced
		final Backends.Selection fallback = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windowsWithGl(false), announced::add);
		assertEquals("gl", fallback.backend().name());
		assertEquals("gltest", fallback.window().name());
		assertEquals(1, vulkan.probes);
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'vulkan' (VULKAN) is skipped, no window shows it by default"), announced.get(0));
		// the same with SDL3 that cannot open: the reason is in the refusal when no window of any backend can
		final String noWindow = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(new FakeSdlWindow(false, "SDL3 cannot be loaded")),
						announced::add)).getMessage();
		assertTrue(noWindow.contains("by default") && noWindow.contains("SDL3 cannot be loaded"), noWindow);
	}

	@Test
	void aMachineWithoutDisplayFallsBackAndTheAnnouncementGivesTheReasonOfTheWindow() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final String why = "SDL3 cannot initialise its video (No available video device)";
		// sdl3 is installed but cannot show a window: defaultFor says no, the reason follows it
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl),
				BackendsTest.windowsWithGl(new FakeSdlWindow(false, why)), announced::add);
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
		assertTrue(message.contains("'sdl3'") && message.contains("-Dgale.window") && message.contains("glonly, headless"), message);
	}

	@Test
	void aWindowThatCannotShowTheApiOfTheBackendIsRefused() {
		final String headlessGl = BackendsTest.refusal("gl", "headless");
		assertTrue(headlessGl.contains("OPENGL") && headlessGl.contains("windows for it sdl, glonly"), headlessGl);
		final String glOnlyNull = BackendsTest.refusal("null", "glonly");
		assertTrue(glOnlyNull.contains("NONE") && glOnlyNull.contains("windows for it headless"), glOnlyNull);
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
		final String glOnly = assertThrows(IllegalArgumentException.class, () -> Backends.select("vk-test", "glonly", vulkan, BackendsTest.windows(false))).getMessage();
		assertTrue(glOnly.contains("cannot show the render API VULKAN") && glOnly.contains("windows for it sdl, headless"), glOnly);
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
		// vulkan has no default window: it is not probed, the next backend is taken and the skip is announced
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windowsWithGl(false), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("gltest", selection.window().name());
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
		// glonly shows OpenGL only: vulkan is skipped unprobed
		final Backends.Selection selection = Backends.select(null, "glonly", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("glonly", selection.window().name());
		assertEquals(0, vulkan.probes);
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the window 'glonly' cannot show it"), announced.get(0));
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
				() -> Backends.select("vulkan", "glonly", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add)).getMessage();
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
		assertEquals("sdl", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		final String line = announced.get(0);
		assertFalse(line.contains("\n"), line);
		assertTrue(line.contains("'vulkan' cannot run") && line.contains("no Vulkan device fits") && line.contains("no timelineSemaphore")
				&& line.contains("'gl' (OPENGL) is used instead") && line.contains("-Dgale.backend=NAME"), line);
		assertEquals(1, vulkan.probes);
		assertEquals(1, gl.probes);
	}

	/** A Windows without a Vulkan driver has no vulkan-1.dll: without {@code --backend} the game opens in OpenGL (said once), with {@code --backend=vulkan} it is refused. */
	@Test
	void aWindowsWithoutVulkan1DllTakesOpenGlByDefaultAndRefusesVulkanAskedFor() {
		final String reason = "vulkan: no Vulkan loader: vulkan-1.dll (Cannot open library: vulkan-1.dll)";
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> reason);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = BackendsTest.choose(null, BackendsTest.preferred(vulkan, gl), announced);
		assertEquals("gl", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("vulkan-1.dll") && announced.get(0).contains("'gl' (OPENGL) is used instead"), announced.get(0));
		final String message = assertThrows(IllegalArgumentException.class, () -> BackendsTest.choose("vulkan", BackendsTest.preferred(vulkan, gl), new ArrayList<>())).getMessage();
		assertTrue(message.contains("vulkan-1.dll") && message.contains("no other is taken in its place"), message);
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
		final Backends.Selection selection = Backends.select(null, "GLONLY", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), line -> {
		});
		assertEquals("glonly", selection.window().name());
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
		return BackendsTest.preferenceIn(BackendsTest.windows(sdl), backend, window, preferred, announced);
	}

	private static Backends.Selection preferenceIn(final List<WindowBackendProvider> windows, final String backend, final String window,
			final String preferred, final List<String> announced) {
		final FakeBackend vulkan = new FakeBackend("vulkan", 50, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		return Backends.select(backend, window, preferred, List.of(gl, vulkan, BackendsTest.nullBackend()), windows, announced::add);
	}

	@Test
	void thePreferenceOfTheApplicationIsHonouredWhenTheWindowShowsTheApiAndCanOpen() {
		final List<String> announced = new ArrayList<>();
		final FakeSdlWindow sdl = new FakeSdlWindow(true, null, true);
		final Backends.Selection selection = BackendsTest.preference(null, null, "sdl", sdl, announced);
		assertEquals("gl", selection.backend().name());
		assertEquals("sdl", selection.window().name());
		assertEquals(List.of(), announced);
		// the name is read like -Dgale.window: case and blanks ignored
		assertEquals("sdl", BackendsTest.preference(null, null, " SDL ", sdl, announced).window().name());
		assertEquals("gl", BackendsTest.preference("gl", null, "sdl", sdl, announced).backend().name());
		assertEquals("sdl", BackendsTest.preference("gl", null, "sdl", sdl, announced).window().name());
		assertEquals(List.of(), announced);
		// none (null, blank) is the choice of before: the default window, SDL3 for OpenGL too since lot S5.4
		assertEquals("sdl", BackendsTest.preference(null, null, null, sdl, announced).window().name());
		assertEquals("sdl", BackendsTest.preference(null, null, "  ", sdl, announced).window().name());
		// a preference for glonly, which shows OpenGL, is taken (it is no default, a window to ask for)
		assertEquals("glonly", BackendsTest.preference(null, null, "glonly", sdl, announced).window().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void aPreferredWindowThatCannotOpenFallsBackToTheDefaultWindowWithOneWarningThatGivesTheReason() {
		final List<String> announced = new ArrayList<>();
		final String why = "SDL3 cannot initialise its video (No available video device)";
		// the default window of OpenGL is another one than SDL3 here (glonly is no default of OpenGL): the warning names it
		final Backends.Selection selection = BackendsTest.preferenceIn(BackendsTest.windowsWithGl(new FakeSdlWindow(true, why, true)), null, null, "sdl", announced);
		assertEquals("gl", selection.backend().name());
		assertEquals("gltest", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the preferred window 'sdl' cannot open (" + why + ")") && announced.get(0).contains("the window 'gltest' (OPENGL) is used instead"),
				announced.get(0));
		// a backend named is no different: the window falls back, one line
		announced.clear();
		final Backends.Selection named = BackendsTest.preferenceIn(BackendsTest.windowsWithGl(new FakeSdlWindow(true, why, true)), "gl", null, "sdl", announced);
		assertEquals("gltest", named.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains(why), announced.get(0));
		// SDL3 being the only window of OpenGL, nothing replaces it: the refusal gives the reason
		announced.clear();
		final String refused = assertThrows(IllegalArgumentException.class,
				() -> BackendsTest.preference("gl", null, "sdl", new FakeSdlWindow(true, why, true), announced)).getMessage();
		assertTrue(refused.contains("by default") && refused.contains(why), refused);
		// a probe that throws is a reason too
		announced.clear();
		final WindowBackendProvider broken = new FakeSdlWindow(true, null, true) {
			@Override
			public String unavailable(final RenderApi api) {
				throw new IllegalStateException("native access denied");
			}
		};
		final List<WindowBackendProvider> windows = new ArrayList<>(BackendsTest.windowsWithGl(true));
		windows.replaceAll(window -> window.name().equals("sdl") ? broken : window);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		assertEquals("gltest", Backends.select(null, null, "sdl", List.of(gl), windows, announced::add).window().name());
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
				BackendsTest.windowsWithGl(new FakeSdlWindow(true, null, true) {
					@Override
					public String unavailable(final RenderApi api) {
						return api == RenderApi.OPENGL ? why : null;
					}
				}), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("gltest", selection.window().name());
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
				BackendsTest.windowsWithGl(new FakeSdlWindow(false, why, true)), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("gltest", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		final String line = announced.get(0);
		assertEquals(1, BackendsTest.occurrences(line, why), line);
		assertTrue(line.contains("'vulkan' (VULKAN) is skipped, no window shows it by default (the window 'sdl' cannot open (" + why + "))")
				&& line.contains("the preferred window 'sdl' cannot open (for the reason given above)")
				&& line.contains("the window 'gltest' (OPENGL) is used instead"), line);
	}

	private static int occurrences(final String text, final String part) {
		int count = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
			count++;
		}
		return count;
	}

	@Test
	void aWindowThatMayFailToOpenHasAFallbackOnlyWhenAnotherBackendCanTakeItsPlace() {
		final List<String> announced = new ArrayList<>();
		final FakeSdlWindow sdl = new FakeSdlWindow(true, null, true);
		// the preference is taken: there is no other window since lot S5.6 (the window-to-window fallback of lot S1.7 is gone), but the next
		// backend stands behind it, in a new window of the same provider, for a window that passes its probe and then fails to open
		// (the backends of this helper put vulkan below gl, so a window that fails to open for gl is tried again for vulkan, in a new SDL window)
		final Backends.Selection preferred = BackendsTest.preference(null, null, "sdl", sdl, announced);
		assertEquals("sdl", preferred.window().name());
		assertEquals("sdl", preferred.fallback().name());
		assertEquals("vulkan", preferred.fallbackBackend().name());
		final Backends.Selection withOther = BackendsTest.preferenceIn(BackendsTest.windowsWithGl(sdl), null, null, "sdl", announced);
		assertEquals("sdl", withOther.window().name());
		assertEquals("sdl", withOther.fallback().name(), "another window that shows OpenGL does not take the place of the failed one");
		assertEquals("vulkan", withOther.fallbackBackend().name());
		assertNull(BackendsTest.preferenceIn(BackendsTest.windowsWithGl(sdl), "gl", null, "sdl", announced).fallback(), "a backend named has nothing behind its window");
		// pinned by -Dgale.window (or --window): never replaced
		assertNull(BackendsTest.preference(null, "sdl", "sdl", sdl, announced).fallback());
		assertNull(BackendsTest.preference(null, "sdl", null, sdl, announced).fallback());
		assertNull(BackendsTest.preference("gl", "sdl", "glonly", sdl, announced).fallback());
		// the default window of OpenGL itself: nothing to fall back to (and no other backend below it)
		assertNull(Backends.select(null, null, null, List.of(new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null), BackendsTest.nullBackend()),
				BackendsTest.windows(sdl), announced::add).fallback());
		// the preference for glonly (a window to ask for) has no window behind it any more (the fallback of lot S1.7 to the default window is gone)
		assertNull(Backends.select(null, null, "glonly", List.of(new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null), BackendsTest.nullBackend()),
				BackendsTest.windows(sdl), announced::add).fallback());
		// the window that replaces a preference that cannot open has no fallback either
		assertNull(BackendsTest.preferenceIn(BackendsTest.windowsWithGl(new FakeSdlWindow(true, "no display", true)), null, null, "sdl", announced).fallback());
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
		// -Dgale.window=glonly with a preference for sdl: glonly, the preference is not even probed
		final FakeSdlWindow unavailable = new FakeSdlWindow(true, "no display", true);
		assertEquals("glonly", BackendsTest.preference(null, "glonly", "sdl", unavailable, announced).window().name());
		assertEquals("glonly", BackendsTest.preference("gl", "GLONLY", "sdl", sdl, announced).window().name());
		// and the other way
		assertEquals("sdl", BackendsTest.preference(null, "sdl", "glonly", sdl, announced).window().name());
		assertEquals(List.of(), announced);
		// a window asked that cannot show the API is refused, the preference does not bend it
		final String refused = assertThrows(IllegalArgumentException.class, () -> BackendsTest.preference("gl", "headless", "sdl", sdl, announced)).getMessage();
		assertTrue(refused.contains("'headless'") && refused.contains("OPENGL"), refused);
		assertTrue(announced.isEmpty(), announced.toString());
	}

	@Test
	void aPreferredWindowThatCannotShowTheApiGivesTheDefaultWindowOfTheApiWithoutWarning() {
		final List<String> announced = new ArrayList<>();
		// the sdl of before S1.4 shows Vulkan only: OpenGL, named, goes to the default window of OpenGL
		final FakeSdlWindow vulkanOnly = new FakeSdlWindow(true, "no display", false);
		assertEquals("gltest", BackendsTest.preferenceIn(BackendsTest.windowsWithGl(vulkanOnly), "gl", null, "sdl", announced).window().name());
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
		assertEquals("sdl", selection.window().name());
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("the preferred window 'sdl3' is unknown") && announced.get(0).contains("glonly, headless"), announced.get(0));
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
		assertEquals("sdl", selection.window().name());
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
		assertNull(selection.fallback());
		assertNull(selection.fallbackBackend());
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
	void aPinnedWindowThatShowsOpenGlOnlyMakesTheDefaultChoiceTakeOpenGl() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, "glonly", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("glonly", selection.window().name());
		assertEquals(0, vulkan.probes);
		// a pinned window is a choice of the user: one line says the backend was passed over, no error
		assertEquals(1, announced.size(), announced.toString());
		assertTrue(announced.get(0).contains("'vulkan' (VULKAN) is skipped, the window 'glonly' cannot show it"), announced.get(0));
	}

	@Test
	void aPreferredWindowThatShowsOpenGlOnlyMakesTheDefaultChoiceTakeOpenGlWithoutAWord() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		final Backends.Selection selection = Backends.select(null, null, "glonly", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("glonly", selection.window().name());
		assertEquals(0, vulkan.probes);
		assertEquals(List.of(), announced);
		// the same with SDL3 that shows OpenGL too: the preference for glonly still means OpenGL
		assertEquals("gl", Backends.select(null, null, "GLONLY", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(new FakeSdlWindow(true, null, true)),
				announced::add).backend().name());
		assertEquals(List.of(), announced);
		// Vulkan alone (no OpenGL on the class path): the preference of glonly cannot be honoured, the default window is taken
		final Backends.Selection alone = Backends.select(null, null, "glonly", List.of(vulkan, BackendsTest.nullBackend()), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", alone.backend().name());
		assertEquals("sdl", alone.window().name());
		assertEquals(List.of(), announced);
	}

	@Test
	void aPreferredSdlWindowThatCannotOpenIsRefusedAndOneThatFailsToOpenGivesOpenGlInANewSdlWindow() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// SDL3 missing: Vulkan has no window, gl in the window of the preference, which cannot open: no other default window (glonly is
		// never one), so the refusal names SDL3; with another default window of OpenGL, that one, one line
		final String missingWhy = "SDL3 cannot be loaded";
		final String refusal = assertThrows(IllegalArgumentException.class, () -> Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(false, missingWhy, true)), announced::add)).getMessage();
		assertTrue(refusal.contains("by default") && refusal.contains(missingWhy), refusal);
		final Backends.Selection missing = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windowsWithGl(new FakeSdlWindow(false, missingWhy, true)), announced::add);
		assertEquals("gl", missing.backend().name());
		assertEquals("gltest", missing.window().name());
		assertEquals(1, announced.size(), announced.toString());
		announced.clear();
		// SDL3 there and its probe says nothing: Vulkan in SDL, and if the window fails to open, OpenGL in a new SDL window stands behind it
		final Backends.Selection taken = Backends.select(null, null, "sdl", BackendsTest.preferred(vulkan, gl),
				BackendsTest.windows(new FakeSdlWindow(true, null, true)), announced::add);
		assertEquals("vulkan", taken.backend().name());
		assertEquals("sdl", taken.window().name());
		assertEquals("sdl", taken.fallback().name());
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
	void whenNoDrawingBackendHasADefaultWindowTheRefusalGivesTheReasonOfSdl3AndTheWayOut() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final String why = "libSDL3.so.0 cannot be loaded";
		final List<RenderBackendProvider> backends = BackendsTest.preferred(vulkan, gl);
		final String refusal = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, null, null, backends, BackendsTest.windows(new FakeSdlWindow(false, why, true)), message -> {
				})).getMessage();
		// both backends are named (not only the one of the highest priority), SDL3's reason is given once, and the way out
		assertTrue(refusal.contains("by default") && refusal.contains("'vulkan' (VULKAN)") && refusal.contains("'gl' (OPENGL)"), refusal);
		assertEquals(1, refusal.split(why, -1).length - 1, refusal);
		assertTrue(refusal.contains("-Dgale.window=headless") && !refusal.contains("-Dgale.window=awt"), refusal);
		assertFalse(refusal.contains("ask for one with"), "no longer the refusal of the backend of the highest priority alone: " + refusal);
		// the same without a reason from the window: the dedicated message too
		final String noReason = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, null, null, backends, BackendsTest.windows(false), message -> {
				})).getMessage();
		assertTrue(noReason.contains("SDL3") && noReason.contains("-Dgale.window=headless") && !noReason.contains("-Dgale.window=awt"), noReason);
		// a window or a backend named keeps its own refusal
		final String named = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("gl", null, null, backends, BackendsTest.windows(new FakeSdlWindow(false, why, true)), message -> {
				})).getMessage();
		assertTrue(named.contains("'gl'") && named.contains(why) && !named.contains("'vulkan' (VULKAN)"), named);
		// one default window of OpenGL is enough: no refusal
		assertEquals("gltest", Backends.select(null, null, null, backends, BackendsTest.windowsWithGl(new FakeSdlWindow(false, why, true)), message -> {
		}).window().name());
	}

	@Test
	void theDefaultWindowOfVulkanHasOpenGlInANewSdlWindowBehindItWhenNobodyPinnedAWindow() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// an application that never calls setPreferredWindow (the samples of ewol and ege): SDL3 passes its probe and SDL_CreateWindow may still fail
		final Backends.Selection taken = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add);
		assertEquals("vulkan", taken.backend().name());
		assertEquals("sdl", taken.window().name());
		assertEquals("sdl", taken.fallback().name());
		assertEquals("gl", taken.fallbackBackend().name());
		assertEquals(List.of(), announced);
		// a window pinned, or a backend named: refused, never replaced
		assertNull(Backends.select(null, "sdl", null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add).fallbackBackend());
		assertNull(Backends.select("vulkan", null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), announced::add).fallbackBackend());
		// Vulkan alone, or with OpenGL that cannot run: nothing behind it
		assertNull(Backends.select(null, null, null, List.of(vulkan, BackendsTest.nullBackend()), BackendsTest.windows(true), announced::add).fallbackBackend());
		final FakeBackend brokenGl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> "no OpenGL 4.5");
		assertNull(Backends.select(null, null, null, BackendsTest.preferred(vulkan, brokenGl), BackendsTest.windows(true), announced::add).fallbackBackend());
		// OpenGL taken by default where Vulkan has no window: no Vulkan behind it
		assertNull(Backends.select(null, null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windowsWithGl(false), announced::add).fallbackBackend());
		// OpenGL taken by default in SDL (Vulkan cannot run): nothing behind it
		final FakeBackend brokenVulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> "no loader");
		assertNull(Backends.select(null, null, null, BackendsTest.preferred(brokenVulkan, gl), BackendsTest.windows(true), announced::add).fallbackBackend());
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
	void vulkanNamedWithAWindowThatShowsOpenGlOnlyIsRefusedBeforeAnyProbe() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final String refused = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("vulkan", "glonly", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), line -> {
				})).getMessage();
		assertTrue(refused.contains("'glonly'") && refused.contains("cannot show the render API VULKAN"), refused);
		assertEquals(0, vulkan.probes);
		// a preference for glonly does not bend a backend named either
		assertEquals("vulkan", Backends.select("vulkan", null, "glonly", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(true), line -> {
		}).backend().name());
	}

	@Test
	void headlessIsNeverTheDefaultWindowOfVulkan() {
		final FakeBackend vulkan = new FakeBackend("vulkan", 200, RenderApi.VULKAN, () -> null);
		final FakeBackend gl = new FakeBackend("gl", 100, RenderApi.OPENGL, () -> null);
		final List<String> announced = new ArrayList<>();
		// no SDL3: Vulkan is skipped (headless shows it but is not its default), OpenGL in the other default window of OpenGL
		final Backends.Selection selection = Backends.select(null, null, BackendsTest.preferred(vulkan, gl), BackendsTest.windowsWithGl(false), announced::add);
		assertEquals("gl", selection.backend().name());
		assertEquals("gltest", selection.window().name());
		// asked for, headless draws Vulkan off screen
		assertEquals("headless", Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add).window().name());
		assertEquals("vulkan", Backends.select(null, "headless", BackendsTest.preferred(vulkan, gl), BackendsTest.windows(false), announced::add).backend().name());
	}
}
