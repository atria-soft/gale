package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.EnumSet;

import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The translation of the formats, usages and sampler states to Vulkan (RENDER_VULKAN.md section 6). */
class VkFormatsTest {
	@Test
	void everyFormatHasANamedVkFormatOfItsKind() {
		for (final TextureFormat format : TextureFormat.values()) {
			for (final int vkFormat : VkFormats.candidates(format)) {
				assertFalse(VkFormats.name(vkFormat).startsWith("VkFormat"), format.toString());
				assertEquals(format.isDepth(), (VkFormats.aspects(vkFormat) & Vk.VK_IMAGE_ASPECT_DEPTH_BIT) != 0, format.toString());
				assertEquals(format.isDepth() ? Vk.VK_IMAGE_ASPECT_DEPTH_BIT : Vk.VK_IMAGE_ASPECT_COLOR_BIT, VkFormats.readAspect(vkFormat));
			}
			if (!format.isDepth()) {
				assertEquals(format.bytesPerPixel(), VkFormats.copyBytes(VkFormats.candidates(format)[0]), format.toString());
			}
		}
		assertEquals(Vk.VK_IMAGE_ASPECT_DEPTH_BIT | Vk.VK_IMAGE_ASPECT_STENCIL_BIT, VkFormats.aspects(Vk.VK_FORMAT_D24_UNORM_S8_UINT));
		assertEquals(2, VkFormats.copyBytes(Vk.VK_FORMAT_D16_UNORM));
		assertEquals(4, VkFormats.copyBytes(Vk.VK_FORMAT_X8_D24_UNORM_PACK32));
	}

	@Test
	void theRestingLayoutFollowsTheUsage() {
		assertEquals(Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL, VkFormats.restLayout(EnumSet.of(TextureUsage.SAMPLED, TextureUsage.COLOR_TARGET)));
		assertEquals(Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, VkFormats.restLayout(EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.TRANSFER_SRC)));
		assertEquals(Vk.VK_IMAGE_LAYOUT_GENERAL, VkFormats.restLayout(EnumSet.of(TextureUsage.TRANSFER_DST)));
	}

	@Test
	void usagesBecomeFlags() {
		assertEquals(Vk.VK_IMAGE_USAGE_SAMPLED_BIT | Vk.VK_IMAGE_USAGE_TRANSFER_DST_BIT,
				VkFormats.imageUsage(EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
		assertEquals(Vk.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT | Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT,
				VkFormats.features(EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
		assertEquals(Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT | Vk.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, VkFormats.bufferUsage(EnumSet.of(BufferUsage.VERTEX)),
				"a buffer is always a copy target: the staging fills it");
	}

	@Test
	void noMipFilterSamplesTheBaseLevelAlone() {
		assertEquals(Vk.VK_SAMPLER_MIPMAP_MODE_NEAREST, VkFormats.mipmapMode(MipFilter.NONE));
		assertEquals(0.25f, VkFormats.maxLod(MipFilter.NONE));
		assertEquals(Vk.VK_LOD_CLAMP_NONE, VkFormats.maxLod(MipFilter.LINEAR));
	}
}
