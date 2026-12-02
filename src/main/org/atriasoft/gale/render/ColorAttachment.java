package org.atriasoft.gale.render;

import java.util.Objects;

import org.atriasoft.etk.Color;

/**
 * A colour attachment of a pass.
 * @param view where to draw
 * @param load what to do at the start
 * @param store what to do at the end
 * @param clearColor colour for LoadOp.CLEAR, ignored otherwise
 * @param resolveTo single-sample view that receives the resolved image, null when none
 */
public record ColorAttachment(TextureView view, LoadOp load, StoreOp store, Color clearColor, TextureView resolveTo) {
	public ColorAttachment {
		Objects.requireNonNull(view, "view");
		Objects.requireNonNull(load, "load");
		Objects.requireNonNull(store, "store");
	}
}
