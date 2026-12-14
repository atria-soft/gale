package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The validation of descriptions and uploads, common to every backend (GL, null, Vulkan call it before doing
 * anything). Wrong use of the API: IllegalArgumentException (bad value) or IllegalStateException (destroyed object).
 * Something the device cannot do: RenderException.
 */
public final class RenderRules {
	private RenderRules() {
	}

	/**
	 * Refuse a destroyed object.
	 * @param object the object
	 * @param what what it is used for, for the message
	 * @throws IllegalStateException when destroyLater was already called on it
	 */
	public static void requireAlive(final GpuObject object, final String what) {
		if (object == null) {
			throw new IllegalArgumentException(what + ": null object");
		}
		if (object.isDestroyed()) {
			throw new IllegalStateException(what + ": '" + object.label() + "' is destroyed");
		}
	}

	/**
	 * Refuse a destroyed object, the message of which is built only when it is refused (a draw checks many objects: no string is made
	 * for the ones that are alive). The message is the same as {@link #requireAlive(GpuObject, String)} given {@code what + number}.
	 * @param object the object
	 * @param what the start of what it is used for, for the message
	 * @param number the end of it
	 * @throws IllegalStateException when destroyLater was already called on it
	 */
	public static void requireAlive(final GpuObject object, final String what, final int number) {
		if (object == null || object.isDestroyed()) {
			requireAlive(object, what + number);
		}
	}

	/** The same, for the object of a binding of a set: the message is {@code describe(layout, slot)}. */
	private static void requireAlive(final GpuObject object, final SetLayout layout, final BindingLayout slot) {
		if (object == null || object.isDestroyed()) {
			requireAlive(object, describe(layout, slot));
		}
	}

	/**
	 * Check a buffer description and its initial data.
	 * @param caps limits of the device
	 * @param desc the description
	 * @param initialData the content, null for none
	 */
	public static void checkBuffer(final DeviceCapabilities caps, final BufferDesc desc, final MemorySegment initialData) {
		if (desc.update() == BufferUpdate.STATIC && initialData == null) {
			throw new IllegalArgumentException("buffer " + desc.label() + ": a STATIC buffer takes its whole content at creation");
		}
		if (initialData != null) {
			final long length = initialData.byteSize();
			if (desc.update() == BufferUpdate.STATIC ? length != desc.size() : length > desc.size()) {
				throw new IllegalArgumentException("buffer " + desc.label() + ": " + length + " bytes of data for a buffer of "
						+ desc.size());
			}
		}
	}

	/**
	 * Check a texture description against the limits and formats of the device.
	 * @param caps limits of the device
	 * @param desc the description
	 */
	public static void checkTexture(final DeviceCapabilities caps, final TextureDesc desc) {
		final String label = desc.label();
		switch (desc.kind()) {
		case TEXTURE_2D -> {
			if (desc.layers() != 1) {
				throw new IllegalArgumentException("texture " + label + ": a TEXTURE_2D has 1 layer, not " + desc.layers());
			}
		}
		case CUBE -> {
			if (desc.layers() != 6 || desc.width() != desc.height()) {
				throw new IllegalArgumentException("texture " + label + ": a CUBE is square and has 6 layers");
			}
		}
		case TEXTURE_2D_ARRAY -> {
		}
		}
		if (desc.width() > caps.maxTextureSize() || desc.height() > caps.maxTextureSize()) {
			throw new RenderException(label, "size " + desc.width() + "x" + desc.height() + " is above the limit "
					+ caps.maxTextureSize(), "");
		}
		if (desc.mipLevels() > TextureDesc.fullChain(desc.width(), desc.height())) {
			throw new IllegalArgumentException("texture " + label + ": " + desc.mipLevels() + " levels, the chain has "
					+ TextureDesc.fullChain(desc.width(), desc.height()));
		}
		final boolean color = desc.usage().contains(TextureUsage.COLOR_TARGET);
		final boolean depth = desc.usage().contains(TextureUsage.DEPTH_TARGET);
		if (color && depth) {
			throw new IllegalArgumentException("texture " + label + ": COLOR_TARGET and DEPTH_TARGET together");
		}
		if (color && desc.format().isDepth()) {
			throw new IllegalArgumentException("texture " + label + ": " + desc.format() + " is a depth format, not a colour target");
		}
		if (depth && !desc.format().isDepth()) {
			throw new IllegalArgumentException("texture " + label + ": " + desc.format() + " is not a depth format");
		}
		if (color && !caps.colorTargetFormats().contains(desc.format())) {
			throw new RenderException(label, desc.format() + " is not a colour target format of this device", "");
		}
		if (depth && !caps.depthFormats().contains(desc.format())) {
			throw new RenderException(label, desc.format() + " is not a depth format of this device", "");
		}
		if (desc.samples() > 1) {
			if (Integer.bitCount(desc.samples()) != 1) {
				throw new IllegalArgumentException("texture " + label + ": " + desc.samples() + " samples is not a power of two");
			}
			if (!color && !depth) {
				throw new IllegalArgumentException("texture " + label + ": a multisample texture is an attachment");
			}
			if (desc.usage().contains(TextureUsage.SAMPLED) || desc.usage().contains(TextureUsage.TRANSFER_DST)
					|| desc.kind() != TextureKind.TEXTURE_2D || desc.levelCount() != 1) {
				throw new IllegalArgumentException("texture " + label
						+ ": a multisample texture is a single 2D level, neither sampled nor a copy target (resolve it in a pass)");
			}
			if (!caps.supportsSamples(desc.samples())) {
				throw new RenderException(label, desc.samples() + " samples is not supported by this device (" + caps.backend() + " has the counts "
						+ caps.sampleCounts() + "; ask for DeviceCapabilities.closestSupportedSamples(" + desc.samples() + ") = "
						+ caps.closestSupportedSamples(desc.samples()) + ")", "");
			}
		}
	}

	/**
	 * Check a sampler against the device: the anisotropy is at most what the device filters (1 without anisotropic
	 * filtering); a caller asks for {@code min(wanted, caps.maxAnisotropy())}.
	 * @param caps the device
	 * @param desc the sampler
	 */
	public static void checkSampler(final DeviceCapabilities caps, final SamplerDesc desc) {
		Objects.requireNonNull(desc, "desc");
		if (desc.maxAnisotropy() > caps.maxAnisotropy()) {
			throw new IllegalArgumentException("sampler anisotropy " + desc.maxAnisotropy() + " is above the device limit " + caps.maxAnisotropy());
		}
	}

	/**
	 * Check a pipeline state: its program, the vertex inputs it reads and what the device supports.
	 * @param caps limits of the device
	 * @param state the state
	 */
	public static void checkPipeline(final DeviceCapabilities caps, final PipelineState state) {
		requireAlive(state.program(), "pipeline program");
		final RasterState raster = state.raster();
		if (!(raster.lineWidth() > 0f) || Float.isInfinite(raster.lineWidth())) {
			throw new IllegalArgumentException("line width must be above 0, got " + raster.lineWidth());
		}
		if (raster.lineWidth() != 1f && !caps.wideLines()) {
			throw new RenderException(state.program().label(), "line width " + raster.lineWidth() + " needs the wideLines capability", "");
		}
		if (raster.polygonMode() != PolygonMode.FILL && !caps.wireframe()) {
			throw new RenderException(state.program().label(), "polygon mode " + raster.polygonMode() + " needs the wireframe capability", "");
		}
		final DepthBias bias = raster.depthBias();
		if (!Float.isFinite(bias.constant()) || !Float.isFinite(bias.slope()) || !Float.isFinite(bias.clamp())) {
			throw new IllegalArgumentException("depth bias is not finite");
		}
		if (bias.clamp() != 0f && !caps.depthBiasClamp()) {
			throw new RenderException(state.program().label(), "depth bias clamp " + bias.clamp() + " needs the depthBiasClamp capability", "");
		}
		for (final VertexInput input : state.program().reflection().inputs()) {
			final VertexAttribute attribute = state.vertexLayout().attribute(input.location());
			if (attribute == null) {
				throw new IllegalArgumentException("program " + state.program().label() + " reads " + input.name() + " at location "
						+ input.location() + ": the vertex layout has no attribute there");
			}
			if (attribute.format().isInteger() != input.type().isInteger()) {
				throw new IllegalArgumentException("attribute at location " + input.location() + " is " + attribute.format()
						+ " but the shader reads " + input.type() + " (INT and UINT formats feed integer inputs only)");
			}
			if (attribute.format().isInteger() && attribute.format().isUnsigned() != input.type().isUnsigned()) {
				// Vulkan fails the creation of the pipeline: the base type of the attribute (SINT, UINT) must be the shader's
				throw new IllegalArgumentException("attribute at location " + input.location() + " is " + attribute.format() + ", "
						+ (attribute.format().isUnsigned() ? "unsigned" : "signed") + ", but the shader reads " + input.type() + ", "
						+ (input.type().isUnsigned() ? "unsigned" : "signed") + " (INT formats feed int and ivecN inputs, UINT feeds uint)");
			}
		}
	}

	/**
	 * Refuse a blending pipeline in a pass whose colour attachment the device cannot blend into (Vulkan: a format without
	 * FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND, whose pipeline creation is invalid; GL and the null backend blend into every colour
	 * target). A pipeline that does not blend is accepted anywhere.
	 * @param caps limits of the device
	 * @param blend the blending of the pipeline
	 * @param colors the formats of the colour attachments of the pass
	 * @param label what is checked, for the message (the pipeline or its program)
	 * @throws RenderException when the blending is enabled and a colour attachment is of a format the device does not blend into
	 */
	public static void checkBlendTarget(final DeviceCapabilities caps, final BlendState blend, final List<TextureFormat> colors, final String label) {
		if (!blend.enabled()) {
			return;
		}
		for (final TextureFormat color : colors) {
			if (!caps.supportsBlend(color)) {
				throw new RenderException(label, "blending into a " + color + " target, which this device (" + caps.backend()
						+ ") cannot blend into (DeviceCapabilities.supportsBlend): draw without blending (BlendState.OPAQUE) or into a target of another format "
						+ "among " + caps.blendableFormats(), "");
			}
		}
	}

	/**
	 * Check the bindings given for a set against its layout.
	 * @param caps limits of the device
	 * @param layout layout of the set
	 * @param bindings what fills it
	 */
	public static void checkResourceSet(final DeviceCapabilities caps, final SetLayout layout, final List<ResourceBinding> bindings) {
		final Set<Integer> given = new HashSet<>();
		for (final ResourceBinding binding : bindings) {
			if (!given.add(binding.binding())) {
				throw new IllegalArgumentException("set " + layout.set() + ": binding " + binding.binding() + " given twice");
			}
			if (layout.binding(binding.binding()) == null) {
				throw new IllegalArgumentException("set " + layout.set() + " has no binding " + binding.binding());
			}
		}
		for (final BindingLayout slot : layout.bindings()) {
			final ResourceBinding binding = find(bindings, slot.binding());
			if (binding == null) {
				throw new IllegalArgumentException("set " + layout.set() + ": binding " + slot.binding() + " (" + slot.name() + ") is missing");
			}
			switch (slot.kind()) {
			case TEXTURE -> checkTextures(caps, layout, slot, binding);
			case BUFFER_BLOCK -> checkBlock(caps, layout, slot, binding);
			case RING_BLOCK -> {
				if (!(binding instanceof ResourceBinding.Ring)) {
					throw new IllegalArgumentException(describe(layout, slot) + " is a RING_BLOCK: give a ResourceBinding.Ring");
				}
			}
			}
		}
	}

	private static ResourceBinding find(final List<ResourceBinding> bindings, final int number) {
		for (final ResourceBinding binding : bindings) {
			if (binding.binding() == number) {
				return binding;
			}
		}
		return null;
	}

	private static String describe(final SetLayout layout, final BindingLayout slot) {
		return "set " + layout.set() + " binding " + slot.binding() + " (" + slot.name() + ")";
	}

	private static void checkTextures(final DeviceCapabilities caps, final SetLayout layout, final BindingLayout slot,
			final ResourceBinding binding) {
		if (!(binding instanceof final ResourceBinding.Textures textures)) {
			throw new IllegalArgumentException(describe(layout, slot) + " is a TEXTURE binding: give ResourceBinding.Textures");
		}
		if (slot.count() > caps.maxSamplersPerStage()) {
			throw new RenderException(slot.name(), slot.count() + " textures, the device has " + caps.maxSamplersPerStage() + " per stage", "");
		}
		if (textures.textures().size() != slot.count()) {
			throw new IllegalArgumentException(describe(layout, slot) + " wants " + slot.count() + " textures, got "
					+ textures.textures().size());
		}
		final boolean compares = textures.sampler().desc().compare() != null;
		if (slot.shadow() != compares) {
			throw new IllegalArgumentException(describe(layout, slot) + (slot.shadow()
					? " is a shadow sampler: the sampler must compare (SamplerDesc.SHADOW)"
					: " is a plain sampler: a comparing sampler gives undefined results"));
		}
		for (final GpuTexture texture : textures.textures()) {
			requireAlive(texture, layout, slot);
			final TextureDesc desc = texture.desc();
			if (!desc.usage().contains(TextureUsage.SAMPLED)) {
				throw new IllegalArgumentException(describe(layout, slot) + ": texture '" + desc.label() + "' is not SAMPLED");
			}
			if (desc.kind() != slot.dimension()) {
				throw new IllegalArgumentException(describe(layout, slot) + " wants " + slot.dimension() + ", texture '"
						+ desc.label() + "' is " + desc.kind());
			}
			if (slot.shadow() && !desc.format().isDepth()) {
				throw new IllegalArgumentException(describe(layout, slot) + " is a shadow sampler, texture '" + desc.label()
						+ "' has the colour format " + desc.format());
			}
		}
	}

	private static void checkBlock(final DeviceCapabilities caps, final SetLayout layout, final BindingLayout slot,
			final ResourceBinding binding) {
		if (!(binding instanceof final ResourceBinding.Block block)) {
			throw new IllegalArgumentException(describe(layout, slot) + " is a BUFFER_BLOCK: give ResourceBinding.Block");
		}
		requireAlive(block.buffer(), layout, slot);
		if (slot.block().size() > caps.maxUniformBlockBytes()) {
			throw new RenderException(slot.name(), "a uniform block of " + slot.block().size() + " bytes, the device binds at most "
					+ caps.maxUniformBlockBytes(), "");
		}
		final BufferDesc desc = block.buffer().desc();
		if (!desc.usage().contains(BufferUsage.UNIFORM)) {
			throw new IllegalArgumentException(describe(layout, slot) + ": buffer '" + desc.label() + "' is not UNIFORM");
		}
		if (block.offset() < 0 || block.offset() % caps.uniformOffsetAlignment() != 0) {
			throw new IllegalArgumentException(describe(layout, slot) + ": offset " + block.offset() + " is not a multiple of "
					+ caps.uniformOffsetAlignment());
		}
		if (block.offset() + slot.block().size() > desc.size()) {
			throw new IllegalArgumentException(describe(layout, slot) + ": the block (" + slot.block().size() + " bytes at "
					+ block.offset() + ") goes past the buffer (" + desc.size() + ")");
		}
	}

	/**
	 * Check an upload to a buffer, and record it for the once-per-frame rule.
	 * @param tracker the upload rule of the device
	 * @param target the buffer
	 * @param offset byte offset
	 * @param data the content
	 * @return true when a copy of the frame read or wrote some of the bytes (see {@link UploadTracker#onUpload(GpuBuffer, long, long)}):
	 *         the upload must take effect at its place among the commands of the frame
	 */
	public static boolean checkBufferUpload(final UploadTracker tracker, final GpuBuffer target, final long offset, final MemorySegment data) {
		requireAlive(target, "upload");
		if (data == null) {
			throw new IllegalArgumentException("upload: no data");
		}
		final BufferDesc desc = target.desc();
		if (desc.update() != BufferUpdate.DYNAMIC) {
			throw new IllegalArgumentException("upload: buffer '" + desc.label() + "' is STATIC, its content is given at creation");
		}
		if (offset < 0 || offset + data.byteSize() > desc.size()) {
			throw new IllegalArgumentException("upload: " + data.byteSize() + " bytes at " + offset + " go past buffer '" + desc.label()
					+ "' (" + desc.size() + ")");
		}
		return tracker.onUpload(target, offset, data.byteSize());
	}

	/**
	 * Refuse a resource set whose textures or buffers are destroyed (a set is not destroyed with them: the owner of a
	 * resized target remakes its sets, see {@link RenderTarget#generation()}).
	 * @param resources the set
	 * @param what what it is used for, for the message
	 * @throws IllegalStateException when a texture or buffer the set holds was sent to destroyLater
	 */
	public static void requireMembersAlive(final ResourceSet resources, final String what) {
		checkMembersAlive(resources, what, -1);
	}

	/**
	 * The same, the {@code what} of the message being {@code what + set} (a draw tells which set), made only when something is refused.
	 * @param resources the set
	 * @param what the start of what it is used for, for the message
	 * @param set the end of it, not negative
	 * @throws IllegalStateException when a texture or buffer the set holds was sent to destroyLater
	 */
	public static void requireMembersAlive(final ResourceSet resources, final String what, final int set) {
		checkMembersAlive(resources, what, set);
	}

	/** {@code set} is the end of {@code what} in the message, or negative for none. */
	private static void checkMembersAlive(final ResourceSet resources, final String what, final int set) {
		for (final ResourceBinding binding : resources.bindings()) {
			switch (binding) {
			case final ResourceBinding.Textures textures -> {
				for (final GpuTexture texture : textures.textures()) {
					if (texture == null || texture.isDestroyed()) {
						requireAlive(texture, memberWhat(what, set, binding));
					}
				}
			}
			case final ResourceBinding.Block block -> {
				if (block.buffer() == null || block.buffer().isDestroyed()) {
					requireAlive(block.buffer(), memberWhat(what, set, binding));
				}
			}
			case final ResourceBinding.Ring ring -> {
			}
			}
		}
	}

	private static String memberWhat(final String what, final int set, final ResourceBinding binding) {
		return (set < 0 ? what : what + set) + " binding " + binding.binding();
	}

	/**
	 * Check an upload to a texture, and record it for the once-per-frame rule.
	 * @param tracker the upload rule of the device
	 * @param target the texture
	 * @param region the region
	 * @param pixels the pixels, tightly packed
	 * @return true when a copy, a blit or a mip chain of the frame read or wrote some of the texels (see
	 *         {@link UploadTracker#onUpload(GpuTexture, TextureRegion)}): the upload must take effect at its place among the commands of the frame
	 */
	public static boolean checkTextureUpload(final UploadTracker tracker, final GpuTexture target, final TextureRegion region,
			final MemorySegment pixels) {
		requireAlive(target, "upload");
		if (pixels == null) {
			throw new IllegalArgumentException("upload: no pixels");
		}
		final TextureDesc desc = target.desc();
		if (!desc.usage().contains(TextureUsage.TRANSFER_DST)) {
			throw new IllegalArgumentException("upload: texture '" + desc.label() + "' is not TRANSFER_DST");
		}
		if (desc.format().isDepth() || desc.samples() > 1) {
			throw new IllegalArgumentException("upload: texture '" + desc.label() + "' is a depth or multisample texture");
		}
		checkRegion(desc, region.mipLevel(), region.layer(), region.x(), region.y(), region.width(), region.height(), "upload");
		final long expected = (long) region.width() * region.height() * desc.format().bytesPerPixel();
		if (pixels.byteSize() != expected) {
			throw new IllegalArgumentException("upload: " + pixels.byteSize() + " bytes for " + region.width() + "x" + region.height()
					+ " " + desc.format() + " (" + expected + " expected, rows tightly packed)");
		}
		return tracker.onUpload(target, region);
	}

	/**
	 * Check a rectangle of a texture level and layer.
	 * @param desc the texture
	 * @param mipLevel the level
	 * @param layer the layer
	 * @param x left edge
	 * @param y first row
	 * @param width width
	 * @param height height
	 * @param operation name of the call, for the message
	 */
	static void checkRegion(final TextureDesc desc, final int mipLevel, final int layer, final int x, final int y, final int width,
			final int height, final String operation) {
		if (mipLevel < 0 || mipLevel >= desc.levelCount()) {
			throw new IllegalArgumentException(operation + ": level " + mipLevel + " of '" + desc.label() + "' (" + desc.levelCount()
					+ " levels)");
		}
		if (layer < 0 || layer >= desc.layers()) {
			throw new IllegalArgumentException(operation + ": layer " + layer + " of '" + desc.label() + "' (" + desc.layers() + " layers)");
		}
		if (width <= 0 || height <= 0 || !new PixelRect(x, y, width, height).fitsIn(desc.levelWidth(mipLevel), desc.levelHeight(mipLevel))) {
			throw new IllegalArgumentException(operation + ": rectangle " + x + "," + y + " " + width + "x" + height + " is outside level "
					+ mipLevel + " of '" + desc.label() + "' (" + desc.levelWidth(mipLevel) + "x" + desc.levelHeight(mipLevel) + ")");
		}
	}
}
