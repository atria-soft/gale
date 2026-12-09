package org.atriasoft.gale.render;

/**
 * A write that the rules of a frame refuse: a buffer that is written again, or drawn, in the frame that already wrote or drew
 * it, a texture written after a draw sampled it, or two writes of the same texels. The write is valid in the next frame: the
 * caller that expects it (a vertex buffer that follows its widget) catches this type and sends its data later. Any other
 * wrong use of the encoder stays a plain {@link IllegalStateException}.
 */
public class FrameRuleException extends IllegalStateException {
	private static final long serialVersionUID = 1L;

	/**
	 * Build an error.
	 * @param message what the frame refused
	 */
	public FrameRuleException(final String message) {
		super(message);
	}
}
