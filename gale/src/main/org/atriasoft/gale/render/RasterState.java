package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * Rasterisation state.
 * @param cull culled faces
 * @param frontFace winding of a front face
 * @param polygonMode fill, line or point
 * @param depthBias polygon offset
 * @param lineWidth width of lines, 1 unless the wideLines capability is there
 */
public record RasterState(CullMode cull, FrontFace frontFace, PolygonMode polygonMode, DepthBias depthBias,
		float lineWidth) {
	/** No culling, counter clockwise front faces, filled, no bias, thin lines. */
	public static final RasterState DEFAULT = new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL,
			DepthBias.NONE, 1f);

	public RasterState {
		Objects.requireNonNull(cull, "cull");
		Objects.requireNonNull(frontFace, "frontFace");
		Objects.requireNonNull(polygonMode, "polygonMode");
		Objects.requireNonNull(depthBias, "depthBias");
	}
}
