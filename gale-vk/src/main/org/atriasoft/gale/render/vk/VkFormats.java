package org.atriasoft.gale.render.vk;

import java.util.Set;

import org.atriasoft.gale.render.BorderColor;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Wrap;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The translations of the API into Vulkan values (RENDER_VULKAN.md section 6): formats, usages, layouts, aspects, sampler
 * modes. Pure.
 */
final class VkFormats {
	private VkFormats() {
	}

	/**
	 * The VkFormats of a format, the one wanted first: DEPTH24 is {@code X8_D24_UNORM_PACK32}, else {@code D32_SFLOAT} (decision
	 * V8); DEPTH24_STENCIL8 is {@code D24_UNORM_S8_UINT}, else {@code D32_SFLOAT_S8_UINT}.
	 * @param format the format
	 * @return one or two VkFormat
	 */
	static int[] candidates(final TextureFormat format) {
		return switch (format) {
		case RGBA8 -> new int[] { Vk.VK_FORMAT_R8G8B8A8_UNORM };
		case RGBA8_SRGB -> new int[] { Vk.VK_FORMAT_R8G8B8A8_SRGB };
		case BGRA8 -> new int[] { Vk.VK_FORMAT_B8G8R8A8_UNORM };
		case R8 -> new int[] { Vk.VK_FORMAT_R8_UNORM };
		case RG8 -> new int[] { Vk.VK_FORMAT_R8G8_UNORM };
		case RGBA16F -> new int[] { Vk.VK_FORMAT_R16G16B16A16_SFLOAT };
		case R32F -> new int[] { Vk.VK_FORMAT_R32_SFLOAT };
		case DEPTH16 -> new int[] { Vk.VK_FORMAT_D16_UNORM };
		case DEPTH24 -> new int[] { Vk.VK_FORMAT_X8_D24_UNORM_PACK32, Vk.VK_FORMAT_D32_SFLOAT };
		case DEPTH32F -> new int[] { Vk.VK_FORMAT_D32_SFLOAT };
		case DEPTH24_STENCIL8 -> new int[] { Vk.VK_FORMAT_D24_UNORM_S8_UINT, Vk.VK_FORMAT_D32_SFLOAT_S8_UINT };
		};
	}

	/**
	 * The name of a VkFormat gale uses, for the messages.
	 * @param vkFormat the VkFormat
	 * @return its name without the VK_FORMAT_ prefix
	 */
	static String name(final int vkFormat) {
		return switch (vkFormat) {
		case Vk.VK_FORMAT_R8G8B8A8_UNORM -> "R8G8B8A8_UNORM";
		case Vk.VK_FORMAT_R8G8B8A8_SRGB -> "R8G8B8A8_SRGB";
		case Vk.VK_FORMAT_B8G8R8A8_UNORM -> "B8G8R8A8_UNORM";
		case Vk.VK_FORMAT_R8_UNORM -> "R8_UNORM";
		case Vk.VK_FORMAT_R8G8_UNORM -> "R8G8_UNORM";
		case Vk.VK_FORMAT_R16G16B16A16_SFLOAT -> "R16G16B16A16_SFLOAT";
		case Vk.VK_FORMAT_R32_SFLOAT -> "R32_SFLOAT";
		case Vk.VK_FORMAT_D16_UNORM -> "D16_UNORM";
		case Vk.VK_FORMAT_X8_D24_UNORM_PACK32 -> "X8_D24_UNORM_PACK32";
		case Vk.VK_FORMAT_D32_SFLOAT -> "D32_SFLOAT";
		case Vk.VK_FORMAT_D24_UNORM_S8_UINT -> "D24_UNORM_S8_UINT";
		case Vk.VK_FORMAT_D32_SFLOAT_S8_UINT -> "D32_SFLOAT_S8_UINT";
		default -> "VkFormat " + vkFormat;
		};
	}

	/**
	 * The aspects of a VkFormat gale uses.
	 * @param vkFormat the VkFormat
	 * @return COLOR, DEPTH, or DEPTH and STENCIL
	 */
	static int aspects(final int vkFormat) {
		return switch (vkFormat) {
		case Vk.VK_FORMAT_D16_UNORM, Vk.VK_FORMAT_X8_D24_UNORM_PACK32, Vk.VK_FORMAT_D32_SFLOAT -> Vk.VK_IMAGE_ASPECT_DEPTH_BIT;
		case Vk.VK_FORMAT_D24_UNORM_S8_UINT, Vk.VK_FORMAT_D32_SFLOAT_S8_UINT -> Vk.VK_IMAGE_ASPECT_DEPTH_BIT | Vk.VK_IMAGE_ASPECT_STENCIL_BIT;
		default -> Vk.VK_IMAGE_ASPECT_COLOR_BIT;
		};
	}

	/**
	 * The aspect a shader samples, or a copy reads, of a VkFormat: the depth alone for a depth and stencil format.
	 * @param vkFormat the VkFormat
	 * @return COLOR or DEPTH
	 */
	static int readAspect(final int vkFormat) {
		return (VkFormats.aspects(vkFormat) & Vk.VK_IMAGE_ASPECT_DEPTH_BIT) != 0 ? Vk.VK_IMAGE_ASPECT_DEPTH_BIT : Vk.VK_IMAGE_ASPECT_COLOR_BIT;
	}

	/**
	 * The bytes of a texel of a VkFormat gale uses, as a copy to a buffer writes it (the depth aspect alone for a depth and
	 * stencil format).
	 * @param vkFormat the VkFormat
	 * @return the bytes per texel
	 */
	static int copyBytes(final int vkFormat) {
		return switch (vkFormat) {
		case Vk.VK_FORMAT_R8_UNORM -> 1;
		case Vk.VK_FORMAT_R8G8_UNORM, Vk.VK_FORMAT_D16_UNORM -> 2;
		case Vk.VK_FORMAT_R16G16B16A16_SFLOAT -> 8;
		default -> 4;
		};
	}

	/**
	 * The VkImageUsageFlags of the usages of a texture.
	 * @param usage the usages
	 * @return the flags
	 */
	static int imageUsage(final Set<TextureUsage> usage) {
		int flags = 0;
		for (final TextureUsage one : usage) {
			flags |= switch (one) {
			case SAMPLED -> Vk.VK_IMAGE_USAGE_SAMPLED_BIT;
			case COLOR_TARGET -> Vk.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
			case DEPTH_TARGET -> Vk.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
			case TRANSFER_SRC -> Vk.VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
			case TRANSFER_DST -> Vk.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
			};
		}
		return flags;
	}

	/**
	 * The VkFormatFeatureFlags (optimal tiling) the usages of a texture need.
	 * @param usage the usages
	 * @return the features
	 */
	static int features(final Set<TextureUsage> usage) {
		int flags = 0;
		for (final TextureUsage one : usage) {
			flags |= switch (one) {
			case SAMPLED -> Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
			case COLOR_TARGET -> Vk.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
			case DEPTH_TARGET -> Vk.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT;
			case TRANSFER_SRC -> Vk.VK_FORMAT_FEATURE_TRANSFER_SRC_BIT;
			case TRANSFER_DST -> Vk.VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
			};
		}
		return flags;
	}

	/**
	 * The VkBufferUsageFlags of a buffer: its usages, and TRANSFER_DST always (the staging copies into it).
	 * @param usage the usages
	 * @return the flags
	 */
	static int bufferUsage(final Set<BufferUsage> usage) {
		int flags = Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT;
		for (final BufferUsage one : usage) {
			flags |= switch (one) {
			case VERTEX -> Vk.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;
			case INDEX -> Vk.VK_BUFFER_USAGE_INDEX_BUFFER_BIT;
			case UNIFORM -> Vk.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;
			case TRANSFER_SRC -> Vk.VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
			case TRANSFER_DST -> Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT;
			};
		}
		return flags;
	}

	/**
	 * The resting layout of a texture (RENDER_VULKAN.md section 6): where it is between two operations.
	 * @param usage the usages of the texture
	 * @return READ_ONLY_OPTIMAL when it is sampled, else ATTACHMENT_OPTIMAL when it is a target, else GENERAL (a texture
	 *         that is only copied)
	 */
	static int restLayout(final Set<TextureUsage> usage) {
		if (usage.contains(TextureUsage.SAMPLED)) {
			return Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL;
		}
		if (usage.contains(TextureUsage.COLOR_TARGET) || usage.contains(TextureUsage.DEPTH_TARGET)) {
			return Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL;
		}
		return Vk.VK_IMAGE_LAYOUT_GENERAL;
	}

	/**
	 * The view type that sees a whole texture.
	 * @param kind the kind of texture
	 * @return 2D, 2D_ARRAY or CUBE
	 */
	static int viewType(final TextureKind kind) {
		return switch (kind) {
		case TEXTURE_2D -> Vk.VK_IMAGE_VIEW_TYPE_2D;
		case TEXTURE_2D_ARRAY -> Vk.VK_IMAGE_VIEW_TYPE_2D_ARRAY;
		case CUBE -> Vk.VK_IMAGE_VIEW_TYPE_CUBE;
		};
	}

	/**
	 * A filter.
	 * @param filter the filter
	 * @return the VkFilter
	 */
	static int filter(final Filter filter) {
		return filter == Filter.NEAREST ? Vk.VK_FILTER_NEAREST : Vk.VK_FILTER_LINEAR;
	}

	/**
	 * The VkSamplerMipmapMode of a mip filter (NONE: NEAREST, with maxLod 0.25, see {@link #maxLod}).
	 * @param filter the mip filter
	 * @return the mode
	 */
	static int mipmapMode(final MipFilter filter) {
		return filter == MipFilter.LINEAR ? Vk.VK_SAMPLER_MIPMAP_MODE_LINEAR : Vk.VK_SAMPLER_MIPMAP_MODE_NEAREST;
	}

	/**
	 * The maxLod of a mip filter: without mips, 0.25 (what the Vulkan specification gives for GL_LINEAR and GL_NEAREST
	 * minification: the base level alone, the minification filter kept), else no clamp.
	 * @param filter the mip filter
	 * @return the maxLod
	 */
	static float maxLod(final MipFilter filter) {
		return filter == MipFilter.NONE ? 0.25f : Vk.VK_LOD_CLAMP_NONE;
	}

	/**
	 * A wrap mode.
	 * @param wrap the mode
	 * @return the VkSamplerAddressMode
	 */
	static int addressMode(final Wrap wrap) {
		return switch (wrap) {
		case REPEAT -> Vk.VK_SAMPLER_ADDRESS_MODE_REPEAT;
		case MIRRORED_REPEAT -> Vk.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
		case CLAMP_TO_EDGE -> Vk.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
		case CLAMP_TO_BORDER -> Vk.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
		};
	}

	/**
	 * A border colour.
	 * @param border the colour
	 * @return the VkBorderColor (float)
	 */
	static int borderColor(final BorderColor border) {
		return switch (border) {
		case TRANSPARENT_BLACK -> Vk.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK;
		case OPAQUE_BLACK -> Vk.VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK;
		case OPAQUE_WHITE -> Vk.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE;
		};
	}

	/**
	 * A comparison.
	 * @param compare the function
	 * @return the VkCompareOp
	 */
	static int compareOp(final CompareFunc compare) {
		return switch (compare) {
		case NEVER -> Vk.VK_COMPARE_OP_NEVER;
		case LESS -> Vk.VK_COMPARE_OP_LESS;
		case EQUAL -> Vk.VK_COMPARE_OP_EQUAL;
		case LEQUAL -> Vk.VK_COMPARE_OP_LESS_OR_EQUAL;
		case GREATER -> Vk.VK_COMPARE_OP_GREATER;
		case NOTEQUAL -> Vk.VK_COMPARE_OP_NOT_EQUAL;
		case GEQUAL -> Vk.VK_COMPARE_OP_GREATER_OR_EQUAL;
		case ALWAYS -> Vk.VK_COMPARE_OP_ALWAYS;
		};
	}
}
