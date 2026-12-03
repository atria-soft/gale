package org.atriasoft.gale.render;

import java.util.Set;

/**
 * What a backend can do; a caller branches on these, never on the backend's name.
 * @param backend name of the backend ("gl", "vulkan", "null")
 * @param apiVersion version of the underlying API
 * @param deviceName name of the GPU
 * @param framesInFlight number of frames recorded while the GPU works (2)
 * @param maxTextureSize largest width or height
 * @param maxSamples largest sample count of a target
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
 */
public record DeviceCapabilities(String backend, String apiVersion, String deviceName, int framesInFlight,
		int maxTextureSize, int maxSamples, int maxPushConstantBytes, int maxUniformBlockBytes,
		int uniformOffsetAlignment, int maxSamplersPerStage, boolean wireframe, boolean wideLines, boolean depthBiasClamp,
		float maxAnisotropy, Set<TextureFormat> colorTargetFormats, Set<TextureFormat> depthFormats, Set<DepthResolve> depthResolves) {
	public DeviceCapabilities {
		if (!(maxAnisotropy >= 1f)) {
			throw new IllegalArgumentException("maxAnisotropy must be at least 1, got " + maxAnisotropy);
		}
		colorTargetFormats = Set.copyOf(colorTargetFormats);
		depthFormats = Set.copyOf(depthFormats);
		depthResolves = Set.copyOf(depthResolves);
	}
}
