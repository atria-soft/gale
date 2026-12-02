package org.atriasoft.gale.render;

import java.util.List;
import java.util.Objects;

/**
 * One pass: what is drawn into, how it starts and ends. No nesting, no copy inside.
 * @param label name shown by the debug tools
 * @param colors the colour attachments (up to 8, may be empty for a depth-only pass)
 * @param depth the depth attachment, null when none
 * @param area the part of the attachments the pass works on, null for all of it
 */
public record RenderPassDesc(String label, List<ColorAttachment> colors, DepthAttachment depth, PixelRect area) {
	public RenderPassDesc {
		Objects.requireNonNull(label, "label");
		colors = List.copyOf(colors);
	}
}
