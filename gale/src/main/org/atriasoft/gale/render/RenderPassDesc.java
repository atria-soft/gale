package org.atriasoft.gale.render;

import java.util.List;
import java.util.Objects;

/**
 * One pass: what is drawn into, how it starts and ends. No nesting, no copy inside, unless the pass is interruptible: its owner
 * gives an interrupt callback, and a pass, a copy, a blit or a readback asked while it is open ends it first and calls the callback.
 * The owner reopens the work later with a new pass that loads what the first one stored.
 * @param label name shown by the debug tools
 * @param colors the colour attachments (up to 8, may be empty for a depth-only pass)
 * @param depth the depth attachment, null when none
 * @param area the part of the attachments the pass works on, null for all of it
 * @param onInterrupt null for an ordinary pass; for an interruptible one, called on the render thread once the pass is ended by an
 *        interruption (the owner notes that it is suspended; the encoder it holds is closed). It may not use the frame.
 */
public record RenderPassDesc(String label, List<ColorAttachment> colors, DepthAttachment depth, PixelRect area, Runnable onInterrupt) {
	public RenderPassDesc {
		Objects.requireNonNull(label, "label");
		colors = List.copyOf(colors);
	}

	/**
	 * An ordinary pass: no interruption.
	 * @param label name shown by the debug tools
	 * @param colors the colour attachments
	 * @param depth the depth attachment, null when none
	 * @param area the part of the attachments the pass works on, null for all of it
	 */
	public RenderPassDesc(final String label, final List<ColorAttachment> colors, final DepthAttachment depth, final PixelRect area) {
		this(label, colors, depth, area, null);
	}

	/**
	 * Tell if another pass or a copy ends this one by itself.
	 * @return true when an interrupt callback was given
	 */
	public boolean interruptible() {
		return this.onInterrupt != null;
	}
}
