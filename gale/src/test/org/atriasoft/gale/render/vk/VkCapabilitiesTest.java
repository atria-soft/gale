package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;

import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.GpuInfo.QueueFamily;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The capabilities of a Vulkan device, from a made-up description (RENDER_VULKAN.md section 3.4, decision V8). */
class VkCapabilitiesTest {
	private static final int COLOR = Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | Vk.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | Vk.VK_FORMAT_FEATURE_TRANSFER_SRC_BIT
			| Vk.VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
	private static final int DEPTH = Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | Vk.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT
			| Vk.VK_FORMAT_FEATURE_TRANSFER_SRC_BIT | Vk.VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
	/** lavapipe as R6.1 saw it: 1/4/8 samples, depth resolve SAMPLE_ZERO alone. */
	private static final GpuLimits LAVAPIPE = new GpuLimits(16384, 256, 8, 1_000_000, 1_000_000, 8, 65536, 16, 128, 16.0f, 0xD, 0xD,
			Vk.VK_RESOLVE_MODE_SAMPLE_ZERO_BIT);

	private static GpuInfo gpu(final GpuLimits limits, final Set<GpuFeature> features) {
		return new GpuInfo(0, "llvmpipe", GpuType.CPU, Vk.makeApiVersion(0, 1, 4, 318), 1, "llvmpipe", "Mesa 25", Set.of(), features,
				List.of(new QueueFamily(Vk.VK_QUEUE_GRAPHICS_BIT, 1, false)), EnumSet.allOf(GpuFormat.class), limits, 0);
	}

	/** Every format has every feature its kind needs. */
	private static int everything(final int vkFormat) {
		return (VkFormats.aspects(vkFormat) & Vk.VK_IMAGE_ASPECT_COLOR_BIT) != 0 ? VkCapabilitiesTest.COLOR : VkCapabilitiesTest.DEPTH;
	}

	@Test
	void lavapipeAnnouncesEveryFormatAndTheResolveItCanDo() {
		final VkCapabilities.Result result = VkCapabilities.of(VkCapabilitiesTest.gpu(VkCapabilitiesTest.LAVAPIPE, EnumSet.allOf(GpuFeature.class)),
				VkCapabilitiesTest::everything);
		final DeviceCapabilities caps = result.capabilities();
		assertEquals("vulkan", caps.backend());
		assertEquals("1.4.318 (llvmpipe Mesa 25)", caps.apiVersion());
		assertEquals(2, caps.framesInFlight());
		assertEquals(8, caps.maxSamples());
		assertEquals(List.of(1, 4, 8), List.copyOf(caps.sampleCounts()), "lavapipe has no 2 samples: 0xD is 1, 4 and 8");
		assertEquals(1, caps.closestSupportedSamples(2));
		assertEquals(128, caps.maxPushConstantBytes(), "the range every layout declares, not the 256 of the device");
		assertEquals(65536, caps.maxUniformBlockBytes());
		assertEquals(16, caps.uniformOffsetAlignment());
		assertEquals(16, caps.maxSamplersPerStage());
		assertEquals(16f, caps.maxAnisotropy());
		assertTrue(caps.wireframe());
		assertEquals(EnumSet.of(TextureFormat.DEPTH16, TextureFormat.DEPTH24, TextureFormat.DEPTH32F, TextureFormat.DEPTH24_STENCIL8), caps.depthFormats());
		assertEquals(EnumSet.complementOf(EnumSet.copyOf(caps.depthFormats())), caps.colorTargetFormats());
		assertEquals(EnumSet.of(DepthResolve.ANY, DepthResolve.SAMPLE_ZERO), caps.depthResolves(), "ANY is done as SAMPLE_ZERO");
		assertEquals(Vk.VK_FORMAT_X8_D24_UNORM_PACK32, result.vkFormats().get(TextureFormat.DEPTH24));
		assertTrue(result.substitutions().isEmpty());
	}

	@Test
	void depth24WithoutX8D24IsD32FAndStillListed() {
		final IntUnaryOperator amd = format -> format == Vk.VK_FORMAT_X8_D24_UNORM_PACK32 || format == Vk.VK_FORMAT_D24_UNORM_S8_UINT ? 0
				: VkCapabilitiesTest.everything(format);
		final VkCapabilities.Result result = VkCapabilities.of(VkCapabilitiesTest.gpu(VkCapabilitiesTest.LAVAPIPE, EnumSet.allOf(GpuFeature.class)), amd);
		assertEquals(Vk.VK_FORMAT_D32_SFLOAT, result.vkFormats().get(TextureFormat.DEPTH24));
		assertEquals(Vk.VK_FORMAT_D32_SFLOAT_S8_UINT, result.vkFormats().get(TextureFormat.DEPTH24_STENCIL8));
		assertTrue(result.capabilities().depthFormats().contains(TextureFormat.DEPTH24), "DEPTH24 stays usable (V8)");
		assertTrue(result.capabilities().depthFormats().contains(TextureFormat.DEPTH24_STENCIL8));
		assertEquals(2, result.substitutions().size(), result.substitutions().toString());
		assertTrue(result.substitutions().get(0).startsWith("DEPTH24 is D32_SFLOAT"), result.substitutions().get(0));
		assertTrue(result.substitutions().get(0).contains("depth bias"), result.substitutions().get(0));
	}

	@Test
	void aFormatWithoutItsFeaturesIsNotATarget() {
		final IntUnaryOperator noFloatTarget = format -> format == Vk.VK_FORMAT_R16G16B16A16_SFLOAT ? Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT
				: format == Vk.VK_FORMAT_D16_UNORM ? Vk.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT : VkCapabilitiesTest.everything(format);
		final VkCapabilities.Result result = VkCapabilities.of(VkCapabilitiesTest.gpu(VkCapabilitiesTest.LAVAPIPE, EnumSet.allOf(GpuFeature.class)),
				noFloatTarget);
		assertFalse(result.capabilities().colorTargetFormats().contains(TextureFormat.RGBA16F));
		assertFalse(result.capabilities().depthFormats().contains(TextureFormat.DEPTH16), "a depth target is also sampled (shadow maps)");
		assertEquals(Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT, result.features().get(TextureFormat.RGBA16F));
	}

	@Test
	void aTargetBlendsWhenItsFormatHasTheBlendFeature() {
		final IntUnaryOperator noBlendOnFloat = format -> format == Vk.VK_FORMAT_R16G16B16A16_SFLOAT || format == Vk.VK_FORMAT_R32_SFLOAT
				? VkCapabilitiesTest.COLOR : VkCapabilitiesTest.everything(format) | (VkCapabilitiesTest.everything(format) == VkCapabilitiesTest.COLOR
						? Vk.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT : 0);
		final DeviceCapabilities caps = VkCapabilities
				.of(VkCapabilitiesTest.gpu(VkCapabilitiesTest.LAVAPIPE, EnumSet.allOf(GpuFeature.class)), noBlendOnFloat).capabilities();
		assertTrue(caps.colorTargetFormats().contains(TextureFormat.RGBA16F) && caps.colorTargetFormats().contains(TextureFormat.R32F), "still colour targets");
		assertFalse(caps.supportsBlend(TextureFormat.RGBA16F));
		assertFalse(caps.supportsBlend(TextureFormat.R32F));
		assertTrue(caps.supportsBlend(TextureFormat.RGBA8) && caps.supportsBlend(TextureFormat.BGRA8) && caps.supportsBlend(TextureFormat.R8));
		assertFalse(caps.blendableFormats().contains(TextureFormat.DEPTH24));
		// everything() has no blend feature: a device that announces none blends into nothing
		final DeviceCapabilities none = VkCapabilities
				.of(VkCapabilitiesTest.gpu(VkCapabilitiesTest.LAVAPIPE, EnumSet.allOf(GpuFeature.class)), VkCapabilitiesTest::everything).capabilities();
		assertTrue(none.blendableFormats().isEmpty());
	}

	@Test
	void limitsAndOptionalFeaturesFollowTheDevice() {
		final GpuLimits discrete = new GpuLimits(32768, 128, 32, 4, 64, 8, 1 << 30, 256, 128, 8.0f, 0x7F, 0x0F,
				Vk.VK_RESOLVE_MODE_SAMPLE_ZERO_BIT | Vk.VK_RESOLVE_MODE_MIN_BIT | Vk.VK_RESOLVE_MODE_MAX_BIT);
		final DeviceCapabilities caps = VkCapabilities
				.of(VkCapabilitiesTest.gpu(discrete, EnumSet.of(GpuFeature.FILL_MODE_NON_SOLID)), VkCapabilitiesTest::everything).capabilities();
		assertEquals(8, caps.maxSamples(), "the largest count colour and depth both have");
		assertEquals(List.of(1, 2, 4, 8), List.copyOf(caps.sampleCounts()), "colour 0x7F and depth 0x0F share 1, 2, 4 and 8");
		assertEquals(65536, caps.maxUniformBlockBytes(), "capped: what GL announces too");
		assertEquals(256, caps.uniformOffsetAlignment());
		assertEquals(4, caps.maxSamplersPerStage());
		assertEquals(1f, caps.maxAnisotropy(), "without samplerAnisotropy");
		assertTrue(caps.wireframe());
		assertFalse(caps.wideLines());
		assertFalse(caps.depthBiasClamp());
		assertEquals(EnumSet.allOf(DepthResolve.class), caps.depthResolves());
		assertEquals(0x0F, VkCapabilities.sampleCounts(discrete, true));
		assertEquals(0x7F, VkCapabilities.sampleCounts(discrete, false));
	}

	@Test
	void aFormatBlitsAndFiltersWhenItsFeaturesSayIt() {
		final int blit = Vk.VK_FORMAT_FEATURE_BLIT_SRC_BIT | Vk.VK_FORMAT_FEATURE_BLIT_DST_BIT;
		final IntUnaryOperator features = format -> {
			final int base = VkCapabilitiesTest.everything(format);
			if (format == Vk.VK_FORMAT_R16G16B16A16_SFLOAT) {
				return base | blit; // blits, no linear filter
			}
			if (format == Vk.VK_FORMAT_R32_SFLOAT) {
				return base | Vk.VK_FORMAT_FEATURE_BLIT_SRC_BIT | Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT; // no target
			}
			if (format == Vk.VK_FORMAT_R8_UNORM) {
				return base; // neither
			}
			return base | blit | Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
		};
		final DeviceCapabilities caps = VkCapabilities.of(VkCapabilitiesTest.gpu(VkCapabilitiesTest.LAVAPIPE, EnumSet.allOf(GpuFeature.class)), features)
				.capabilities();
		assertTrue(caps.supportsBlit(TextureFormat.RGBA8, TextureFormat.BGRA8, Filter.LINEAR));
		assertTrue(caps.supportsBlit(TextureFormat.RGBA16F, TextureFormat.RGBA16F, Filter.NEAREST));
		assertFalse(caps.supportsBlit(TextureFormat.RGBA16F, TextureFormat.RGBA16F, Filter.LINEAR), "no linear filter on the source");
		assertTrue(caps.supportsBlit(TextureFormat.R32F, TextureFormat.RGBA8, Filter.LINEAR));
		assertFalse(caps.supportsBlit(TextureFormat.RGBA8, TextureFormat.R32F, Filter.NEAREST), "no BLIT_DST on the target");
		assertFalse(caps.supportsBlit(TextureFormat.R8, TextureFormat.R8, Filter.NEAREST));
		assertTrue(caps.supportsBlit(TextureFormat.DEPTH32F, TextureFormat.DEPTH32F, Filter.NEAREST));
		assertFalse(caps.supportsBlit(TextureFormat.DEPTH32F, TextureFormat.DEPTH32F, Filter.LINEAR), "depth is NEAREST even when the device filters it");
		assertTrue(caps.supportsMipmaps(TextureFormat.RGBA8));
		assertFalse(caps.supportsMipmaps(TextureFormat.RGBA16F));
		assertFalse(caps.supportsMipmaps(TextureFormat.R32F), "it cannot be written by a blit");
		assertFalse(caps.supportsMipmaps(TextureFormat.R8));
		assertFalse(caps.supportsMipmaps(TextureFormat.DEPTH32F));
	}
}
