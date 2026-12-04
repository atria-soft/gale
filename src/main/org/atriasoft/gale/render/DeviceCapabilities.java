package org.atriasoft.gale.render;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * What a backend can do; a caller branches on these, never on the backend's name.
 * @param backend name of the backend ("gl", "vulkan", "null")
 * @param apiVersion version of the underlying API
 * @param deviceName name of the GPU
 * @param framesInFlight number of frames recorded while the GPU works (2)
 * @param maxTextureSize largest width or height
 * @param maxSamples largest sample count of a target, a power of two (the largest of {@code sampleCounts})
 * @param maxPushConstantBytes size of the push constants (at least 128)
 * @param maxUniformBlockBytes largest uniform block (at least 16 KiB)
 * @param uniformOffsetAlignment alignment of block offsets in a buffer or in the ring
 * @param maxSamplersPerStage textures per stage (16)
 * @param wireframe true when PolygonMode.LINE works
 * @param wideLines true when a line width other than 1 works
 * @param depthBiasClamp true when DepthBias.clamp other than 0 works (GL 4.6 or polygon_offset_clamp, Vulkan depthBiasClamp)
 * @param maxAnisotropy largest SamplerDesc.maxAnisotropy, 1 when the device has no anisotropic filtering
 * @param colorTargetFormats formats usable as colour attachments
 * @param depthFormats formats usable as depth attachments
 * @param depthResolves depth resolve modes of a pass
 * @param sampleCounts the sample counts of a target (colour and depth alike): always 1, and the powers of two the device
 *            supports, ascending. Vulkan guarantees 1 and 4 only (a device may lack 2 or 8), GL takes every power of two up to
 *            GL_MAX_SAMPLES; a texture of another count is refused ({@link RenderRules}), see {@link #closestSupportedSamples}
 */
public record DeviceCapabilities(String backend, String apiVersion, String deviceName, int framesInFlight,
		int maxTextureSize, int maxSamples, int maxPushConstantBytes, int maxUniformBlockBytes,
		int uniformOffsetAlignment, int maxSamplersPerStage, boolean wireframe, boolean wideLines, boolean depthBiasClamp,
		float maxAnisotropy, Set<TextureFormat> colorTargetFormats, Set<TextureFormat> depthFormats, Set<DepthResolve> depthResolves,
		Set<Integer> sampleCounts) {
	public DeviceCapabilities {
		if (!(maxAnisotropy >= 1f)) {
			throw new IllegalArgumentException("maxAnisotropy must be at least 1, got " + maxAnisotropy);
		}
		colorTargetFormats = Set.copyOf(colorTargetFormats);
		depthFormats = Set.copyOf(depthFormats);
		depthResolves = Set.copyOf(depthResolves);
		final TreeSet<Integer> counts = new TreeSet<>(sampleCounts);
		for (final int count : counts) {
			if (count < 1 || Integer.bitCount(count) != 1) {
				throw new IllegalArgumentException("sampleCounts must be powers of two, got " + sampleCounts);
			}
		}
		if (counts.isEmpty() || counts.first() != 1 || counts.last() != maxSamples) {
			throw new IllegalArgumentException("sampleCounts must hold 1 and end at maxSamples " + maxSamples + ", got " + sampleCounts);
		}
		sampleCounts = Collections.unmodifiableSortedSet(counts);
	}

	/**
	 * Capabilities of a device that takes every power of two up to {@code maxSamples} (GL, the null backend).
	 * @param backend name of the backend
	 * @param apiVersion version of the underlying API
	 * @param deviceName name of the GPU
	 * @param framesInFlight number of frames recorded while the GPU works
	 * @param maxTextureSize largest width or height
	 * @param maxSamples largest sample count of a target, a power of two
	 * @param maxPushConstantBytes size of the push constants
	 * @param maxUniformBlockBytes largest uniform block
	 * @param uniformOffsetAlignment alignment of block offsets
	 * @param maxSamplersPerStage textures per stage
	 * @param wireframe true when PolygonMode.LINE works
	 * @param wideLines true when a line width other than 1 works
	 * @param depthBiasClamp true when DepthBias.clamp other than 0 works
	 * @param maxAnisotropy largest SamplerDesc.maxAnisotropy
	 * @param colorTargetFormats formats usable as colour attachments
	 * @param depthFormats formats usable as depth attachments
	 * @param depthResolves depth resolve modes of a pass
	 */
	public DeviceCapabilities(final String backend, final String apiVersion, final String deviceName, final int framesInFlight, final int maxTextureSize,
			final int maxSamples, final int maxPushConstantBytes, final int maxUniformBlockBytes, final int uniformOffsetAlignment,
			final int maxSamplersPerStage, final boolean wireframe, final boolean wideLines, final boolean depthBiasClamp, final float maxAnisotropy,
			final Set<TextureFormat> colorTargetFormats, final Set<TextureFormat> depthFormats, final Set<DepthResolve> depthResolves) {
		this(backend, apiVersion, deviceName, framesInFlight, maxTextureSize, maxSamples, maxPushConstantBytes, maxUniformBlockBytes,
				uniformOffsetAlignment, maxSamplersPerStage, wireframe, wideLines, depthBiasClamp, maxAnisotropy, colorTargetFormats, depthFormats,
				depthResolves, DeviceCapabilities.powersOfTwoUpTo(maxSamples));
	}

	/**
	 * Every power of two up to a limit, the counts of a device that has no hole (GL: GL_MAX_SAMPLES).
	 * @param max the largest count, a power of two (1 when below)
	 * @return 1, 2, 4... up to {@code max}
	 */
	public static Set<Integer> powersOfTwoUpTo(final int max) {
		final TreeSet<Integer> counts = new TreeSet<>();
		counts.add(1);
		for (int count = 2; count > 0 && count <= max; count <<= 1) {
			counts.add(count);
		}
		return counts;
	}

	/**
	 * Whether a target of this sample count can be made.
	 * @param samples the count
	 * @return true when the device supports it (1 always)
	 */
	public boolean supportsSamples(final int samples) {
		return this.sampleCounts.contains(samples);
	}

	/**
	 * The count to ask for when {@code samples} is wanted: the largest supported count that does not exceed it (a window of
	 * 2 samples on a device that has 1 and 4 gets 1: rounding up would be a count the user never asked for).
	 * @param samples the count wanted, any value
	 * @return the largest supported count at most {@code samples}, 1 when {@code samples} is below 1
	 */
	public int closestSupportedSamples(final int samples) {
		int best = 1;
		for (final int count : this.sampleCounts) {
			if (count <= samples) {
				best = count;
			}
		}
		return best;
	}
}
