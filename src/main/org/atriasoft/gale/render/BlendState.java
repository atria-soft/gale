package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * One attachment's blend; the constant colour is dynamic (setBlendConstant).
 * @param enabled false = the source replaces the destination
 * @param srcColor colour source factor
 * @param dstColor colour destination factor
 * @param colorOp colour operation
 * @param srcAlpha alpha source factor
 * @param dstAlpha alpha destination factor
 * @param alphaOp alpha operation
 * @param writeMask channels written
 */
public record BlendState(boolean enabled, BlendFactor srcColor, BlendFactor dstColor, BlendOp colorOp,
		BlendFactor srcAlpha, BlendFactor dstAlpha, BlendOp alphaOp, ColorMask writeMask) {
	/** No blending. */
	public static final BlendState OPAQUE = new BlendState(false, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD,
			BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, ColorMask.ALL);
	/** blendFuncAuto: SRC_ALPHA, ONE_MINUS_SRC_ALPHA on the colour and on the alpha channel. */
	public static final BlendState ALPHA = new BlendState(true, BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA,
			BlendOp.ADD, BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD, ColorMask.ALL);
	/** SRC_ALPHA, ONE (lights, particles). */
	public static final BlendState ADDITIVE = new BlendState(true, BlendFactor.SRC_ALPHA, BlendFactor.ONE, BlendOp.ADD,
			BlendFactor.SRC_ALPHA, BlendFactor.ONE, BlendOp.ADD, ColorMask.ALL);
	/** CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA (CombatRenderer fades). */
	public static final BlendState CONSTANT_ALPHA = new BlendState(true, BlendFactor.CONSTANT_ALPHA,
			BlendFactor.ONE_MINUS_CONSTANT_ALPHA, BlendOp.ADD, BlendFactor.CONSTANT_ALPHA,
			BlendFactor.ONE_MINUS_CONSTANT_ALPHA, BlendOp.ADD, ColorMask.ALL);

	public BlendState {
		Objects.requireNonNull(srcColor, "srcColor");
		Objects.requireNonNull(dstColor, "dstColor");
		Objects.requireNonNull(colorOp, "colorOp");
		Objects.requireNonNull(srcAlpha, "srcAlpha");
		Objects.requireNonNull(dstAlpha, "dstAlpha");
		Objects.requireNonNull(alphaOp, "alphaOp");
		Objects.requireNonNull(writeMask, "writeMask");
	}
}
