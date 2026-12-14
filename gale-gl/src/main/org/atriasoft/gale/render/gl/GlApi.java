package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.gl.ffi.GlFunctions;
import org.atriasoft.gale.render.gl.ffi.GlProcAddress;

/**
 * The OpenGL functions of one device and the small helpers written by hand on top of them (doc/SDL_S5.md section 3.4): the generated
 * {@link GlFunctions} take C types (a pointer is a native segment), the helpers give the calls of the device their Java shape (an
 * integer in and out, a string, an array) with the memory of a {@link GlScratch}. A table is valid only for the context it was loaded
 * on, which is current on the thread that made it: the render thread. Never shared with another device.
 */
final class GlApi {
	/** The functions, to call directly where no helper is needed. */
	final GlFunctions gl;
	/** The temporary memory of the calls, render thread only. */
	final GlScratch scratch;
	/** What the context is: version, profile, extensions. */
	final GlCaps caps;

	private GlApi(final GlFunctions gl, final GlScratch scratch, final GlCaps caps) {
		this.gl = gl;
		this.scratch = scratch;
		this.caps = caps;
	}

	/**
	 * Load the functions of the context current on this thread: the base functions, then the capabilities read with them, then the
	 * functions of a later version or an extension that the context says it has (doc/SDL_S5.md section 3.3: the loader of GLX answers an
	 * address for any name, so the version and the extensions decide, not the address).
	 * @param provider where the addresses come from, asked with the context current
	 * @param criticalCalls whether the functions marked critical are linked as critical (never with a debug callback)
	 * @return the table of the device
	 * @throws RenderException when the context is older than OpenGL 4.5, or does not know a function of it
	 */
	static GlApi load(final GlProcAddress provider, final boolean criticalCalls) {
		final GlFunctions gl = new GlFunctions(provider, criticalCalls);
		final List<String> missing = gl.missing();
		if (missing.contains("glGetString") || missing.contains("glGetIntegerv")) {
			throw new RenderException("device", "the loader of the window does not know glGetString or glGetIntegerv: it gives no OpenGL context", "");
		}
		final GlScratch scratch = new GlScratch(GlScratch.DEFAULT_BYTES);
		final GlApi reader = new GlApi(gl, scratch, null);
		final GlCaps caps = GlCaps.read(new GlCaps.Source() {
			@Override
			public int integer(final int pname) {
				return reader.integer(pname);
			}

			@Override
			public String string(final int name) {
				return reader.string(name);
			}

			@Override
			public String string(final int name, final int index) {
				// glGetStringi is a function of OpenGL 3.0: a context without it has no extension list of this kind
				return missing.contains("glGetStringi") ? null : reader.string(name, index);
			}
		});
		if (!caps.atLeast(Gl.REQUIRED_VERSION)) {
			throw new RenderException("device", "OpenGL 4.5 is needed (direct state access), the context is " + caps.describe(), "");
		}
		if (!missing.isEmpty()) {
			throw new RenderException("device", "OpenGL 4.5 is needed (direct state access), the context is " + caps.describe()
					+ " but the loader of the window does not know " + missing, "");
		}
		final List<String> absent = gl.linkOptional(caps.versionNumber(), caps.extensions());
		if (!absent.isEmpty()) {
			throw new RenderException("device", "the context says it has " + absent + " but the loader of the window does not know them", "");
		}
		return new GlApi(gl, scratch, caps);
	}

	// ---- queries ----

	/**
	 * glGetIntegerv of one value.
	 * @param pname the parameter
	 * @return its value
	 */
	int integer(final int pname) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			out.set(ValueLayout.JAVA_INT, 0L, 0);
			this.gl.glGetIntegerv(pname, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	/**
	 * glGetIntegerv of several values.
	 * @param pname the parameter
	 * @param values receives them, as many as the parameter has
	 */
	void integers(final int pname, final int[] values) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L * values.length, 4L);
			this.gl.glGetIntegerv(pname, out);
			MemorySegment.copy(out, ValueLayout.JAVA_INT, 0L, values, 0, values.length);
		}
	}

	/**
	 * glGetFloatv of one value.
	 * @param pname the parameter
	 * @return its value
	 */
	float floating(final int pname) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			out.set(ValueLayout.JAVA_FLOAT, 0L, 0f);
			this.gl.glGetFloatv(pname, out);
			return out.get(ValueLayout.JAVA_FLOAT, 0L);
		}
	}

	/**
	 * glGetFloatv of several values.
	 * @param pname the parameter
	 * @param values receives them, as many as the parameter has
	 */
	void floats(final int pname, final float[] values) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L * values.length, 4L);
			this.gl.glGetFloatv(pname, out);
			MemorySegment.copy(out, ValueLayout.JAVA_FLOAT, 0L, values, 0, values.length);
		}
	}

	/**
	 * glGetString: the call returns a segment of size 0, read as a C string.
	 * @param name the string
	 * @return its text, null when the context has none
	 */
	String string(final int name) {
		return cString(this.gl.glGetString(name));
	}

	/**
	 * glGetStringi.
	 * @param name the string
	 * @param index the index
	 * @return its text, null when the context has none
	 */
	String string(final int name, final int index) {
		return cString(this.gl.glGetStringi(name, index));
	}

	/**
	 * A C string the driver returned, as a Java string.
	 * @param text the segment (size 0), may be NULL
	 * @return the text, null for the NULL address
	 */
	static String cString(final MemorySegment text) {
		if (text == null || text.address() == 0L) {
			return null;
		}
		return text.reinterpret(Integer.MAX_VALUE).getString(0L, StandardCharsets.UTF_8);
	}

	// ---- names ----

	/**
	 * @return a new buffer object (glCreateBuffers)
	 */
	int createBuffer() {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			this.gl.glCreateBuffers(1, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	/**
	 * @param target the texture target
	 * @return a new texture object (glCreateTextures)
	 */
	int createTexture(final int target) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			this.gl.glCreateTextures(target, 1, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	/**
	 * @return a new renderbuffer (glCreateRenderbuffers)
	 */
	int createRenderbuffer() {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			this.gl.glCreateRenderbuffers(1, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	/**
	 * @return a new sampler (glCreateSamplers)
	 */
	int createSampler() {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			this.gl.glCreateSamplers(1, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	/**
	 * @return a new framebuffer (glCreateFramebuffers)
	 */
	int createFramebuffer() {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			this.gl.glCreateFramebuffers(1, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	/**
	 * @return a new vertex array (glCreateVertexArrays)
	 */
	int createVertexArray() {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(4L, 4L);
			this.gl.glCreateVertexArrays(1, out);
			return out.get(ValueLayout.JAVA_INT, 0L);
		}
	}

	private MemorySegment one(final int name) {
		final MemorySegment in = this.scratch.allocate(4L, 4L);
		in.set(ValueLayout.JAVA_INT, 0L, name);
		return in;
	}

	/**
	 * @param name a buffer to delete
	 */
	void deleteBuffer(final int name) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glDeleteBuffers(1, one(name));
		}
	}

	/**
	 * @param name a texture to delete
	 */
	void deleteTexture(final int name) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glDeleteTextures(1, one(name));
		}
	}

	/**
	 * @param name a renderbuffer to delete
	 */
	void deleteRenderbuffer(final int name) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glDeleteRenderbuffers(1, one(name));
		}
	}

	/**
	 * @param name a sampler to delete
	 */
	void deleteSampler(final int name) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glDeleteSamplers(1, one(name));
		}
	}

	/**
	 * @param name a framebuffer to delete
	 */
	void deleteFramebuffer(final int name) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glDeleteFramebuffers(1, one(name));
		}
	}

	/**
	 * @param name a vertex array to delete
	 */
	void deleteVertexArray(final int name) {
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glDeleteVertexArrays(1, one(name));
		}
	}

	// ---- debug names ----

	/** Longest label or group name written through the scratch memory, in bytes (the drivers take far fewer: GL_MAX_LABEL_LENGTH is 256 or 1024). */
	private static final int MAX_TEXT_BYTES = 8192;

	/**
	 * glObjectLabel.
	 * @param identifier the kind of object ({@code GL_BUFFER}...)
	 * @param name the object
	 * @param label the label, already cut to what the driver takes
	 */
	void objectLabel(final int identifier, final int name, final String label) {
		final String text = GlDevice.fitLabel(label, GlApi.MAX_TEXT_BYTES);
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glObjectLabel(identifier, name, text.getBytes(StandardCharsets.UTF_8).length, this.scratch.allocateFrom(text));
		}
	}

	/**
	 * glPushDebugGroup.
	 * @param label the name of the group
	 */
	void pushDebugGroup(final String label) {
		final String text = GlDevice.fitLabel(label, GlApi.MAX_TEXT_BYTES);
		try (GlScratch.Mark mark = this.scratch.mark()) {
			this.gl.glPushDebugGroup(Gl.GL_DEBUG_SOURCE_APPLICATION, 0, text.getBytes(StandardCharsets.UTF_8).length, this.scratch.allocateFrom(text));
		}
	}
}
