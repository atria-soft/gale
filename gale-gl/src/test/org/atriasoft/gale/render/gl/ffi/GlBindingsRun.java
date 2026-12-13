package org.atriasoft.gale.render.gl.ffi;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks the generated OpenGL bindings against a real context: the functions loaded by {@code eglGetProcAddress}, then a shader, a
 * buffer, a texture, a framebuffer, a draw, a read back and a fence through them, with the critical calls and without
 * (SDL_S5.md section 3.5, lot S5.7). The context is made by EGL without a window or a display server (the surfaceless platform of
 * Mesa) and <b>only on the software renderer</b>: the run refuses to start unless {@code LIBGL_ALWAYS_SOFTWARE=1} and
 * {@code GALLIUM_DRIVER=llvmpipe} are set, {@code __EGL_VENDOR_LIBRARY_FILENAMES} names Mesa vendor file(s) only and no {@code DISPLAY} or {@code WAYLAND_DISPLAY} is, and refuses to create a context unless EGL_VENDOR says Mesa and to draw unless the
 * renderer string says llvmpipe (tools/gl-bindings-check.sh sets all of it). Exit status 0 when every check passed, 1 when one
 * failed, 2 when the run refuses to start or the renderer is not llvmpipe. Test sources, never in a unit test: it loads libEGL.
 */
public final class GlBindingsRun {
	private static final int EGL_VENDOR = 0x3053;
	private static final int EGL_NONE = 0x3038;
	private static final int EGL_SURFACE_TYPE = 0x3033;
	private static final int EGL_PBUFFER_BIT = 0x0001;
	private static final int EGL_RENDERABLE_TYPE = 0x3040;
	private static final int EGL_OPENGL_BIT = 0x0008;
	private static final int EGL_OPENGL_API = 0x30A2;
	private static final int EGL_CONTEXT_MAJOR_VERSION = 0x3098;
	private static final int EGL_CONTEXT_MINOR_VERSION = 0x30FB;
	private static final int EGL_CONTEXT_OPENGL_PROFILE_MASK = 0x30FD;
	private static final int EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT = 0x0001;
	private static final int EGL_PLATFORM_SURFACELESS_MESA = 0x31DD;
	private static final String VERTEX = "#version 450 core\nvoid main() {\n\tvec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);\n\tgl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);\n}\n";
	private static final String FRAGMENT = "#version 450 core\nlayout(location = 0) uniform vec4 tint;\nlayout(location = 0) out vec4 color;\nvoid main() {\n\tcolor = tint;\n}\n";
	private static final int SIZE = 16;

	private static int failures;

	private GlBindingsRun() {
	}

	private static void check(final String what, final boolean ok) {
		System.out.println((ok ? "PASS " : "FAIL ") + what);
		if (!ok) {
			GlBindingsRun.failures++;
		}
	}

	private static MethodHandle egl(final SymbolLookup lookup, final String name, final FunctionDescriptor descriptor) {
		return Linker.nativeLinker().downcallHandle(lookup.find(name).orElseThrow(() -> new IllegalStateException(name + " is not in libEGL")), descriptor);
	}

	/** The software-only guard: nothing is created before it passes. */
	private static void requireSoftware() {
		final String missing = !"1".equals(System.getenv("LIBGL_ALWAYS_SOFTWARE")) ? "LIBGL_ALWAYS_SOFTWARE=1 is not set"
				: !"llvmpipe".equals(System.getenv("GALLIUM_DRIVER")) ? "GALLIUM_DRIVER=llvmpipe is not set"
				: !GlBindingsRun.onlyMesaVendors(System.getenv("__EGL_VENDOR_LIBRARY_FILENAMES")) ? "__EGL_VENDOR_LIBRARY_FILENAMES is not set to Mesa vendor file(s) (*mesa*.json)"
				: System.getenv("DISPLAY") != null ? "DISPLAY is set" : System.getenv("WAYLAND_DISPLAY") != null ? "WAYLAND_DISPLAY is set" : null;
		if (missing != null) {
			System.err.println("GlBindingsRun: refused, " + missing + ": the check runs on llvmpipe only, never on a real GPU");
			System.exit(2);
		}
	}

	/** Whether the value names at least one file, and only Mesa ones (the EGL loader of glvnd would otherwise open another vendor, a real GPU). */
	private static boolean onlyMesaVendors(final String value) {
		if (value == null || value.isBlank()) {
			return false;
		}
		for (final String file : value.split(":")) {
			final String name = file.substring(file.lastIndexOf('/') + 1);
			if (!name.endsWith(".json") || !name.contains("mesa")) {
				return false;
			}
		}
		return true;
	}

	private static String string(final MemorySegment text) {
		return text.address() == 0 ? "" : text.reinterpret(4096).getString(0);
	}

	public static void main(final String[] args) throws Throwable {
		GlBindingsRun.requireSoftware();
		try (Arena arena = Arena.ofConfined()) {
			final SymbolLookup lookup = SymbolLookup.libraryLookup("libEGL.so.1", arena);
			final MethodHandle getProcAddress = GlBindingsRun.egl(lookup, "eglGetProcAddress", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			final MethodHandle getPlatformDisplay = GlBindingsRun.egl(lookup, "eglGetPlatformDisplay",
					FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			final MethodHandle initialize = GlBindingsRun.egl(lookup, "eglInitialize", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			final MethodHandle bindApi = GlBindingsRun.egl(lookup, "eglBindAPI", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
			final MethodHandle chooseConfig = GlBindingsRun.egl(lookup, "eglChooseConfig",
					FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
			final MethodHandle createContext = GlBindingsRun.egl(lookup, "eglCreateContext",
					FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			final MethodHandle makeCurrent = GlBindingsRun.egl(lookup, "eglMakeCurrent",
					FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			final MethodHandle destroyContext = GlBindingsRun.egl(lookup, "eglDestroyContext", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			final MethodHandle terminate = GlBindingsRun.egl(lookup, "eglTerminate", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

			final MemorySegment display = (MemorySegment) getPlatformDisplay.invokeExact(GlBindingsRun.EGL_PLATFORM_SURFACELESS_MESA, MemorySegment.NULL, MemorySegment.NULL);
			final MemorySegment version = arena.allocate(8);
			if (display.address() == 0 || (int) initialize.invokeExact(display, version, version.asSlice(4)) == 0) {
				System.err.println("GlBindingsRun: no EGL surfaceless display");
				System.exit(2);
			}
			final MethodHandle queryString = GlBindingsRun.egl(lookup, "eglQueryString", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
			final String eglVendor = GlBindingsRun.string((MemorySegment) queryString.invokeExact(display, GlBindingsRun.EGL_VENDOR));
			if (!eglVendor.contains("Mesa")) {
				System.err.println("GlBindingsRun: the EGL vendor is '" + eglVendor + "', not Mesa: no context created, refusing to go on");
				System.exit(2);
			}
			if ((int) bindApi.invokeExact(GlBindingsRun.EGL_OPENGL_API) == 0) {
				System.err.println("GlBindingsRun: EGL has no OpenGL API");
				System.exit(2);
			}
			final MemorySegment configAttributes = arena.allocateFrom(ValueLayout.JAVA_INT, GlBindingsRun.EGL_SURFACE_TYPE, GlBindingsRun.EGL_PBUFFER_BIT,
					GlBindingsRun.EGL_RENDERABLE_TYPE, GlBindingsRun.EGL_OPENGL_BIT, GlBindingsRun.EGL_NONE);
			final MemorySegment config = arena.allocate(8);
			final MemorySegment configCount = arena.allocate(4);
			if ((int) chooseConfig.invokeExact(display, configAttributes, config, 1, configCount) == 0 || configCount.get(ValueLayout.JAVA_INT, 0) < 1) {
				System.err.println("GlBindingsRun: no EGL config");
				System.exit(2);
			}
			final MemorySegment contextAttributes = arena.allocateFrom(ValueLayout.JAVA_INT, GlBindingsRun.EGL_CONTEXT_MAJOR_VERSION, 4, GlBindingsRun.EGL_CONTEXT_MINOR_VERSION, 5,
					GlBindingsRun.EGL_CONTEXT_OPENGL_PROFILE_MASK, GlBindingsRun.EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT, GlBindingsRun.EGL_NONE);
			final MemorySegment context = (MemorySegment) createContext.invokeExact(display, config.get(ValueLayout.ADDRESS, 0), MemorySegment.NULL, contextAttributes);
			if (context.address() == 0 || (int) makeCurrent.invokeExact(display, MemorySegment.NULL, MemorySegment.NULL, context) == 0) {
				System.err.println("GlBindingsRun: no OpenGL 4.5 core context (EGL surfaceless)");
				System.exit(2);
			}
			final GlProcAddress provider = name -> {
				try {
					return (MemorySegment) getProcAddress.invokeExact(arena.allocateFrom(name));
				} catch (final Throwable error) {
					throw Gl.rethrow(error);
				}
			};
			int status;
			try {
				status = GlBindingsRun.run(provider, arena);
			} finally {
				final int released = (int) makeCurrent.invokeExact(display, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL);
				final int destroyed = (int) destroyContext.invokeExact(display, context);
				final int ended = (int) terminate.invokeExact(display);
				GlBindingsRun.check("the context is released, destroyed and the display terminated", released != 0 && destroyed != 0 && ended != 0);
			}
			System.out.println(GlBindingsRun.failures == 0 && status == 0 ? "gl-bindings-check: all passed" : "gl-bindings-check: " + GlBindingsRun.failures + " failed");
			System.exit(status != 0 ? status : GlBindingsRun.failures == 0 ? 0 : 1);
		}
	}

	private static int run(final GlProcAddress provider, final Arena arena) {
		final GlFunctions gl = new GlFunctions(provider, true);
		GlBindingsRun.check("every function up to OpenGL 4.5 is known by the loader (missing: " + gl.missing() + ")", gl.missing().isEmpty());
		final String renderer = GlBindingsRun.string(gl.glGetString(Gl.GL_RENDERER));
		final String versionText = GlBindingsRun.string(gl.glGetString(Gl.GL_VERSION));
		System.out.println("renderer: " + renderer + ", version: " + versionText);
		if (!renderer.toLowerCase().startsWith("llvmpipe")) {
			System.err.println("GlBindingsRun: the renderer is '" + renderer + "', not llvmpipe: nothing was drawn, refusing to go on");
			return 2;
		}
		final MemorySegment value = arena.allocate(8);
		gl.glGetIntegerv(Gl.GL_MAJOR_VERSION, value);
		final int major = value.get(ValueLayout.JAVA_INT, 0);
		gl.glGetIntegerv(Gl.GL_MINOR_VERSION, value);
		final int minor = value.get(ValueLayout.JAVA_INT, 0);
		GlBindingsRun.check("version " + major + "." + minor + " is at least 4.5", major * 10 + minor >= 45);
		gl.glGetIntegerv(Gl.GL_NUM_EXTENSIONS, value);
		final int count = value.get(ValueLayout.JAVA_INT, 0);
		final Set<String> extensions = new HashSet<>();
		for (int i = 0; i < count; i++) {
			extensions.add(GlBindingsRun.string(gl.glGetStringi(Gl.GL_EXTENSIONS, i)));
		}
		GlBindingsRun.check(count + " extensions, glGetStringi names them (GL_KHR_debug: " + extensions.contains(Gl.GL_KHR_DEBUG_EXTENSION_NAME) + ")", count > 10);
		final List<String> absent = gl.linkOptional(major * 10 + minor, extensions);
		GlBindingsRun.check("the optional functions of the context are known by the loader (absent: " + absent + ")", absent.isEmpty() || major * 10 + minor < 46);
		GlBindingsRun.check("no error before the first call", gl.glGetError() == Gl.GL_NO_ERROR);

		// A program of two shaders, with a uniform: compiled, linked, labelled.
		final int vertex = GlBindingsRun.shader(gl, arena, Gl.GL_VERTEX_SHADER, GlBindingsRun.VERTEX);
		final int fragment = GlBindingsRun.shader(gl, arena, Gl.GL_FRAGMENT_SHADER, GlBindingsRun.FRAGMENT);
		final int program = gl.glCreateProgram();
		gl.glAttachShader(program, vertex);
		gl.glAttachShader(program, fragment);
		gl.glLinkProgram(program);
		gl.glGetProgramiv(program, Gl.GL_LINK_STATUS, value);
		GlBindingsRun.check("the program links", value.get(ValueLayout.JAVA_INT, 0) == Gl.GL_TRUE);
		final MemorySegment log = arena.allocate(512);
		gl.glGetProgramInfoLog(program, 512, value, log);
		System.out.println("program log: '" + log.getString(0).strip() + "'");
		gl.glObjectLabel(Gl.GL_PROGRAM, program, -1, arena.allocateFrom("bindings-check"));
		gl.glPushDebugGroup(Gl.GL_DEBUG_SOURCE_APPLICATION, 1, -1, arena.allocateFrom("group"));
		gl.glPopDebugGroup();
		gl.glGetProgramiv(program, Gl.GL_ACTIVE_UNIFORMS, value);
		GlBindingsRun.check("the program has one active uniform", value.get(ValueLayout.JAVA_INT, 0) == 1);
		GlBindingsRun.check("its location is found by name", gl.glGetUniformLocation(program, arena.allocateFrom("tint")) == 0);

		// A buffer written and read back.
		final MemorySegment names = arena.allocate(16);
		gl.glCreateBuffers(1, names);
		final int buffer = names.get(ValueLayout.JAVA_INT, 0);
		final MemorySegment data = arena.allocateFrom(ValueLayout.JAVA_FLOAT, 1f, 2f, 3f, 4f);
		gl.glNamedBufferStorage(buffer, 16, data, Gl.GL_DYNAMIC_STORAGE_BIT);
		final MemorySegment back = arena.allocate(16);
		gl.glGetNamedBufferSubData(buffer, 0, 16, back);
		GlBindingsRun.check("a buffer reads back what it was given", back.get(ValueLayout.JAVA_FLOAT, 8) == 3f && back.get(ValueLayout.JAVA_FLOAT, 12) == 4f);

		// A render target, cleared and read back, then drawn on: once with the critical calls, once without.
		gl.glCreateTextures(Gl.GL_TEXTURE_2D, 1, names);
		final int texture = names.get(ValueLayout.JAVA_INT, 0);
		gl.glTextureStorage2D(texture, 1, Gl.GL_RGBA8, GlBindingsRun.SIZE, GlBindingsRun.SIZE);
		gl.glCreateFramebuffers(1, names);
		final int framebuffer = names.get(ValueLayout.JAVA_INT, 0);
		gl.glNamedFramebufferTexture(framebuffer, Gl.GL_COLOR_ATTACHMENT0, texture, 0);
		GlBindingsRun.check("the framebuffer is complete", gl.glCheckNamedFramebufferStatus(framebuffer, Gl.GL_FRAMEBUFFER) == Gl.GL_FRAMEBUFFER_COMPLETE);
		gl.glCreateVertexArrays(1, names);
		final int vertexArray = names.get(ValueLayout.JAVA_INT, 0);
		final MemorySegment pixel = arena.allocate(4);
		for (final boolean critical : new boolean[] { true, false }) {
			final GlFunctions variant = new GlFunctions(provider, critical);
			variant.linkOptional(major * 10 + minor, extensions);
			variant.glBindFramebuffer(Gl.GL_FRAMEBUFFER, framebuffer);
			variant.glViewport(0, 0, GlBindingsRun.SIZE, GlBindingsRun.SIZE);
			variant.glClearColor(1f, 0f, 0f, 1f);
			variant.glClear(Gl.GL_COLOR_BUFFER_BIT);
			variant.glReadPixels(GlBindingsRun.SIZE / 2, GlBindingsRun.SIZE / 2, 1, 1, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE, pixel);
			GlBindingsRun.check("critical=" + critical + ": a clear and a read back give red (" + GlBindingsRun.hex(pixel) + ")", GlBindingsRun.hex(pixel).equals("ff0000ff"));
			variant.glDisable(Gl.GL_DEPTH_TEST);
			variant.glDisable(Gl.GL_CULL_FACE);
			variant.glDisable(Gl.GL_BLEND);
			variant.glUseProgram(program);
			variant.glBindVertexArray(vertexArray);
			final MemorySegment tint = arena.allocateFrom(ValueLayout.JAVA_FLOAT, 0f, critical ? 1f : 0.5f, 0f, 1f);
			variant.glProgramUniform4fv(program, 0, 1, tint);
			variant.glDrawArrays(Gl.GL_TRIANGLES, 0, 3);
			variant.glReadPixels(GlBindingsRun.SIZE / 2, GlBindingsRun.SIZE / 2, 1, 1, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE, pixel);
			final String wanted = critical ? "00ff00ff" : "008000ff";
			GlBindingsRun.check("critical=" + critical + ": a draw gives its uniform (" + GlBindingsRun.hex(pixel) + ")", GlBindingsRun.hex(pixel).equals(wanted));
		}

		// A fence.
		final MemorySegment sync = gl.glFenceSync(Gl.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
		final int wait = gl.glClientWaitSync(sync, Gl.GL_SYNC_FLUSH_COMMANDS_BIT, 1_000_000_000L);
		GlBindingsRun.check("a fence is signalled", wait == Gl.GL_ALREADY_SIGNALED || wait == Gl.GL_CONDITION_SATISFIED);
		gl.glDeleteSync(sync);
		names.set(ValueLayout.JAVA_INT, 0, framebuffer);
		gl.glDeleteFramebuffers(1, names);
		GlBindingsRun.check("no error at the end", gl.glGetError() == Gl.GL_NO_ERROR);
		return 0;
	}

	private static String hex(final MemorySegment pixel) {
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < 4; i++) {
			out.append(String.format("%02x", pixel.get(ValueLayout.JAVA_BYTE, i) & 0xFF));
		}
		return out.toString();
	}

	private static int shader(final GlFunctions gl, final Arena arena, final int type, final String source) {
		final int shader = gl.glCreateShader(type);
		final MemorySegment strings = arena.allocate(8);
		strings.set(ValueLayout.ADDRESS, 0, arena.allocateFrom(source));
		gl.glShaderSource(shader, 1, strings, MemorySegment.NULL);
		gl.glCompileShader(shader);
		final MemorySegment status = arena.allocate(4);
		gl.glGetShaderiv(shader, Gl.GL_COMPILE_STATUS, status);
		GlBindingsRun.check("a shader of type 0x" + Integer.toHexString(type) + " compiles", status.get(ValueLayout.JAVA_INT, 0) == Gl.GL_TRUE);
		return shader;
	}
}
