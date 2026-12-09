package org.atriasoft.gale.render;

import java.util.List;
import java.util.Objects;

/**
 * Description of a render target: colour textures and an optional depth texture of one size.
 * @param label name shown by the debug tools (suffixed per texture)
 * @param width width in pixels
 * @param height height in pixels
 * @param colorFormats formats of the colour textures, may be empty for a depth-only target
 * @param depthFormat format of the depth texture, null for none
 * @param samples 1, or more for a multisample target (then not sampled, a pass resolves it)
 */
public record RenderTargetDesc(String label, int width, int height, List<TextureFormat> colorFormats,
		TextureFormat depthFormat, int samples) {
	public RenderTargetDesc {
		Objects.requireNonNull(label, "label");
		colorFormats = List.copyOf(colorFormats);
		if (colorFormats.isEmpty() && depthFormat == null) {
			throw new IllegalArgumentException("render target " + label + ": no colour and no depth");
		}
	}
}
