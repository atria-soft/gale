package org.atriasoft.gale.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.render.RenderBackendProvider;

/**
 * The boundaries of the modules of gale (doc/RENDER_R5.md), checked on the test class path of each module, which Maven builds
 * from its pom, the transitive dependencies included: no LWJGL in any module (lot S5.8: OpenGL is called through FFM), each render backend only where it is declared.
 * Shared by the tests of the four modules through the test-jar of gale.
 */
public final class ModuleBoundary {
	/** A class of each jar of LWJGL that gale-gl used to take, the core and OpenGL: none is on the class path of any module any more. */
	public static final List<String> LWJGL = List.of("org.lwjgl.system.Library", "org.lwjgl.opengl.GL");
	/** The native libraries of LWJGL, no more on a class path. */
	public static final List<String> LWJGL_NATIVES = List.of("linux/x64/org/lwjgl/liblwjgl.so", "linux/x64/org/lwjgl/opengl/liblwjgl_opengl.so");
	/** The OpenGL backend, module gale-gl. */
	public static final String GL = "org.atriasoft.gale.render.gl.GlDevice";
	/** The Vulkan backend, module gale-vk. */
	public static final String VULKAN = "org.atriasoft.gale.render.vk.VulkanDevice";
	/** The null backend, module gale-null. */
	public static final String NULL = "org.atriasoft.gale.render.nil.NullDevice";

	private ModuleBoundary() {
	}

	/**
	 * Whether a class is on the class path, without initializing it.
	 * @param name the binary name of the class
	 * @return true when it loads
	 */
	public static boolean present(final String name) {
		try {
			Class.forName(name, false, ModuleBoundary.class.getClassLoader());
			return true;
		} catch (final ClassNotFoundException e) {
			return false;
		}
	}

	/**
	 * Fails when one of the classes is on the class path.
	 * @param module the module checked, for the message
	 * @param names the binary names of the classes
	 */
	public static void assertAbsent(final String module, final List<String> names) {
		for (final String name : names) {
			assertThrows(ClassNotFoundException.class, () -> Class.forName(name, false, ModuleBoundary.class.getClassLoader()),
					name + " is on the test class path of " + module + ": a dependency brought it (mvn dependency:tree -Dverbose)");
		}
	}

	/**
	 * Fails when one of the classes is not on the class path.
	 * @param module the module checked, for the message
	 * @param names the binary names of the classes
	 */
	public static void assertPresent(final String module, final List<String> names) {
		final List<String> missing = new ArrayList<>();
		for (final String name : names) {
			if (!ModuleBoundary.present(name)) {
				missing.add(name);
			}
		}
		assertEquals(List.of(), missing, "missing from the test class path of " + module);
	}

	/**
	 * The names of the render backends declared on the class path ({@link Backends#renderBackends()}).
	 * @return the names, the highest priority first
	 */
	public static List<String> renderBackends() {
		final List<String> names = new ArrayList<>();
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			names.add(backend.name());
		}
		return names;
	}
}
