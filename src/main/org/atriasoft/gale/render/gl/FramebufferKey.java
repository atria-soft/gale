package org.atriasoft.gale.render.gl;

import java.util.List;
import java.util.Objects;

/**
 * What a framebuffer object of the OpenGL device is made of (RENDER_API.md section 3): the colour attachments of a pass
 * in order and its depth, each a level and a layer of a texture or a renderbuffer. Two passes on the same attachments
 * share one framebuffer, whatever their load and store operations. Pure: names only, no OpenGL call.
 * @param colors the colour attachments, GL_COLOR_ATTACHMENT0 first
 * @param depth the depth attachment, null when none
 */
record FramebufferKey(List<Attachment> colors, Attachment depth) {
	/**
	 * One attachment.
	 * @param name the texture or renderbuffer name
	 * @param renderbuffer true for a renderbuffer
	 * @param layered true for a texture with layers (array, cube): attached one layer at a time
	 * @param level the mip level
	 * @param layer the layer (array slice, cube face), 0 otherwise
	 * @param stencil true for a depth attachment that has stencil too (GL_DEPTH_STENCIL_ATTACHMENT)
	 */
	record Attachment(int name, boolean renderbuffer, boolean layered, int level, int layer, boolean stencil) {
		Attachment {
			if (name <= 0 || level < 0 || layer < 0) {
				throw new IllegalArgumentException("attachment " + name + " level " + level + " layer " + layer);
			}
		}
	}

	FramebufferKey {
		colors = List.copyOf(colors);
		if (colors.isEmpty() && depth == null) {
			throw new IllegalArgumentException("a framebuffer needs an attachment");
		}
	}

	/**
	 * Tell if the framebuffer uses a texture or a renderbuffer (that is being deleted).
	 * @param name the name
	 * @param renderbuffer true for a renderbuffer name, false for a texture name
	 * @return true when one of its attachments is that object
	 */
	boolean uses(final int name, final boolean renderbuffer) {
		for (final Attachment color : this.colors) {
			if (color.name() == name && color.renderbuffer() == renderbuffer) {
				return true;
			}
		}
		return this.depth != null && this.depth.name() == name && this.depth.renderbuffer() == renderbuffer;
	}

	@Override
	public boolean equals(final Object other) {
		return other instanceof final FramebufferKey key && this.colors.equals(key.colors) && Objects.equals(this.depth, key.depth);
	}

	@Override
	public int hashCode() {
		return 31 * this.colors.hashCode() + Objects.hashCode(this.depth);
	}
}
