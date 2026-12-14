package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.gl.ffi.Gl;

/**
 * The framebuffer objects of a device, one per {@link FramebufferKey}, made on first use with direct state access (no
 * bind) and kept until one of their attachments is deleted. Render thread only.
 */
final class GlFramebuffers {
	private final GlStateCache cache;
	private final GlApi api;
	private final Map<FramebufferKey, Integer> framebuffers = new HashMap<>();

	GlFramebuffers(final GlStateCache cache, final GlApi api) {
		this.cache = cache;
		this.api = api;
	}

	/**
	 * The framebuffer of some attachments.
	 * @param key the attachments
	 * @param label what it is for (the label of the pass), for the error of an incomplete framebuffer
	 * @return the OpenGL framebuffer name
	 * @throws RenderException when OpenGL says the framebuffer is not complete
	 */
	int get(final FramebufferKey key, final String label) {
		final Integer known = this.framebuffers.get(key);
		if (known != null) {
			return known;
		}
		final int name = create(key, label);
		this.framebuffers.put(key, name);
		return name;
	}

	private int create(final FramebufferKey key, final String label) {
		final int name = this.api.createFramebuffer();
		final List<FramebufferKey.Attachment> colors = key.colors();
		final int[] drawBuffers = new int[colors.size()];
		for (int i = 0; i < colors.size(); i++) {
			attach(name, Gl.GL_COLOR_ATTACHMENT0 + i, colors.get(i));
			drawBuffers[i] = Gl.GL_COLOR_ATTACHMENT0 + i;
		}
		if (key.depth() != null) {
			attach(name, key.depth().stencil() ? Gl.GL_DEPTH_STENCIL_ATTACHMENT : Gl.GL_DEPTH_ATTACHMENT, key.depth());
		}
		if (drawBuffers.length == 0) {
			this.api.gl.glNamedFramebufferDrawBuffer(name, Gl.GL_NONE);
			this.api.gl.glNamedFramebufferReadBuffer(name, Gl.GL_NONE);
		} else {
			try (GlScratch.Mark mark = this.api.scratch.mark()) {
				final MemorySegment buffers = this.api.scratch.allocate(4L * drawBuffers.length, 4L);
				MemorySegment.copy(drawBuffers, 0, buffers, ValueLayout.JAVA_INT, 0L, drawBuffers.length);
				this.api.gl.glNamedFramebufferDrawBuffers(name, drawBuffers.length, buffers);
			}
			this.api.gl.glNamedFramebufferReadBuffer(name, Gl.GL_COLOR_ATTACHMENT0);
		}
		final int status = this.api.gl.glCheckNamedFramebufferStatus(name, Gl.GL_FRAMEBUFFER);
		if (status != Gl.GL_FRAMEBUFFER_COMPLETE) {
			delete(name);
			throw new RenderException(label, "the framebuffer of " + key + " is not complete: status 0x" + Integer.toHexString(status), "");
		}
		return name;
	}

	private void attach(final int framebuffer, final int point, final FramebufferKey.Attachment attachment) {
		if (attachment.renderbuffer()) {
			this.api.gl.glNamedFramebufferRenderbuffer(framebuffer, point, Gl.GL_RENDERBUFFER, attachment.name());
		} else if (attachment.layered()) {
			this.api.gl.glNamedFramebufferTextureLayer(framebuffer, point, attachment.name(), attachment.level(), attachment.layer());
		} else {
			this.api.gl.glNamedFramebufferTexture(framebuffer, point, attachment.name(), attachment.level());
		}
	}

	private void delete(final int name) {
		this.cache.framebufferDeleted(name);
		this.api.deleteFramebuffer(name);
	}

	/**
	 * Delete the framebuffers that use a texture or a renderbuffer being deleted.
	 * @param name its name
	 * @param renderbuffer true for a renderbuffer
	 */
	void attachmentDeleted(final int name, final boolean renderbuffer) {
		final Iterator<Map.Entry<FramebufferKey, Integer>> iterator = this.framebuffers.entrySet().iterator();
		while (iterator.hasNext()) {
			final Map.Entry<FramebufferKey, Integer> entry = iterator.next();
			if (entry.getKey().uses(name, renderbuffer)) {
				iterator.remove();
				delete(entry.getValue());
			}
		}
	}

	/**
	 * Number of framebuffers made.
	 * @return the count
	 */
	int size() {
		return this.framebuffers.size();
	}

	/** Delete every framebuffer (the device closes). */
	void clear() {
		for (final int name : this.framebuffers.values()) {
			delete(name);
		}
		this.framebuffers.clear();
	}
}
