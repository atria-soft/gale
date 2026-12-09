package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * Description of a sampler. compare null = plain sampling; set = hardware comparison (sampler2DShadow).
 * @param minFilter minification filter
 * @param magFilter magnification filter
 * @param mipFilter mip level selection
 * @param wrapU wrap along U
 * @param wrapV wrap along V
 * @param wrapW wrap along W (cube maps and 3D)
 * @param border colour for CLAMP_TO_BORDER
 * @param compare comparison function, null for plain sampling
 * @param maxAnisotropy 1 (off) to 16
 */
public record SamplerDesc(Filter minFilter, Filter magFilter, MipFilter mipFilter, Wrap wrapU, Wrap wrapV, Wrap wrapW,
		BorderColor border, CompareFunc compare, float maxAnisotropy) {
	/** Linear, no mips, clamped to the edge. */
	public static final SamplerDesc LINEAR_CLAMP = new SamplerDesc(Filter.LINEAR, Filter.LINEAR, MipFilter.NONE,
			Wrap.CLAMP_TO_EDGE, Wrap.CLAMP_TO_EDGE, Wrap.CLAMP_TO_EDGE, BorderColor.TRANSPARENT_BLACK, null, 1f);
	/** Nearest, no mips, clamped to the edge. */
	public static final SamplerDesc NEAREST_CLAMP = new SamplerDesc(Filter.NEAREST, Filter.NEAREST, MipFilter.NONE,
			Wrap.CLAMP_TO_EDGE, Wrap.CLAMP_TO_EDGE, Wrap.CLAMP_TO_EDGE, BorderColor.TRANSPARENT_BLACK, null, 1f);
	/** Linear, no mips, repeated. */
	public static final SamplerDesc LINEAR_REPEAT = new SamplerDesc(Filter.LINEAR, Filter.LINEAR, MipFilter.NONE,
			Wrap.REPEAT, Wrap.REPEAT, Wrap.REPEAT, BorderColor.TRANSPARENT_BLACK, null, 1f);
	/** Trilinear, repeated. */
	public static final SamplerDesc LINEAR_MIPMAP_REPEAT = new SamplerDesc(Filter.LINEAR, Filter.LINEAR,
			MipFilter.LINEAR, Wrap.REPEAT, Wrap.REPEAT, Wrap.REPEAT, BorderColor.TRANSPARENT_BLACK, null, 1f);
	/** Shadow map sampling (ShadowMapResources): linear, white border, hardware comparison LEQUAL. */
	public static final SamplerDesc SHADOW = new SamplerDesc(Filter.LINEAR, Filter.LINEAR, MipFilter.NONE,
			Wrap.CLAMP_TO_BORDER, Wrap.CLAMP_TO_BORDER, Wrap.CLAMP_TO_BORDER, BorderColor.OPAQUE_WHITE,
			CompareFunc.LEQUAL, 1f);

	public SamplerDesc {
		Objects.requireNonNull(minFilter, "minFilter");
		Objects.requireNonNull(magFilter, "magFilter");
		Objects.requireNonNull(mipFilter, "mipFilter");
		Objects.requireNonNull(wrapU, "wrapU");
		Objects.requireNonNull(wrapV, "wrapV");
		Objects.requireNonNull(wrapW, "wrapW");
		Objects.requireNonNull(border, "border");
		if (!(maxAnisotropy >= 1f && maxAnisotropy <= 16f)) {
			throw new IllegalArgumentException("maxAnisotropy must be in [1, 16], got " + maxAnisotropy);
		}
	}
}
