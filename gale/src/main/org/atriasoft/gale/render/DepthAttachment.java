package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * The depth attachment of a pass.
 * @param view where to draw
 * @param load what to do at the start
 * @param store what to do at the end
 * @param clearDepth value for LoadOp.CLEAR, in [0, 1]
 * @param resolveTo single-sample view that receives the resolved depth, null when none
 * @param resolveMode how the samples are merged, required when resolveTo is set
 */
public record DepthAttachment(TextureView view, LoadOp load, StoreOp store, float clearDepth, TextureView resolveTo,
		DepthResolve resolveMode) {
	public DepthAttachment {
		Objects.requireNonNull(view, "view");
		Objects.requireNonNull(load, "load");
		Objects.requireNonNull(store, "store");
	}
}
