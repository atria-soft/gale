package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;
import org.junit.jupiter.api.Test;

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

	private static Backends.Selection select(final String backend, final String window) {
		return Backends.select(backend, window, Backends.renderBackends(), Backends.windowBackends());
	}

	private static String refusal(final String backend, final String window) {
		return assertThrows(IllegalArgumentException.class, () -> BackendsTest.select(backend, window)).getMessage();
	}

	@Test
	void theProvidersOfGaleAreFoundByServiceLoaderHighestPriorityFirst() {
		assertEquals(List.of("gl", "vulkan", "null"), BackendsTest.backendNames());
		assertEquals(List.of("awt", "headless"), BackendsTest.windowNames());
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
		assertTrue(message.contains("'metal'") && message.contains("-Dgale.backend") && message.contains("gl, vulkan, null"), message);
	}

	@Test
	void vulkanIsShownByTheHeadlessWindowOnRequestOnly() {
		final String message = BackendsTest.refusal("vulkan", null);
		assertTrue(message.contains("VULKAN") && message.contains("-Dgale.window=NAME") && message.contains("headless"), message);
		final Backends.Selection selection = BackendsTest.select("vulkan", "headless");
		assertEquals("vulkan", selection.backend().name());
		assertEquals("headless", selection.window().name());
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
	void aVulkanBackendHasNoDefaultWindowButTheHeadlessOneOnRequest() {
		final List<RenderBackendProvider> vulkan = List.of(BackendsTest.backendOf("vk-test", RenderApi.VULKAN));
		final String message = assertThrows(IllegalArgumentException.class, () -> Backends.select("vk-test", null, vulkan, Backends.windowBackends()))
				.getMessage();
		assertTrue(message.contains("VULKAN") && message.contains("by default") && message.contains("-Dgale.window") && message.contains("windows for it headless"),
				message);
		assertEquals("headless", Backends.select("vk-test", "headless", vulkan, Backends.windowBackends()).window().name());
		final String awt = assertThrows(IllegalArgumentException.class, () -> Backends.select("vk-test", "awt", vulkan, Backends.windowBackends())).getMessage();
		assertTrue(awt.contains("cannot show the render API VULKAN") && awt.contains("windows for it headless"), awt);
		// the null backend keeps the headless window as its default
		assertEquals("headless", Backends.select("null", null, Backends.renderBackends(), Backends.windowBackends()).window().name());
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
				() -> Backends.select(null, null, nullOnly, Backends.windowBackends())).getMessage();
		assertTrue(message.contains("-Dgale.backend=null"), message);
	}

	@Test
	void aClassPathWithoutAnyServiceFileIsReportedAsSuch() {
		final String noBackend = assertThrows(IllegalArgumentException.class,
				() -> Backends.select(null, null, List.of(), Backends.windowBackends())).getMessage();
		assertTrue(noBackend.contains("No render backend found on the class path")
				&& noBackend.contains("META-INF/services/org.atriasoft.gale.render.RenderBackendProvider"), noBackend);
		final String noWindow = assertThrows(IllegalArgumentException.class,
				() -> Backends.select("null", null, Backends.renderBackends(), List.of())).getMessage();
		assertTrue(noWindow.contains("No window found on the class path")
				&& noWindow.contains("META-INF/services/org.atriasoft.gale.window.WindowBackendProvider"), noWindow);
	}
}
