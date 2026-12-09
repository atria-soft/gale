package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/** The sample counts of the capabilities: the set, the rounding helper, and the refusal of a count the device lacks (R6.2 review). */
class DeviceCapabilitiesSamplesTest {
	/** A device that has 1, 4 and 8 samples, no 2 (lavapipe). */
	private static DeviceCapabilities withCounts(final Set<Integer> counts, final int max) {
		final DeviceCapabilities base = NullDevice.defaultCapabilities();
		return new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(), base.maxTextureSize(), max,
				base.maxPushConstantBytes(), base.maxUniformBlockBytes(), base.uniformOffsetAlignment(), base.maxSamplersPerStage(), base.wireframe(),
				base.wideLines(), base.depthBiasClamp(), base.maxAnisotropy(), base.colorTargetFormats(), base.depthFormats(), base.depthResolves(), counts);
	}

	@Test
	void theDeviceWithoutAHoleTakesEveryPowerOfTwoUpToItsMaximum() {
		assertEquals(List.of(1, 2, 4, 8), List.copyOf(DeviceCapabilities.powersOfTwoUpTo(8)));
		assertEquals(List.of(1), List.copyOf(DeviceCapabilities.powersOfTwoUpTo(1)));
		assertEquals(List.of(1), List.copyOf(DeviceCapabilities.powersOfTwoUpTo(0)));
		final DeviceCapabilities none = NullDevice.defaultCapabilities();
		assertEquals(List.of(1, 2, 4, 8), List.copyOf(none.sampleCounts()), "the null device takes them all");
		assertEquals(8, none.maxSamples());
	}

	@Test
	void aDeviceWithAHoleRoundsDownNeverUp() {
		final DeviceCapabilities lavapipe = DeviceCapabilitiesSamplesTest.withCounts(Set.of(8, 1, 4), 8);
		assertEquals(List.of(1, 4, 8), List.copyOf(lavapipe.sampleCounts()), "ascending");
		assertTrue(lavapipe.supportsSamples(1) && lavapipe.supportsSamples(4) && lavapipe.supportsSamples(8));
		assertFalse(lavapipe.supportsSamples(2));
		assertFalse(lavapipe.supportsSamples(16));
		assertEquals(1, lavapipe.closestSupportedSamples(2), "a window of 2 samples: 1, not 4");
		assertEquals(4, lavapipe.closestSupportedSamples(7));
		assertEquals(8, lavapipe.closestSupportedSamples(64), "above the maximum: the maximum");
		assertEquals(1, lavapipe.closestSupportedSamples(0));
		assertEquals(1, lavapipe.closestSupportedSamples(-3));
		assertEquals(4, lavapipe.closestSupportedSamples(4));
	}

	@Test
	void theCountsAreCheckedAtConstruction() {
		assertThrows(IllegalArgumentException.class, () -> DeviceCapabilitiesSamplesTest.withCounts(Set.of(4), 4), "1 is always there");
		assertThrows(IllegalArgumentException.class, () -> DeviceCapabilitiesSamplesTest.withCounts(Set.of(1, 3), 3), "a power of two");
		assertThrows(IllegalArgumentException.class, () -> DeviceCapabilitiesSamplesTest.withCounts(Set.of(1, 4), 8), "the maximum is a count");
		assertThrows(UnsupportedOperationException.class, () -> DeviceCapabilitiesSamplesTest.withCounts(Set.of(1, 4), 4).sampleCounts().add(2));
	}

	@Test
	void aTextureOfACountTheDeviceLacksIsRefusedWithTheCountsAndTheHelper() {
		final DeviceCapabilities caps = DeviceCapabilitiesSamplesTest.withCounts(Set.of(1, 4), 4);
		final NullDevice device = new NullDevice(caps);
		final TextureDesc two = new TextureDesc("msaa2", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 2, EnumSet.of(TextureUsage.COLOR_TARGET));
		final RenderException refused = assertThrows(RenderException.class, () -> device.createTexture(two));
		assertTrue(refused.getMessage().contains("2 samples is not supported") && refused.getMessage().contains("[1, 4]")
				&& refused.getMessage().contains("closestSupportedSamples(2) = 1"), refused.getMessage());
		final TextureDesc eight = new TextureDesc("msaa8", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 8, EnumSet.of(TextureUsage.COLOR_TARGET));
		assertThrows(RenderException.class, () -> device.createTexture(eight), "above the maximum");
		final TextureDesc four = new TextureDesc("msaa4", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 4, EnumSet.of(TextureUsage.COLOR_TARGET));
		assertTrue(device.createTexture(four) != null);
		final TextureDesc rounded = new TextureDesc("msaa1", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, caps.closestSupportedSamples(2),
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED));
		assertTrue(device.createTexture(rounded) != null, "the rounded count is accepted");
	}
}
