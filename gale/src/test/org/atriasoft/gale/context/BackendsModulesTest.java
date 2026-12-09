package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.window.WindowBackend;
import org.junit.jupiter.api.Test;

/**
 * Each render backend is a module of its own (doc/RENDER_R5.md): the base of gale declares none, and a backend asked for whose
 * module is missing is refused with the name of the module to add. Nothing is opened.
 */
class BackendsModulesTest {
	/** A backend that is never probed nor opened here. */
	private record FakeBackend(String name, int priority, RenderApi api) implements RenderBackendProvider {
		@Override
		public RenderDevice create(final WindowBackend window) {
			throw new UnsupportedOperationException("never opened here");
		}
	}

	private static final FakeBackend GL = new FakeBackend("gl", 100, RenderApi.OPENGL);
	private static final FakeBackend NULL = new FakeBackend("null", 0, RenderApi.NONE);

	private static String refusal(final String backend, final List<RenderBackendProvider> backends) {
		return assertThrows(IllegalArgumentException.class, () -> Backends.select(backend, null, backends, Backends.windowBackends()))
				.getMessage();
	}

	@Test
	void theBaseOfGaleDeclaresNoRenderBackend() {
		assertEquals(List.of(), Backends.renderBackends(), "a render backend is a module of its own: gale-gl, gale-vk, gale-null");
	}

	@Test
	void aClassPathWithoutAnyBackendNamesTheirModules() {
		final String message = BackendsModulesTest.refusal(null, Backends.renderBackends());
		assertTrue(message.startsWith("No render backend found on the class path") && message.contains("org.atriasoft:gale-gl (gl)")
				&& message.contains("org.atriasoft:gale-vk (vulkan)") && message.contains("org.atriasoft:gale-null (null)")
				&& message.contains("runtime scope"), message);
	}

	@Test
	void aBackendOfGaleWhoseModuleIsMissingIsRefusedWithTheModuleToAdd() {
		final String vulkan = BackendsModulesTest.refusal("Vulkan", List.of(BackendsModulesTest.GL, BackendsModulesTest.NULL));
		assertTrue(vulkan.contains("'vulkan'") && vulkan.contains("-Dgale.backend") && vulkan.contains("add the module org.atriasoft:gale-vk")
				&& vulkan.contains("available gl, null"), vulkan);
		final String gl = BackendsModulesTest.refusal("gl", List.of(BackendsModulesTest.NULL));
		assertTrue(gl.contains("add the module org.atriasoft:gale-gl") && gl.contains("available null"), gl);
		final String nil = BackendsModulesTest.refusal("null", List.of(BackendsModulesTest.GL));
		assertTrue(nil.contains("add the module org.atriasoft:gale-null") && nil.contains("available gl"), nil);
	}

	@Test
	void anUnknownBackendIsStillRefusedWithTheNamesAvailable() {
		final String message = BackendsModulesTest.refusal("metal", List.of(BackendsModulesTest.GL, BackendsModulesTest.NULL));
		assertTrue(message.startsWith("Unknown render backend 'metal'") && message.contains("available gl, null"), message);
	}

	@Test
	void theNullBackendAloneNamesTheModulesThatDraw() {
		final String message = BackendsModulesTest.refusal(null, List.of(BackendsModulesTest.NULL));
		assertTrue(message.startsWith("No render backend draws") && message.contains("org.atriasoft:gale-gl (gl)")
				&& message.contains("org.atriasoft:gale-vk (vulkan)") && !message.contains("gale-null"), message);
	}
}
