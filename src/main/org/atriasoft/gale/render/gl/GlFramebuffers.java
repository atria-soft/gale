package org.atriasoft.gale.render.gl;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.RenderException;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL45C;

/**
 * The framebuffer objects of a device, one per {@link FramebufferKey}, made on first use with direct state access (no
 * bind) and kept until one of their attachments is deleted. Render thread only.
 */
final class GlFramebuffers {
	private final GlStateCache cache;
	private final Map<FramebufferKey, Integer> framebuffers = new HashMap<>();

	GlFramebuffers(final GlStateCache cache) {
		this.cache = cache;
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
		final int name = GL45C.glCreateFramebuffers();
		this.cache.tracker().framebufferGenerated(name);
		final List<FramebufferKey.Attachment> colors = key.colors();
		final int[] drawBuffers = new int[colors.size()];
		for (int i = 0; i < colors.size(); i++) {
			attach(name, GL30C.GL_COLOR_ATTACHMENT0 + i, colors.get(i));
			drawBuffers[i] = GL30C.GL_COLOR_ATTACHMENT0 + i;
		}
		if (key.depth() != null) {
			attach(name, key.depth().stencil() ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT, key.depth());
		}
		if (drawBuffers.length == 0) {
			GL45C.glNamedFramebufferDrawBuffer(name, GL11C.GL_NONE);
			GL45C.glNamedFramebufferReadBuffer(name, GL11C.GL_NONE);
		} else {
			GL45C.glNamedFramebufferDrawBuffers(name, drawBuffers);
			GL45C.glNamedFramebufferReadBuffer(name, GL30C.GL_COLOR_ATTACHMENT0);
		}
		final int status = GL45C.glCheckNamedFramebufferStatus(name, GL30C.GL_FRAMEBUFFER);
		if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
			delete(name);
			throw new RenderException(label, "the framebuffer of " + key + " is not complete: status 0x" + Integer.toHexString(status), "");
		}
		return name;
	}

	private static void attach(final int framebuffer, final int point, final FramebufferKey.Attachment attachment) {
		if (attachment.renderbuffer()) {
			GL45C.glNamedFramebufferRenderbuffer(framebuffer, point, GL30C.GL_RENDERBUFFER, attachment.name());
		} else if (attachment.layered()) {
			GL45C.glNamedFramebufferTextureLayer(framebuffer, point, attachment.name(), attachment.level(), attachment.layer());
		} else {
			GL45C.glNamedFramebufferTexture(framebuffer, point, attachment.name(), attachment.level());
		}
	}

	private void delete(final int name) {
		this.cache.tracker().framebufferDeleted(name);
		GL30C.glDeleteFramebuffers(name);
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
