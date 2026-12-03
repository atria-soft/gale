package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.backend3d.BlendFactor;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.PolygonMode;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorMask;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.Topology;

/**
 * A {@link PipelineState} translated to what OpenGL needs, once, at pipeline creation: the state {@link GlStateCache}
 * writes at the draws that use the pipeline. Pure data, no OpenGL call. A depth bias clamp other than 0 needs
 * glPolygonOffsetClamp (OpenGL 4.6, the depthBiasClamp capability: a pipeline that asks for it elsewhere is refused).
 * @param program OpenGL program name
 * @param primitive OpenGL primitive mode (GL_TRIANGLES...)
 * @param cullMode faces culled
 * @param frontFace winding of a front face
 * @param polygonMode how the polygons are rasterized
 * @param biasConstant depth bias units (glPolygonOffset units)
 * @param biasSlope depth bias slope factor (glPolygonOffset factor)
 * @param biasClamp largest depth bias, 0 for none (glPolygonOffsetClamp)
 * @param lineWidth line width in pixels
 * @param depthTest true to compare against the depth buffer
 * @param depthWrite true to write the depth
 * @param depthFunc comparison function
 * @param blend true to blend
 * @param blendSource colour source factor
 * @param blendDestination colour destination factor
 * @param blendSourceAlpha alpha source factor
 * @param blendDestinationAlpha alpha destination factor
 * @param blendColorOp colour blend operation
 * @param blendAlphaOp alpha blend operation
 * @param colorMaskBits channels written: bit 0 red, 1 green, 2 blue, 3 alpha
 */
public record GlPipelineState(int program, int primitive, CullMode cullMode, FrontFace frontFace, PolygonMode polygonMode,
		float biasConstant, float biasSlope, float biasClamp, float lineWidth, boolean depthTest, boolean depthWrite, CompareFunc depthFunc,
		boolean blend, BlendFactor blendSource, BlendFactor blendDestination, BlendFactor blendSourceAlpha,
		BlendFactor blendDestinationAlpha, BlendOp blendColorOp, BlendOp blendAlphaOp, int colorMaskBits) {
	/**
	 * Translate a pipeline state.
	 * @param program OpenGL name of the program of the state
	 * @param state the state
	 * @return the OpenGL state
	 */
	public static GlPipelineState of(final int program, final PipelineState state) {
		final RasterState raster = state.raster();
		final DepthBias bias = raster.depthBias();
		final DepthState depth = state.depth();
		final BlendState blend = state.blend();
		return new GlPipelineState(program, GlFormats.primitive(state.topology()), raster.cull(), raster.frontFace(),
				toFacade(raster.polygonMode()), bias.constant(), bias.slope(), bias.clamp(), raster.lineWidth(), depth.test(), depth.write(),
				CompareFunc.valueOf(depth.func().name()), blend.enabled(), BlendFactor.valueOf(blend.srcColor().name()),
				BlendFactor.valueOf(blend.dstColor().name()), BlendFactor.valueOf(blend.srcAlpha().name()),
				BlendFactor.valueOf(blend.dstAlpha().name()), blend.colorOp(), blend.alphaOp(), maskBits(blend.writeMask()));
	}

	private static PolygonMode toFacade(final org.atriasoft.gale.render.PolygonMode mode) {
		return PolygonMode.valueOf(mode.name());
	}

	/**
	 * Tell if the depth bias does something.
	 * @return true when the constant or the slope is not 0
	 */
	public boolean biasEnabled() {
		return this.biasConstant != 0f || this.biasSlope != 0f;
	}

	/**
	 * A colour mask as bits.
	 * @param mask the mask
	 * @return bit 0 red, 1 green, 2 blue, 3 alpha
	 */
	public static int maskBits(final ColorMask mask) {
		return maskBits(mask.red(), mask.green(), mask.blue(), mask.alpha());
	}

	/**
	 * A colour mask as bits.
	 * @param red write red
	 * @param green write green
	 * @param blue write blue
	 * @param alpha write alpha
	 * @return bit 0 red, 1 green, 2 blue, 3 alpha
	 */
	public static int maskBits(final boolean red, final boolean green, final boolean blue, final boolean alpha) {
		return (red ? 1 : 0) | (green ? 2 : 0) | (blue ? 4 : 0) | (alpha ? 8 : 0);
	}

	/**
	 * The OpenGL primitive of a topology (convenience for the tests).
	 * @param topology the topology
	 * @return GL_POINTS, GL_LINES...
	 */
	public static int primitiveOf(final Topology topology) {
		return GlFormats.primitive(topology);
	}
}
