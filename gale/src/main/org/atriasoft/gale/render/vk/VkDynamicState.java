package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The values of a pipeline state that Vulkan takes at the draw (RENDER_VULKAN.md section 6, "États dynamiques"), translated once
 * when the pipeline is made; the draw (lot R6.5) sets them by difference with what the command buffer has. Viewport, scissor and
 * blend constant are not in a pipeline state: the pass sets them. Pure.
 * @param cullMode the VkCullModeFlags
 * @param frontFace the VkFrontFace as the API says it, true in the window; {@link #frontFace(boolean)} inverts it off screen
 * @param depthTest whether the depth is tested
 * @param depthWrite whether the depth is written
 * @param depthCompareOp the VkCompareOp of the test
 * @param depthBias whether the depth bias is on (DepthBias.isEnabled)
 * @param biasConstant the constant factor of the bias
 * @param biasClamp the clamp of the bias (0 without depthBiasClamp)
 * @param biasSlope the slope factor of the bias
 * @param lineWidth the line width (1 unless the device has wide lines)
 */
record VkDynamicState(int cullMode, int frontFace, boolean depthTest, boolean depthWrite, int depthCompareOp, boolean depthBias, float biasConstant,
		float biasClamp, float biasSlope, float lineWidth) {
	/**
	 * The dynamic part of a state.
	 * @param state the pipeline state
	 * @return its values for Vulkan
	 */
	static VkDynamicState of(final PipelineState state) {
		final RasterState raster = state.raster();
		final DepthBias bias = raster.depthBias();
		return new VkDynamicState(VkStates.cullMode(raster.cull()), VkStates.frontFace(raster.frontFace()), state.depth().test(), state.depth().write(),
				VkFormats.compareOp(state.depth().func()), bias.isEnabled(), bias.constant(), bias.clamp(), bias.slope(), raster.lineWidth());
	}

	/**
	 * The front face to set in a pass (RENDER_API.md section 7): the window is flipped by a viewport of negative height, so its
	 * image and its winding are those of OpenGL; an off-screen target is not flipped (its memory is the one of OpenGL), so its
	 * winding is seen upside down: the front face is inverted there.
	 * @param window whether the pass draws into the window
	 * @return the VkFrontFace to set
	 */
	int frontFace(final boolean window) {
		if (window) {
			return this.frontFace;
		}
		return this.frontFace == Vk.VK_FRONT_FACE_COUNTER_CLOCKWISE ? Vk.VK_FRONT_FACE_CLOCKWISE : Vk.VK_FRONT_FACE_COUNTER_CLOCKWISE;
	}
}
