package org.atriasoft.gale.render;

import java.util.Collections;
import java.util.EnumSet;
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
 * @param blendableFormats the colour target formats a blending pipeline may draw into (a subset of {@code colorTargetFormats}): GL
 *            and the null backend: every colour target (there is no integer target format); Vulkan: those whose features have
 *            FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND; see {@link #supportsBlend}, {@link RenderRules#checkBlendTarget}
 * @param blitSourceFormats the formats a blit may read (Vulkan: FORMAT_FEATURE_BLIT_SRC; GL and the null backend: all of them)
 * @param blitTargetFormats the formats a blit may write (Vulkan: FORMAT_FEATURE_BLIT_DST; GL and the null backend: all of them)
 * @param linearFilterFormats the formats a sampler reads with {@link Filter#LINEAR}, a blit reads with it and a mip chain is
 *            made of (Vulkan: FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR; GL: every format, a depth texture is sampled linearly
 *            when it is not compared; the null backend: every colour format); a depth blit and a depth mip chain are NEAREST
 *            or refused whatever the device says, see {@link #supportsBlit}, {@link #supportsMipmaps}
 */
public record DeviceCapabilities(String backend, String apiVersion, String deviceName, int framesInFlight,
		int maxTextureSize, int maxSamples, int maxPushConstantBytes, int maxUniformBlockBytes,
		int uniformOffsetAlignment, int maxSamplersPerStage, boolean wireframe, boolean wideLines, boolean depthBiasClamp,
		float maxAnisotropy, Set<TextureFormat> colorTargetFormats, Set<TextureFormat> depthFormats, Set<DepthResolve> depthResolves,
		Set<Integer> sampleCounts, Set<TextureFormat> blendableFormats, Set<TextureFormat> blitSourceFormats, Set<TextureFormat> blitTargetFormats,
		Set<TextureFormat> linearFilterFormats) {
	public DeviceCapabilities {
		if (!(maxAnisotropy >= 1f)) {
			throw new IllegalArgumentException("maxAnisotropy must be at least 1, got " + maxAnisotropy);
		}
		colorTargetFormats = Set.copyOf(colorTargetFormats);
		depthFormats = Set.copyOf(depthFormats);
		depthResolves = Set.copyOf(depthResolves);
		blendableFormats = Set.copyOf(blendableFormats);
		blitSourceFormats = Set.copyOf(blitSourceFormats);
		blitTargetFormats = Set.copyOf(blitTargetFormats);
		linearFilterFormats = Set.copyOf(linearFilterFormats);
		if (!colorTargetFormats.containsAll(blendableFormats)) {
			throw new IllegalArgumentException("blendableFormats " + blendableFormats + " are not all colour targets " + colorTargetFormats);
		}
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
	 * Capabilities of a device that blits every format and filters every colour format linearly (GL, the null backend, a test that
	 * changes one limit of them).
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
	 * @param sampleCounts the sample counts of a target
	 * @param blendableFormats the colour target formats a blending pipeline may draw into
	 */
	public DeviceCapabilities(final String backend, final String apiVersion, final String deviceName, final int framesInFlight, final int maxTextureSize,
			final int maxSamples, final int maxPushConstantBytes, final int maxUniformBlockBytes, final int uniformOffsetAlignment,
			final int maxSamplersPerStage, final boolean wireframe, final boolean wideLines, final boolean depthBiasClamp, final float maxAnisotropy,
			final Set<TextureFormat> colorTargetFormats, final Set<TextureFormat> depthFormats, final Set<DepthResolve> depthResolves,
			final Set<Integer> sampleCounts, final Set<TextureFormat> blendableFormats) {
		this(backend, apiVersion, deviceName, framesInFlight, maxTextureSize, maxSamples, maxPushConstantBytes, maxUniformBlockBytes,
				uniformOffsetAlignment, maxSamplersPerStage, wireframe, wideLines, depthBiasClamp, maxAnisotropy, colorTargetFormats, depthFormats,
				depthResolves, sampleCounts, blendableFormats, EnumSet.allOf(TextureFormat.class), EnumSet.allOf(TextureFormat.class),
				DeviceCapabilities.colourFormats());
	}

	/**
	 * Capabilities of a device that blends into every colour target it draws into (GL, the null backend, a test that changes one
	 * limit of them).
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
	 * @param colorTargetFormats formats usable as colour attachments, all of them blendable
	 * @param depthFormats formats usable as depth attachments
	 * @param depthResolves depth resolve modes of a pass
	 * @param sampleCounts the sample counts of a target
	 */
	public DeviceCapabilities(final String backend, final String apiVersion, final String deviceName, final int framesInFlight, final int maxTextureSize,
			final int maxSamples, final int maxPushConstantBytes, final int maxUniformBlockBytes, final int uniformOffsetAlignment,
			final int maxSamplersPerStage, final boolean wireframe, final boolean wideLines, final boolean depthBiasClamp, final float maxAnisotropy,
			final Set<TextureFormat> colorTargetFormats, final Set<TextureFormat> depthFormats, final Set<DepthResolve> depthResolves,
			final Set<Integer> sampleCounts) {
		this(backend, apiVersion, deviceName, framesInFlight, maxTextureSize, maxSamples, maxPushConstantBytes, maxUniformBlockBytes,
				uniformOffsetAlignment, maxSamplersPerStage, wireframe, wideLines, depthBiasClamp, maxAnisotropy, colorTargetFormats, depthFormats,
				depthResolves, sampleCounts, colorTargetFormats);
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
	 * @param colorTargetFormats formats usable as colour attachments, all of them blendable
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

	/** The formats that are not depth formats: what every filter reads linearly on GL and the null backend. */
	private static Set<TextureFormat> colourFormats() {
		final Set<TextureFormat> colour = EnumSet.noneOf(TextureFormat.class);
		for (final TextureFormat format : TextureFormat.values()) {
			if (!format.isDepth()) {
				colour.add(format);
			}
		}
		return colour;
	}

	/**
	 * Whether a blit between two formats with a filter works on this device.
	 * @param from the format read
	 * @param to the format written
	 * @param filter the filter of the scaling
	 * @return true when {@code from} blits, {@code to} is blitted to, and a LINEAR filter reads {@code from} linearly (depth: NEAREST
	 *         only, whatever the device says)
	 */
	public boolean supportsBlit(final TextureFormat from, final TextureFormat to, final Filter filter) {
		return this.blitSourceFormats.contains(from) && this.blitTargetFormats.contains(to)
				&& (filter != Filter.LINEAR || !from.isDepth() && this.linearFilterFormats.contains(from));
	}

	/**
	 * Whether the levels of a texture of this format can be made by {@code generateMipmaps} (each level is a LINEAR blit of the
	 * one before).
	 * @param format the format
	 * @return true when it blits from and to itself, filtered linearly (never a depth format)
	 */
	public boolean supportsMipmaps(final TextureFormat format) {
		return !format.isDepth() && this.supportsBlit(format, format, Filter.LINEAR);
	}

	/**
	 * Whether a blending pipeline may draw into a colour target of this format.
	 * @param format the format of the target
	 * @return true when the device blends into it ({@code blendableFormats})
	 */
	public boolean supportsBlend(final TextureFormat format) {
		return this.blendableFormats.contains(format);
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
