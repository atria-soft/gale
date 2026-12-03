package org.atriasoft.gale.render.gl;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The views of the framebuffers the facade made, as {@link GlInterop#currentTarget} gives them (RENDER_API.md section
 * 4): read from OpenGL the first time a framebuffer is asked for, then kept, until the facade attaches something else to
 * it, deletes it, or gives a new storage to (or deletes) what it holds ({@link GlStateCache.FramebufferListener}). A
 * framebuffer asked for every view of every frame costs a map lookup instead of a dozen {@code glGet} and two new
 * textures. One per device; render thread only.
 */
final class ForeignTargets implements GlStateCache.FramebufferListener {
	private static final Logger LOGGER = LoggerFactory.getLogger(ForeignTargets.class);

	/**
	 * What a framebuffer holds at its colour 0 and depth points.
	 * @param colorName the texture or renderbuffer attached as colour 0, 0 for none
	 * @param colorRenderbuffer true when it is a renderbuffer
	 * @param color its view, null for none
	 * @param depthName the texture or renderbuffer attached as depth, 0 for none
	 * @param depthRenderbuffer true when it is a renderbuffer
	 * @param depth its view, null for none
	 */
	record Attachments(int colorName, boolean colorRenderbuffer, TextureView color, int depthName, boolean depthRenderbuffer,
			TextureView depth) {
		/**
		 * Tell if a texture or a renderbuffer is attached.
		 * @param name its name
		 * @param renderbuffer true for a renderbuffer
		 * @return true when it is the colour or the depth
		 */
		boolean holds(final int name, final boolean renderbuffer) {
			return this.color != null && this.colorName == name && this.colorRenderbuffer == renderbuffer
					|| this.depth != null && this.depthName == name && this.depthRenderbuffer == renderbuffer;
		}

		/**
		 * Tell if two readings say the same: same names, kinds and descriptions (sizes, formats, samples).
		 * @param other another reading of the same framebuffer
		 * @return true when nothing differs but the view objects
		 */
		boolean sameAs(final Attachments other) {
			return this.colorName == other.colorName && this.colorRenderbuffer == other.colorRenderbuffer && sameView(this.color, other.color)
					&& this.depthName == other.depthName && this.depthRenderbuffer == other.depthRenderbuffer && sameView(this.depth, other.depth);
		}

		/**
		 * What the framebuffer holds, for a log.
		 * @return "colour renderbuffer 5 RGBA8 16x8x4, depth texture 6 DEPTH24 16x8x1"
		 */
		String describe() {
			return "colour " + describe(this.colorName, this.colorRenderbuffer, this.color) + ", depth "
					+ describe(this.depthName, this.depthRenderbuffer, this.depth);
		}

		private static String describe(final int name, final boolean renderbuffer, final TextureView view) {
			if (view == null) {
				return "none";
			}
			final TextureDesc desc = view.texture().desc();
			return (renderbuffer ? "renderbuffer " : "texture ") + name + " " + desc.format() + " " + desc.width() + "x" + desc.height() + "x"
					+ desc.samples();
		}

		private static boolean sameView(final TextureView one, final TextureView other) {
			if (one == null || other == null) {
				return one == other;
			}
			return one.mipLevel() == other.mipLevel() && one.layer() == other.layer() && one.texture().desc().equals(other.texture().desc());
		}
	}

	private final Map<Integer, Attachments> known = new HashMap<>();
	private long reads;

	/**
	 * The views of a framebuffer: kept ones, or read now.
	 * @param framebuffer the framebuffer, not 0
	 * @param read reads them from OpenGL
	 * @param verify true to read them again and compare (debug): a change the facade did not tell is logged and taken
	 * @return the views
	 */
	Attachments get(final int framebuffer, final IntFunction<Attachments> read, final boolean verify) {
		final Attachments kept = this.known.get(framebuffer);
		if (kept != null && !verify) {
			return kept;
		}
		final Attachments fresh = Objects.requireNonNull(read.apply(framebuffer), "read");
		this.reads++;
		if (kept != null) {
			if (kept.sameAs(fresh)) {
				return kept;
			}
			LOGGER.error("Framebuffer {} changed without the facade telling it: {} became {} (a raw OpenGL call outside the facade?)",
					framebuffer, kept.describe(), fresh.describe());
		}
		this.known.put(framebuffer, fresh);
		return fresh;
	}

	@Override
	public void framebufferChanged(final int framebuffer) {
		this.known.remove(framebuffer);
	}

	@Override
	public void attachmentChanged(final int name, final boolean renderbuffer) {
		final Iterator<Attachments> iterator = this.known.values().iterator();
		while (iterator.hasNext()) {
			if (iterator.next().holds(name, renderbuffer)) {
				iterator.remove();
			}
		}
	}

	/**
	 * Number of framebuffers whose views are kept.
	 * @return the count
	 */
	int size() {
		return this.known.size();
	}

	/**
	 * Number of readings from OpenGL so far (a framebuffer asked for the first time, again after a change, or each time
	 * when verified).
	 * @return the count
	 */
	long reads() {
		return this.reads;
	}

	/** Forget every framebuffer (the device closes). */
	void clear() {
		this.known.clear();
	}
}
