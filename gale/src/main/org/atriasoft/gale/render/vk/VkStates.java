package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.ColorMask;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The translations of a pipeline state into Vulkan values (RENDER_VULKAN.md section 6): vertex formats, topologies, polygon
 * modes, culling, winding, blending, colour masks, descriptor types, and the dynamic states every pipeline declares. Pure.
 */
final class VkStates {
	/** The dynamic states of every pipeline (core 1.3), the line width aside: what the draw sets by difference. */
	private static final int[] DYNAMIC = { Vk.VK_DYNAMIC_STATE_VIEWPORT, Vk.VK_DYNAMIC_STATE_SCISSOR, Vk.VK_DYNAMIC_STATE_BLEND_CONSTANTS,
			Vk.VK_DYNAMIC_STATE_DEPTH_BIAS, Vk.VK_DYNAMIC_STATE_DEPTH_BIAS_ENABLE, Vk.VK_DYNAMIC_STATE_CULL_MODE, Vk.VK_DYNAMIC_STATE_FRONT_FACE,
			Vk.VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE, Vk.VK_DYNAMIC_STATE_DEPTH_WRITE_ENABLE, Vk.VK_DYNAMIC_STATE_DEPTH_COMPARE_OP };

	private VkStates() {
	}

	/**
	 * The dynamic states of a pipeline: viewport, scissor, blend constant, depth bias (values and enable), culling, front face,
	 * depth test, write and function; the line width too when the device has wide lines (without them it is 1, static).
	 * @param wideLines whether the device enabled wideLines
	 * @return the VkDynamicState values
	 */
	static int[] dynamicStates(final boolean wideLines) {
		if (!wideLines) {
			return VkStates.DYNAMIC.clone();
		}
		final int[] states = new int[VkStates.DYNAMIC.length + 1];
		System.arraycopy(VkStates.DYNAMIC, 0, states, 0, VkStates.DYNAMIC.length);
		states[VkStates.DYNAMIC.length] = Vk.VK_DYNAMIC_STATE_LINE_WIDTH;
		return states;
	}

	/**
	 * The VkFormat of a vertex attribute: floats as SFLOAT, UNORM8X4 as R8G8B8A8_UNORM, integers as SINT or UINT.
	 * @param format the format of the API
	 * @return the VkFormat
	 */
	static int vertexFormat(final VertexFormat format) {
		return switch (format) {
		case FLOAT -> Vk.VK_FORMAT_R32_SFLOAT;
		case FLOAT2 -> Vk.VK_FORMAT_R32G32_SFLOAT;
		case FLOAT3 -> Vk.VK_FORMAT_R32G32B32_SFLOAT;
		case FLOAT4 -> Vk.VK_FORMAT_R32G32B32A32_SFLOAT;
		case UNORM8X4 -> Vk.VK_FORMAT_R8G8B8A8_UNORM;
		case INT -> Vk.VK_FORMAT_R32_SINT;
		case INT2 -> Vk.VK_FORMAT_R32G32_SINT;
		case INT3 -> Vk.VK_FORMAT_R32G32B32_SINT;
		case INT4 -> Vk.VK_FORMAT_R32G32B32A32_SINT;
		case UINT -> Vk.VK_FORMAT_R32_UINT;
		};
	}

	/**
	 * The VkPrimitiveTopology of a topology.
	 * @param topology the topology of the API
	 * @return the VkPrimitiveTopology
	 */
	static int topology(final Topology topology) {
		return switch (topology) {
		case POINTS -> Vk.VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
		case LINES -> Vk.VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
		case LINE_STRIP -> Vk.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
		case TRIANGLES -> Vk.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
		case TRIANGLE_STRIP -> Vk.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
		case TRIANGLE_FAN -> Vk.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN;
		};
	}

	/**
	 * The VkPolygonMode of a polygon mode (LINE and POINT need fillModeNonSolid: the common rules ask for the wireframe
	 * capability).
	 * @param mode the polygon mode of the API
	 * @return the VkPolygonMode
	 */
	static int polygonMode(final PolygonMode mode) {
		return switch (mode) {
		case FILL -> Vk.VK_POLYGON_MODE_FILL;
		case LINE -> Vk.VK_POLYGON_MODE_LINE;
		case POINT -> Vk.VK_POLYGON_MODE_POINT;
		};
	}

	/**
	 * The VkCullModeFlags of a cull mode.
	 * @param cull the cull mode of the API
	 * @return the VkCullModeFlags
	 */
	static int cullMode(final CullMode cull) {
		return switch (cull) {
		case NONE -> Vk.VK_CULL_MODE_NONE;
		case FRONT -> Vk.VK_CULL_MODE_FRONT_BIT;
		case BACK -> Vk.VK_CULL_MODE_BACK_BIT;
		};
	}

	/**
	 * The VkFrontFace of a winding, as the API says it (in the window, whose image is the one of OpenGL).
	 * @param face the winding of a front face
	 * @return the VkFrontFace
	 */
	static int frontFace(final FrontFace face) {
		return switch (face) {
		case CCW -> Vk.VK_FRONT_FACE_COUNTER_CLOCKWISE;
		case CW -> Vk.VK_FRONT_FACE_CLOCKWISE;
		};
	}

	/**
	 * The VkBlendFactor of a blend factor.
	 * @param factor the factor of the API
	 * @return the VkBlendFactor
	 */
	static int blendFactor(final BlendFactor factor) {
		return switch (factor) {
		case ZERO -> Vk.VK_BLEND_FACTOR_ZERO;
		case ONE -> Vk.VK_BLEND_FACTOR_ONE;
		case SRC_COLOR -> Vk.VK_BLEND_FACTOR_SRC_COLOR;
		case ONE_MINUS_SRC_COLOR -> Vk.VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
		case DST_COLOR -> Vk.VK_BLEND_FACTOR_DST_COLOR;
		case ONE_MINUS_DST_COLOR -> Vk.VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
		case SRC_ALPHA -> Vk.VK_BLEND_FACTOR_SRC_ALPHA;
		case ONE_MINUS_SRC_ALPHA -> Vk.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
		case DST_ALPHA -> Vk.VK_BLEND_FACTOR_DST_ALPHA;
		case ONE_MINUS_DST_ALPHA -> Vk.VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
		case CONSTANT_COLOR -> Vk.VK_BLEND_FACTOR_CONSTANT_COLOR;
		case ONE_MINUS_CONSTANT_COLOR -> Vk.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
		case CONSTANT_ALPHA -> Vk.VK_BLEND_FACTOR_CONSTANT_ALPHA;
		case ONE_MINUS_CONSTANT_ALPHA -> Vk.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
		case SRC_ALPHA_SATURATE -> Vk.VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
		};
	}

	/**
	 * The VkBlendOp of a blend operation.
	 * @param op the operation of the API
	 * @return the VkBlendOp
	 */
	static int blendOp(final BlendOp op) {
		return switch (op) {
		case ADD -> Vk.VK_BLEND_OP_ADD;
		case SUBTRACT -> Vk.VK_BLEND_OP_SUBTRACT;
		case REVERSE_SUBTRACT -> Vk.VK_BLEND_OP_REVERSE_SUBTRACT;
		case MIN -> Vk.VK_BLEND_OP_MIN;
		case MAX -> Vk.VK_BLEND_OP_MAX;
		};
	}

	/**
	 * The VkColorComponentFlags of a colour mask.
	 * @param mask the channels written
	 * @return the flags
	 */
	static int colorMask(final ColorMask mask) {
		return (mask.red() ? Vk.VK_COLOR_COMPONENT_R_BIT : 0) | (mask.green() ? Vk.VK_COLOR_COMPONENT_G_BIT : 0) | (mask.blue() ? Vk.VK_COLOR_COMPONENT_B_BIT : 0)
				| (mask.alpha() ? Vk.VK_COLOR_COMPONENT_A_BIT : 0);
	}

	/**
	 * The VkDescriptorType of a binding (decision of R2.1): a block of the frame ring is a dynamic uniform buffer (its offset
	 * given at each bind), a block of a buffer a uniform buffer, textures combined image samplers.
	 * @param kind the kind of the binding
	 * @return the VkDescriptorType
	 */
	static int descriptorType(final BindingKind kind) {
		return switch (kind) {
		case RING_BLOCK -> Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC;
		case BUFFER_BLOCK -> Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
		case TEXTURE -> Vk.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
		};
	}
}
