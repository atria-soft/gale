package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.UncheckedIOException;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector3i;
import org.atriasoft.etk.math.Vector4f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.OpenGL.ShaderType;
import org.atriasoft.gale.backend3d.OpenGL.StateFlag;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.render.gl.GlStateCache;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The facade follows the render API (RENDER_API.md R2.8, {@link FacadeMode}): every public entry of {@link OpenGL} and of
 * {@link GlInterop} throws under Vulkan, and every entry of the facade runs under the null backend without calling OpenGL (this
 * JVM has no OpenGL context: a call that reached LWJGL would crash the test JVM), tracking what it is told and giving sane defaults.
 */
@ExtendWith(FacadeModeGuard.class)
class FacadeModeTest {
	/** A legacy shader of the test resources, read by {@code shaderLoad} under the null backend too. */
	private static final Uri SHADER = new Uri("DATA", "apicheck/color.vert", "gale");

	private GlState saved;

	@BeforeEach
	void remember() {
		Gale.init();
		this.saved = OpenGL.captureState();
	}

	/** What the calls changed in the tracking goes back, as the other tests of the facade expect it. */
	@AfterEach
	void giveBack() {
		FacadeMode.set(RenderApi.NONE);
		try {
			OpenGL.restoreState(this.saved);
			OpenGL.lock();
			OpenGL.colorMask(true, true, true, true);
			OpenGL.bindVertexArray(0);
			OpenGL.threadHasNoMoreContext();
		} finally {
			FacadeMode.set(RenderApi.OPENGL);
		}
		// the null run deletes the texture 1 and the framebuffer 1 on the cache of the process, which outlives this class
		final GlState tracker = GlStateCache.shared().tracker();
		tracker.textureGenerated(1);
		tracker.framebufferGenerated(1);
		for (final StateFlag state : OpenGL.flagStates().values()) {
			state.current = false;
		}
		OpenGL.resetFlagState();
	}

	private static List<Method> entries(final Class<?> facade) {
		return Arrays.stream(facade.getDeclaredMethods())
				.filter(method -> Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers()) && !method.isSynthetic())
				.sorted(Comparator.comparing(Method::toString)).toList();
	}

	/** Harmless arguments: a unit, a name or a size of 1, the first value of an enum, a shader that exists. */
	private static Object[] arguments(final Method method) {
		final Class<?>[] types = method.getParameterTypes();
		final Object[] values = new Object[types.length];
		for (int i = 0; i < types.length; i++) {
			values[i] = FacadeModeTest.argument(types[i]);
		}
		return values;
	}

	private static Object argument(final Class<?> type) {
		if (type == int.class) {
			return 1;
		}
		if (type == long.class) {
			return 1L;
		}
		if (type == float.class) {
			return 1f;
		}
		if (type == boolean.class) {
			return false;
		}
		if (type == String.class || type == CharSequence.class) {
			return "in_value";
		}
		if (type.isEnum()) {
			return type.getEnumConstants()[0];
		}
		if (type == Color[].class) {
			return new Color[] { Color.BLACK };
		}
		if (type == Vector2f[].class) {
			return new Vector2f[] { new Vector2f(1, 1) };
		}
		if (type == Vector3f[].class) {
			return new Vector3f[] { new Vector3f(1, 1, 1) };
		}
		if (type.isArray()) {
			// int[], float[], byte[], ClearFlag[] (the buffers of a blit): one element of its default
			return Array.newInstance(type.getComponentType(), type.getComponentType().isEnum() ? 0 : 4);
		}
		if (type == Color.class) {
			return Color.BLACK;
		}
		if (type == Matrix4f.class) {
			return Matrix4f.IDENTITY;
		}
		if (type == Vector2f.class) {
			return new Vector2f(1, 1);
		}
		if (type == Vector2i.class) {
			return new Vector2i(1, 1);
		}
		if (type == Vector3f.class) {
			return new Vector3f(1, 1, 1);
		}
		if (type == Vector3i.class) {
			return new Vector3i(1, 1, 1);
		}
		if (type == Vector4f.class) {
			return new Vector4f(1, 1, 1, 1);
		}
		if (type == Uri.class) {
			return FacadeModeTest.SHADER;
		}
		if (type == GlState.class) {
			return new GlState();
		}
		if (type == ByteBuffer.class) {
			return ByteBuffer.allocateDirect(16);
		}
		if (type == FloatBuffer.class) {
			return ByteBuffer.allocateDirect(16).asFloatBuffer();
		}
		// the objects of GlInterop (devices, textures, buffers): its check comes before any use of them
		return null;
	}

	@Test
	void underVulkanEveryEntryOfTheFacadeAndOfGlInteropThrows() {
		final List<Method> entries = new ArrayList<>(FacadeModeTest.entries(OpenGL.class));
		entries.addAll(FacadeModeTest.entries(GlInterop.class));
		assertTrue(entries.size() > 150, "the whole facade is seen, saw " + entries.size() + " entries");
		final List<String> wrong = new ArrayList<>();
		FacadeMode.set(RenderApi.VULKAN);
		try {
			for (final Method method : entries) {
				final String expected = "OpenGL facade used under backend vulkan (" + method.getDeclaringClass().getSimpleName() + "."
						+ method.getName() + ")";
				try {
					method.invoke(null, FacadeModeTest.arguments(method));
					wrong.add(method + ": no exception");
				} catch (final InvocationTargetException e) {
					if (!(e.getCause() instanceof IllegalStateException) || !e.getCause().getMessage().startsWith(expected)) {
						wrong.add(method + ": " + e.getCause());
					}
				} catch (final IllegalAccessException e) {
					wrong.add(method + ": " + e);
				}
			}
		} finally {
			FacadeMode.set(RenderApi.OPENGL);
		}
		assertEquals(List.of(), wrong);
	}

	/** The entries of GlInterop that reach OpenGL: under the null backend they refuse, before any call. */
	private static final List<String> GL_INTEROP_ON_OPENGL = List.of("adoptProgram", "vertexArray", "uploadForFacade", "uploadBufferForFacade", "wrap",
			"currentTarget");

	/** Tell if an entry of GlInterop calls OpenGL: the ones above, and glName(texture, sampler) which sets sampler parameters. */
	private static boolean callsOpenGl(final Method method) {
		return FacadeModeTest.GL_INTEROP_ON_OPENGL.contains(method.getName()) || method.getName().equals("glName") && method.getParameterCount() == 2;
	}

	@Test
	void underTheNullBackendEveryEntryOfTheFacadeAndOfGlInteropRunsWithoutOpenGl() {
		final List<Method> entries = new ArrayList<>(FacadeModeTest.entries(OpenGL.class));
		entries.addAll(FacadeModeTest.entries(GlInterop.class));
		final List<String> failed = new ArrayList<>();
		FacadeMode.set(RenderApi.NONE);
		for (final Method method : entries) {
			// a native call without a context aborts the JVM without a word: the entry about to run is told first, so that the
			// last line of the log names the culprit
			System.err.println("FacadeModeTest null run: " + method);
			System.err.flush();
			final boolean interop = method.getDeclaringClass() == GlInterop.class;
			try {
				method.invoke(null, FacadeModeTest.arguments(method));
				if (interop && FacadeModeTest.callsOpenGl(method)) {
					failed.add(method + ": no refusal under the null backend");
				}
			} catch (final InvocationTargetException e) {
				// the other entries of GlInterop need an object of a device, which a test of the null backend does not have
				final boolean refused = e.getCause() instanceof IllegalStateException && e.getCause().getMessage().contains("null backend");
				if (!interop) {
					failed.add(method + ": " + e.getCause());
				} else if (FacadeModeTest.callsOpenGl(method)) {
					if (!refused) {
						failed.add(method + ": " + e.getCause());
					}
				} else if (!(e.getCause() instanceof NullPointerException)) {
					failed.add(method + ": " + e.getCause());
				}
			} catch (final IllegalAccessException e) {
				failed.add(method + ": " + e);
			}
		}
		assertEquals(List.of(), failed, "an entry reached OpenGL, or failed, under the null backend");
	}

	@Test
	void underTheNullBackendTheQueriesGiveSaneDefaults() {
		FacadeMode.set(RenderApi.NONE);
		final int texture = OpenGL.glGenTextures();
		final int framebuffer = OpenGL.glGenFramebuffers();
		assertTrue(texture > 0 && framebuffer > 0 && OpenGL.glGenRenderbuffers() > 0 && OpenGL.genBuffers() > 0, "names are never 0");
		assertNotEquals(texture, framebuffer, "never twice");
		final int[] buffers = new int[2];
		assertFalse(OpenGL.genBuffers(buffers), "no error");
		assertTrue(buffers[0] > 0 && buffers[1] > 0);
		assertTrue(OpenGL.checkFramebufferStatus(), "complete");
		final int program = OpenGL.programCreate();
		final int shader = OpenGL.shaderLoad(FacadeModeTest.SHADER, ShaderType.VERTEX);
		assertTrue(program > 0 && shader > 0);
		assertTrue(OpenGL.programAttach(program, shader));
		assertTrue(OpenGL.programCompile(program), "linked");
		assertTrue(OpenGL.programStatus(program).linked());
		assertEquals(0, OpenGL.programGetUniformLocation(program, "in_matrix"), "every uniform is active");
		assertEquals(0, OpenGL.programGetAttributeLocation(program, "in_position"), "every attribute is active");
		assertThrows(UncheckedIOException.class, () -> OpenGL.shaderLoad(new Uri("DATA", "apicheck/none.vert", "gale"), ShaderType.VERTEX),
				"a missing shader is an error as under OpenGL");
		final BufferedImage image = OpenGL.readPixels(0, 0, 3, 2);
		assertEquals(3, image.getWidth());
		assertEquals(2, image.getHeight());
		assertEquals(0, image.getRGB(1, 1), "blank");
		assertEquals(0, OpenGL.framebufferSamples());
		assertEquals(4, OpenGL.maxSamples());
	}

	@Test
	void underTheNullBackendTheFacadeTracksWhatItIsTold() {
		FacadeMode.set(RenderApi.NONE);
		OpenGL.threadHasContext();
		assertTrue(OpenGL.hasContext());
		OpenGL.clearColor(new Color(0.25f, 0.5f, 0.75f, 1f));
		assertEquals(new Color(0.25f, 0.5f, 0.75f, 1f), OpenGL.getClearColor());
		OpenGL.setViewPort(new Vector2i(2, 3), new Vector2i(40, 30));
		assertEquals(new Vector2f(40, 30), OpenGL.getViewportSize());
		OpenGL.programUse(7);
		assertEquals(7, OpenGL.currentProgram());
		OpenGL.bindFramebuffer(5);
		assertEquals(5, OpenGL.currentFramebuffer());
		OpenGL.depthFunc(CompareFunc.LEQUAL);
		assertEquals(CompareFunc.LEQUAL, OpenGL.getDepthFunc());
		OpenGL.enable(Flag.flag_blend);
		assertFalse(OpenGL.isFlagApplied(Flag.flag_blend), "asked for, not applied yet");
		OpenGL.drawArrays(OpenGL.RenderMode.TRIANGLE, 0, 3);
		assertTrue(OpenGL.isFlagApplied(Flag.flag_blend), "a draw applies the flags asked for, as under OpenGL");
		try (OpenGL.StateScope scope = OpenGL.saveState()) {
			OpenGL.bindFramebuffer(9);
			OpenGL.setViewPort(new Vector2i(0, 0), new Vector2i(8, 8));
		}
		assertEquals(5, OpenGL.currentFramebuffer(), "a scope gives the state back");
		assertEquals(new Vector2f(40, 30), OpenGL.getViewportSize());
	}

	@Test
	void insideAPassOfTheRenderApiAnotherFramebufferIsRefused() {
		// tested under the null backend, which has no context: the refusal comes before any call to OpenGL
		FacadeMode.set(RenderApi.NONE);
		OpenGL.bindFramebuffer(5);
		OpenGL.bindReadFramebuffer(7);
		final GlStateCache cache = GlStateCache.shared();
		cache.beginPass();
		try {
			assertThrows(IllegalStateException.class, () -> OpenGL.bindFramebuffer(6));
			assertThrows(IllegalStateException.class, () -> OpenGL.bindDrawFramebuffer(0));
			assertThrows(IllegalStateException.class, () -> OpenGL.bindReadFramebuffer(6));
			assertThrows(IllegalStateException.class, () -> OpenGL.glDeleteFramebuffers(5), "deleting it would bind the framebuffer 0");
			assertThrows(IllegalStateException.class, () -> OpenGL.glDeleteFramebuffers(7), "the framebuffer read from, bound before the pass");
			OpenGL.bindFramebuffer(5);
			OpenGL.bindDrawFramebuffer(5);
			OpenGL.glDeleteFramebuffers(6);
			assertEquals(5, OpenGL.currentFramebuffer());
		} finally {
			cache.endPass();
		}
		OpenGL.bindFramebuffer(0);
		assertEquals(0, OpenGL.currentFramebuffer(), "allowed once the pass is closed");
	}

	@Test
	void theRefusalNamesTheEntryTheCallerUsed() {
		FacadeMode.set(RenderApi.VULKAN);
		final IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> OpenGL.setViewPort(new Vector2f(0, 0), new Vector2f(4, 4)));
		assertTrue(refused.getMessage().startsWith("OpenGL facade used under backend vulkan (OpenGL.setViewPort)"), refused.getMessage());
		assertFalse(FacadeMode.isUsable());
		FacadeMode.set(RenderApi.NONE);
		assertTrue(FacadeMode.isUsable());
		assertFalse(FacadeMode.callsGl());
		assertEquals(RenderApi.NONE, FacadeMode.set(RenderApi.OPENGL), "set gives back what it replaces");
		assertTrue(FacadeMode.callsGl());
	}
}
