package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;

/**
 * The validation of one pass, common to every backend: made by {@link FrameRules#beginPass}, a backend calls the
 * method of each encoder command before doing it. It keeps what is bound, and checks the whole state at each draw
 * (pipeline, sets, push constants, vertex and index buffers, sampled attachments).
 */
public final class PassRules {
	/** Vertex buffer bindings of a pass (the minimum of GL and Vulkan is 16). */
	public static final int VERTEX_BINDINGS = 16;

	private record BoundIndex(GpuBuffer buffer, long offset, IndexType type) {
	}

	private final FrameRules frame;
	private final RenderPassDesc desc;
	private final int width;
	private final int height;
	private final PixelRect area;
	private final Set<GpuTexture> attachments = Collections.newSetFromMap(new IdentityHashMap<>());
	private final ResourceSet[] sets = new ResourceSet[SetLayout.SET_COUNT];
	private final UniformData[] ringData = new UniformData[SetLayout.SET_COUNT];
	private final GpuBuffer[] vertexBuffers = new GpuBuffer[PassRules.VERTEX_BINDINGS];
	private final long[] vertexOffsets = new long[PassRules.VERTEX_BINDINGS];
	/** The set layouts last found compatible, per set: the program's and the bound one (compared by identity first). */
	private final SetLayout[] verifiedExpected = new SetLayout[SetLayout.SET_COUNT];
	private final SetLayout[] verifiedBound = new SetLayout[SetLayout.SET_COUNT];
	/** The Draw block layouts last found to match, as the set layouts above: the program's block and the given one. */
	private BlockLayout verifiedDrawExpected;
	private BlockLayout verifiedDrawBlock;
	/**
	 * True while nothing a draw reads was bound since a draw of the pass was accepted: the pipeline, the vertex and index buffers, the sets
	 * and the Draw block are what they were, so what that draw found compatible, not attached and noted for the once-per-frame rule still
	 * holds (what can change between two draws, such as an object destroyed, is checked again).
	 */
	private boolean drawStateKnown;
	/** True once the index buffer of the bound index was noted for the once-per-frame rule since the last bind (a draw without index does not note it). */
	private boolean indexNoted;
	private BoundIndex index;
	private UniformData drawBlock;
	private UniformData pushData;
	private long pushSentVersion;
	private Pipeline pipeline;
	private boolean closed;
	private Runnable closer;

	PassRules(final FrameRules frame, final RenderPassDesc desc) {
		this.frame = frame;
		this.desc = desc;
		final int[] size = checkAttachments(frame.caps(), desc, this.attachments);
		this.width = size[0];
		this.height = size[1];
		this.area = desc.area() != null ? desc.area() : new PixelRect(0, 0, size[0], size[1]);
	}

	/**
	 * Name of the pass.
	 * @return the label
	 */
	public String label() {
		return this.desc.label();
	}

	/**
	 * Width of the attachments.
	 * @return pixels
	 */
	public int width() {
		return this.width;
	}

	/**
	 * Height of the attachments.
	 * @return pixels
	 */
	public int height() {
		return this.height;
	}

	/**
	 * The area of the pass: where it draws, clears and scissors (its description's area, the whole attachments otherwise).
	 * @return the area, bottom-left origin
	 */
	public PixelRect area() {
		return this.area;
	}

	private static int[] checkAttachments(final DeviceCapabilities caps, final RenderPassDesc desc, final Set<GpuTexture> textures) {
		final String pass = "beginPass '" + desc.label() + "'";
		if (desc.colors().isEmpty() && desc.depth() == null) {
			throw new IllegalArgumentException(pass + ": no attachment");
		}
		if (desc.colors().size() > FrameRules.MAX_COLOR_ATTACHMENTS) {
			throw new IllegalArgumentException(pass + ": " + desc.colors().size() + " colour attachments, at most "
					+ FrameRules.MAX_COLOR_ATTACHMENTS);
		}
		final List<TextureView> seen = new ArrayList<>();
		checkWindowMix(desc, pass);
		int width = -1;
		int height = -1;
		int samples = -1;
		for (final ColorAttachment color : desc.colors()) {
			final TextureDesc texture = checkView(color.view(), TextureUsage.COLOR_TARGET, false, pass + " colour", seen, textures);
			if (color.load() == LoadOp.CLEAR && color.clearColor() == null) {
				throw new IllegalArgumentException(pass + ": LoadOp.CLEAR without clearColor");
			}
			if (width < 0) {
				width = color.view().width();
				height = color.view().height();
				samples = texture.samples();
			}
			checkSameShape(pass, color.view(), texture, width, height, samples);
			checkResolve(pass, color.view(), texture, color.resolveTo(), TextureUsage.COLOR_TARGET, seen, textures);
		}
		final DepthAttachment depth = desc.depth();
		if (depth != null) {
			final TextureDesc texture = checkView(depth.view(), TextureUsage.DEPTH_TARGET, true, pass + " depth", seen, textures);
			if (depth.load() == LoadOp.CLEAR && !(depth.clearDepth() >= 0f && depth.clearDepth() <= 1f)) {
				throw new IllegalArgumentException(pass + ": clearDepth " + depth.clearDepth() + " is not in [0, 1]");
			}
			if (width < 0) {
				width = depth.view().width();
				height = depth.view().height();
				samples = texture.samples();
			}
			checkSameShape(pass, depth.view(), texture, width, height, samples);
			checkResolve(pass, depth.view(), texture, depth.resolveTo(), TextureUsage.DEPTH_TARGET, seen, textures);
			if (depth.resolveTo() != null) {
				if (depth.resolveMode() == null) {
					throw new IllegalArgumentException(pass + ": a depth resolve needs a resolveMode");
				}
				if (!caps.depthResolves().contains(depth.resolveMode())) {
					throw new RenderException(desc.label(), "depth resolve mode " + depth.resolveMode() + " is not supported by this device", "");
				}
			}
		}
		final PixelRect area = desc.area();
		if (area != null && !area.fitsIn(width, height)) {
			throw new IllegalArgumentException(pass + ": area " + area + " is outside the attachments (" + width + "x" + height + ")");
		}
		return new int[] { width, height };
	}

	/** A pass draws into the window (or a target the device does not own) or into textures of the device, never both. */
	private static void checkWindowMix(final RenderPassDesc desc, final String pass) {
		int window = 0;
		int owned = 0;
		for (final ColorAttachment color : desc.colors()) {
			for (final TextureView view : new TextureView[] { color.view(), color.resolveTo() }) {
				if (view != null) {
					if (view.texture().isWindow()) {
						window++;
					} else {
						owned++;
					}
				}
			}
		}
		final DepthAttachment depth = desc.depth();
		if (depth != null) {
			for (final TextureView view : new TextureView[] { depth.view(), depth.resolveTo() }) {
				if (view != null) {
					if (view.texture().isWindow()) {
						window++;
					} else {
						owned++;
					}
				}
			}
		}
		if (window > 0 && owned > 0) {
			throw new IllegalArgumentException(pass + ": the window views and textures of the device are not attached to the same pass");
		}
	}

	private static TextureDesc checkView(final TextureView view, final TextureUsage usage, final boolean depth, final String what,
			final List<TextureView> seen, final Set<GpuTexture> textures) {
		RenderRules.requireAlive(view.texture(), what);
		final TextureDesc texture = view.texture().desc();
		if (!texture.usage().contains(usage)) {
			throw new IllegalArgumentException(what + ": texture '" + texture.label() + "' is not " + usage);
		}
		if (texture.format().isDepth() != depth) {
			throw new IllegalArgumentException(what + ": texture '" + texture.label() + "' has the " + (depth ? "colour" : "depth")
					+ " format " + texture.format());
		}
		if (view.mipLevel() < 0 || view.mipLevel() >= texture.levelCount() || view.layer() < 0 || view.layer() >= texture.layers()) {
			throw new IllegalArgumentException(what + ": level " + view.mipLevel() + " layer " + view.layer() + " is not in '"
					+ texture.label() + "'");
		}
		if (seen.contains(view)) {
			throw new IllegalArgumentException(what + ": the view of '" + texture.label() + "' is attached twice");
		}
		seen.add(view);
		textures.add(view.texture());
		return texture;
	}

	private static void checkSameShape(final String pass, final TextureView view, final TextureDesc texture, final int width,
			final int height, final int samples) {
		if (view.width() != width || view.height() != height || texture.samples() != samples) {
			throw new IllegalArgumentException(pass + ": attachment '" + texture.label() + "' is " + view.width() + "x" + view.height()
					+ " with " + texture.samples() + " samples, the others are " + width + "x" + height + " with " + samples);
		}
	}

	private static void checkResolve(final String pass, final TextureView view, final TextureDesc texture, final TextureView resolve,
			final TextureUsage usage, final List<TextureView> seen, final Set<GpuTexture> textures) {
		if (resolve == null) {
			return;
		}
		if (texture.samples() == 1) {
			throw new IllegalArgumentException(pass + ": '" + texture.label() + "' is single sample, there is nothing to resolve");
		}
		final TextureDesc target = checkView(resolve, usage, usage == TextureUsage.DEPTH_TARGET, pass + " resolve", seen, textures);
		if (target.samples() != 1 || target.format() != texture.format() || resolve.width() != view.width()
				|| resolve.height() != view.height()) {
			throw new IllegalArgumentException(pass + ": resolve target '" + target.label() + "' must be single sample, " + texture.format()
					+ " " + view.width() + "x" + view.height());
		}
	}

	private void requireOpen(final String operation) {
		this.frame.requireOpen(operation);
		if (this.closed) {
			throw new IllegalStateException(operation + ": pass '" + this.desc.label() + "' is closed");
		}
	}

	void abandon() {
		this.closed = true;
	}

	/**
	 * Tell what the backend does to close this pass (store, resolve, give the state back): an interruption runs it, as a call of close
	 * on the encoder would. Without one, the interruption only ends the pass in the rules (the null backend).
	 * @param backendClose the close of the backend's pass, which calls {@link #end()}
	 */
	public void setCloser(final Runnable backendClose) {
		this.closer = backendClose;
	}

	/**
	 * Tell if another pass or a copy ends this pass by itself ({@link RenderPassDesc#onInterrupt()}).
	 * @return true for an interruptible pass
	 */
	boolean interruptible() {
		return this.desc.interruptible();
	}

	/**
	 * End the pass because a foreign pass, a copy, an upload that follows a copy or a debug group is asked: the backend closes it,
	 * then its owner is told. Nothing is lost when one of the two throws: the pass is ended whatever happens, the owner is told
	 * even when the backend's close failed, and when both throw the exception of the owner is attached to the first as suppressed.
	 * While the owner is told, the frame refuses a pass ({@link FrameRules#beginPass}): the owner reopens its pass at its next draw.
	 */
	void interrupt() {
		if (this.closed) {
			return;
		}
		Throwable failure = null;
		try {
			if (this.closer != null) {
				this.closer.run();
			}
		} catch (final RuntimeException | Error e) {
			failure = e;
		}
		try {
			end();
		} catch (final RuntimeException | Error e) {
			failure = PassRules.keep(failure, e);
		}
		this.frame.interruptNotifying(this);
		try {
			this.desc.onInterrupt().run();
		} catch (final RuntimeException | Error e) {
			failure = PassRules.keep(failure, e);
		} finally {
			this.frame.interruptNotified();
		}
		if (failure instanceof final RuntimeException runtime) {
			throw runtime;
		}
		if (failure instanceof final Error error) {
			throw error;
		}
	}

	/** The first failure is the one thrown; a later one is attached to it. */
	private static Throwable keep(final Throwable first, final Throwable later) {
		if (first == null) {
			return later;
		}
		first.addSuppressed(later);
		return first;
	}

	/**
	 * Tell whether the pass has ended (closed by its owner, or interrupted).
	 * @return true once ended
	 */
	public boolean isClosed() {
		return this.closed;
	}

	/**
	 * End the pass. Closing twice does nothing.
	 * @return true when the pass was open (the backend stores and resolves), false when it was already closed
	 */
	public boolean end() {
		this.frame.requireOpen("RenderPassEncoder.close");
		if (this.closed) {
			return false;
		}
		this.closed = true;
		this.frame.passEnded(this);
		return true;
	}

	/**
	 * Check a pipeline change. What the new pipeline's layout cannot use as it is (a set of another layout, the Draw
	 * block, push constants of another layout) is unbound, as a GL or Vulkan binding is disturbed by a pipeline of
	 * another layout: the caller binds it again before drawing, and the draw reports what is missing.
	 * @param newPipeline the pipeline
	 */
	public void setPipeline(final Pipeline newPipeline) {
		requireOpen("setPipeline");
		RenderRules.requireAlive(newPipeline, "setPipeline");
		final PipelineState state = newPipeline.state();
		RenderRules.requireAlive(state.program(), "setPipeline program");
		if (this.pipeline == newPipeline) {
			// the same pipeline again (a draw loop sets it for each object): what is bound was found compatible with it when it was
			// bound, or by the first setPipeline, and the blending against the targets of the pass was checked by that one
			return;
		}
		this.pushSentVersion = -1;
		this.drawStateKnown = false;
		this.indexNoted = false;
		if (state.blend().enabled()) {
			checkBlendTargets(newPipeline);
		}
		this.pipeline = newPipeline;
		final ProgramReflection reflection = state.program().reflection();
		for (int set = 0; set < this.sets.length; set++) {
			final SetLayout expected = reflection.set(set);
			if (this.sets[set] != null && expected != null && !compatible(set, expected, this.sets[set].layout())) {
				this.sets[set] = null;
				this.ringData[set] = null;
			}
		}
		if (this.drawBlock != null) {
			final SetLayout expected = reflection.set(2);
			if (expected != null && (!expected.hasRingBlock() || !drawBlockMatches(expected.binding(0).block(), this.drawBlock.layout()))) {
				this.drawBlock = null;
				this.ringData[2] = null;
			}
		}
		if (this.pushData != null && this.pushData.layout() != reflection.pushConstants()
				&& !this.pushData.layout().equals(reflection.pushConstants())) {
			this.pushData = null;
		}
	}

	/** The blending of a pipeline against the colour attachments of the pass; the list of formats is made only for the refusal. */
	private void checkBlendTargets(final Pipeline newPipeline) {
		final DeviceCapabilities caps = this.frame.caps();
		for (final ColorAttachment color : this.desc.colors()) {
			if (!caps.supportsBlend(color.view().texture().desc().format())) {
				final List<TextureFormat> colors = new ArrayList<>();
				for (final ColorAttachment other : this.desc.colors()) {
					colors.add(other.view().texture().desc().format());
				}
				RenderRules.checkBlendTarget(caps, newPipeline.state().blend(), colors, "pipeline '" + newPipeline.label() + "'");
			}
		}
	}

	/** Whether the layout bound to a set is the program's, the pair compared deep once. */
	private boolean compatible(final int set, final SetLayout expected, final SetLayout bound) {
		if (expected == bound || this.verifiedExpected[set] == expected && this.verifiedBound[set] == bound) {
			return true;
		}
		if (!expected.equals(bound)) {
			return false;
		}
		this.verifiedExpected[set] = expected;
		this.verifiedBound[set] = bound;
		return true;
	}

	/** Whether the block given for the Draw block is the program's, the pair compared deep once. */
	private boolean drawBlockMatches(final BlockLayout expected, final BlockLayout given) {
		if (expected == given || this.verifiedDrawExpected == expected && this.verifiedDrawBlock == given) {
			return true;
		}
		if (!expected.equals(given)) {
			return false;
		}
		this.verifiedDrawExpected = expected;
		this.verifiedDrawBlock = given;
		return true;
	}

	/**
	 * Check a vertex buffer binding.
	 * @param binding slot of the vertex layout
	 * @param buffer the buffer
	 * @param offset byte offset
	 */
	public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
		requireOpen("setVertexBuffer");
		RenderRules.requireAlive(buffer, "setVertexBuffer");
		if (!buffer.desc().usage().contains(BufferUsage.VERTEX)) {
			throw new IllegalArgumentException("setVertexBuffer: '" + buffer.label() + "' is not VERTEX");
		}
		bindVertex(binding, buffer, offset);
	}

	/**
	 * Check a vertex buffer binding from the ring.
	 * @param binding slot of the vertex layout
	 * @param slice the slice
	 */
	public void setVertexBuffer(final int binding, final TransientSlice slice) {
		requireOpen("setVertexBuffer");
		this.frame.checkSlice(slice, BufferUsage.VERTEX);
		bindVertex(binding, slice.buffer(), slice.offset());
	}

	private void bindVertex(final int binding, final GpuBuffer buffer, final long offset) {
		if (binding < 0 || binding >= PassRules.VERTEX_BINDINGS) {
			throw new IllegalArgumentException("vertex binding " + binding + " is not in [0, " + (PassRules.VERTEX_BINDINGS - 1) + "]");
		}
		if (offset < 0 || offset > buffer.desc().size()) {
			throw new IllegalArgumentException("vertex buffer offset " + offset + " is outside '" + buffer.label() + "'");
		}
		this.vertexBuffers[binding] = buffer;
		this.vertexOffsets[binding] = offset;
		this.drawStateKnown = false;
		this.indexNoted = false;
	}

	/**
	 * Check an index buffer binding.
	 * @param buffer the buffer
	 * @param offset byte offset
	 * @param type index width
	 */
	public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
		requireOpen("setIndexBuffer");
		RenderRules.requireAlive(buffer, "setIndexBuffer");
		if (!buffer.desc().usage().contains(BufferUsage.INDEX)) {
			throw new IllegalArgumentException("setIndexBuffer: '" + buffer.label() + "' is not INDEX");
		}
		bindIndex(buffer, offset, type);
	}

	/**
	 * Check an index buffer binding from the ring.
	 * @param slice the slice
	 * @param type index width
	 */
	public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
		requireOpen("setIndexBuffer");
		this.frame.checkSlice(slice, BufferUsage.INDEX);
		bindIndex(slice.buffer(), slice.offset(), type);
	}

	private void bindIndex(final GpuBuffer buffer, final long offset, final IndexType type) {
		Objects.requireNonNull(type, "type");
		if (offset < 0 || offset > buffer.desc().size() || offset % type.size() != 0) {
			throw new IllegalArgumentException("index buffer offset " + offset + " must be inside '" + buffer.label()
					+ "' and a multiple of " + type.size());
		}
		this.index = new BoundIndex(buffer, offset, type);
		this.drawStateKnown = false;
		this.indexNoted = false;
	}

	/**
	 * Check the binding of a set that has no ring block (material, textures).
	 * @param set set index
	 * @param resources the set
	 */
	public void bindSet(final int set, final ResourceSet resources) {
		bind(set, resources, null);
	}

	/**
	 * Check the binding of a set with a ring block (View, Draw). The values are read when a draw needs them
	 * ({@link #forEachRingBlock}), not now: a change made after the bind and before the draw is drawn.
	 * @param set set index
	 * @param resources the set
	 * @param ringBlock the values of the ring block (binding 0), not null
	 */
	public void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock) {
		if (ringBlock == null) {
			throw new IllegalArgumentException("bindSet: no data given for set " + set + ", bindSet(set, resources) is for a set without a RING_BLOCK");
		}
		bind(set, resources, ringBlock);
	}

	private void bind(final int set, final ResourceSet resources, final UniformData ringBlock) {
		requireOpen("bindSet");
		if (set < 0 || set >= SetLayout.SET_COUNT) {
			throw new IllegalArgumentException("bindSet: set " + set + " is not in [0, " + (SetLayout.SET_COUNT - 1) + "]");
		}
		RenderRules.requireAlive(resources, "bindSet");
		RenderRules.requireMembersAlive(resources, "bindSet");
		final SetLayout layout = resources.layout();
		if (layout.set() != set) {
			throw new IllegalArgumentException("bindSet: the resources were made for set " + layout.set() + ", not set " + set);
		}
		if (layout.hasRingBlock()) {
			if (ringBlock == null) {
				throw new IllegalArgumentException("bindSet: set " + set + " has a RING_BLOCK, use bindSet(set, resources, data)");
			}
			final BlockLayout block = layout.binding(0).block();
			if (ringBlock.setIndex() != set || ringBlock.bindingIndex() != 0 || !ringBlock.layout().equals(block)) {
				throw new IllegalArgumentException("bindSet: the data is the block '" + ringBlock.layout().name() + "' of set "
						+ ringBlock.setIndex() + ", set " + set + " wants '" + block.name() + "'");
			}
		} else if (ringBlock != null) {
			throw new IllegalArgumentException("bindSet: set " + set + " has no RING_BLOCK to give data to");
		}
		checkNotAttached(resources);
		checkCompatible(set, layout);
		this.sets[set] = resources;
		this.ringData[set] = ringBlock;
		this.drawStateKnown = false;
		this.indexNoted = false;
		if (set == 2) {
			this.drawBlock = null;
		}
	}

	/**
	 * Check the Draw block shortcut.
	 * @param block the values of the Draw block (set 2, binding 0)
	 */
	public void setDrawUniforms(final UniformData block) {
		requireOpen("setDrawUniforms");
		Objects.requireNonNull(block, "block");
		if (block.setIndex() != 2 || block.bindingIndex() != 0) {
			throw new IllegalArgumentException("setDrawUniforms: the data is for set " + block.setIndex() + " binding "
					+ block.bindingIndex() + ", the Draw block is set 2 binding 0");
		}
		checkDrawBlock(block);
		this.drawBlock = block;
		this.drawStateKnown = false;
		this.indexNoted = false;
		this.sets[2] = null;
		this.ringData[2] = block;
	}

	private void checkDrawBlock(final UniformData block) {
		if (this.pipeline == null) {
			return;
		}
		final SetLayout layout = this.pipeline.state().program().reflection().set(2);
		if (layout == null) {
			return;
		}
		checkDrawAlone(layout);
		if (!layout.binding(0).block().equals(block.layout())) {
			throw new IllegalArgumentException("setDrawUniforms: '" + block.layout().name() + "' is not the Draw block of program '"
					+ this.pipeline.state().program().label() + "'");
		}
	}

	/** The Draw block shortcut serves a set 2 that holds its ring block alone: any other set 2 needs a ResourceSet (bindSet). */
	private void checkDrawAlone(final SetLayout layout) {
		if (layout.bindings().size() != 1 || !layout.hasRingBlock()) {
			throw new IllegalArgumentException("setDrawUniforms: set 2 of program '" + this.pipeline.state().program().label()
					+ "' holds more than its Draw block (" + layout.bindings().size()
					+ " bindings): bind a ResourceSet made for it with bindSet(2, set, data)");
		}
	}

	private void checkCompatible(final int set, final SetLayout bound) {
		if (this.pipeline == null) {
			return;
		}
		final SetLayout expected = this.pipeline.state().program().reflection().set(set);
		// a pair compared already is not compared deep again (decision for R2.4)
		if (expected != null && !compatible(set, expected, bound)) {
			throw new IllegalArgumentException("set " + set + " has a layout that does not match program '"
					+ this.pipeline.state().program().label() + "'");
		}
	}

	private void checkNotAttached(final ResourceSet resources) {
		for (final ResourceBinding binding : resources.bindings()) {
			if (binding instanceof final ResourceBinding.Textures textures) {
				for (final GpuTexture texture : textures.textures()) {
					if (this.attachments.contains(texture)) {
						throw new IllegalStateException("texture '" + texture.label() + "' is sampled and attached to pass '"
								+ this.desc.label() + "'");
					}
				}
			}
		}
	}

	/**
	 * Check the push constants.
	 * @param values the values
	 */
	public void pushConstants(final UniformData values) {
		requireOpen("pushConstants");
		Objects.requireNonNull(values, "values");
		if (values.setIndex() != UniformRef.PUSH_CONSTANTS) {
			throw new IllegalArgumentException("pushConstants: the data is a block of set " + values.setIndex()
					+ ", not push constants (UniformData.forPushConstants)");
		}
		final int size = values.layout().size();
		if (size > this.frame.caps().maxPushConstantBytes()) {
			throw new IllegalArgumentException("pushConstants: " + size + " bytes, the limit is " + this.frame.caps().maxPushConstantBytes());
		}
		checkPush(values.layout());
		this.pushData = values;
		this.pushSentVersion = -1;
	}

	/**
	 * The push constants a backend sends before the draw it is about to make: the values bound by pushConstants as they
	 * are now, once per change (a draw after a draw with no change gets null, the constants are still in place).
	 * @return the values to send, null when the draw already has them
	 */
	public UniformData takePendingPushConstants() {
		if (this.pushData == null || this.pushSentVersion == this.pushData.version()) {
			return null;
		}
		this.pushSentVersion = this.pushData.version();
		return this.pushData;
	}

	/**
	 * Give the values of every block of the sets the current pipeline uses (bindSet data, Draw block), as they are now:
	 * the backend copies each to the ring (see {@link RingBlockCache}) before a draw, so a block changed after its bind
	 * is drawn with its new values. Call it after {@link #draw} or {@link #drawIndexed} accepted the draw.
	 * @param consumer takes the values of one block
	 */
	public void forEachRingBlock(final Consumer<UniformData> consumer) {
		final ProgramReflection reflection = this.pipeline.state().program().reflection();
		for (int set = 0; set < this.ringData.length; set++) {
			if (this.ringData[set] != null && reflection.set(set) != null) {
				consumer.accept(this.ringData[set]);
			}
		}
	}

	private void checkPush(final BlockLayout layout) {
		if (this.pipeline == null) {
			return;
		}
		final BlockLayout expected = this.pipeline.state().program().reflection().pushConstants();
		if (!layout.equals(expected)) {
			throw new IllegalArgumentException("the push constants '" + layout.name() + "' do not match program '"
					+ this.pipeline.state().program().label() + "' ("
					+ (expected == null ? "it has none" : "it wants '" + expected.name() + "' of " + expected.size() + " bytes") + ")");
		}
	}

	/**
	 * Check a viewport.
	 * @param rect the rectangle
	 */
	public void setViewport(final PixelRect rect) {
		requireOpen("setViewport");
		checkRect(rect, "setViewport");
		if (rect.width() == 0 || rect.height() == 0) {
			// Vulkan refuses a viewport of width 0 (and a height of 0 without maintenance1): nothing would be drawn anyway
			throw new IllegalArgumentException("setViewport: empty viewport " + rect);
		}
	}

	/**
	 * Check a scissor.
	 * @param rect the rectangle
	 */
	public void setScissor(final PixelRect rect) {
		requireOpen("setScissor");
		checkRect(rect, "setScissor");
		checkInArea(rect, "setScissor");
	}

	private static void checkRect(final PixelRect rect, final String operation) {
		Objects.requireNonNull(rect, "rect");
		if (rect.width() < 0 || rect.height() < 0) {
			throw new IllegalArgumentException(operation + ": negative size " + rect);
		}
	}

	/**
	 * Check a blend constant change.
	 */
	public void setBlendConstant() {
		requireOpen("setBlendConstant");
	}

	/**
	 * Check a rectangle clear of a colour attachment.
	 * @param rect the rectangle
	 * @param attachment index of the attachment
	 * @param color the colour
	 */
	public void clearColor(final PixelRect rect, final int attachment, final Color color) {
		requireOpen("clearColor");
		FrameRules.requireColor(color);
		if (attachment < 0 || attachment >= this.desc.colors().size()) {
			throw new IllegalArgumentException("clearColor: attachment " + attachment + ", the pass has " + this.desc.colors().size());
		}
		checkClearRect(rect, "clearColor");
	}

	/**
	 * Check a rectangle clear of the depth attachment.
	 * @param rect the rectangle
	 * @param depth the value
	 */
	public void clearDepth(final PixelRect rect, final float depth) {
		requireOpen("clearDepth");
		if (this.desc.depth() == null) {
			throw new IllegalArgumentException("clearDepth: pass '" + this.desc.label() + "' has no depth attachment");
		}
		if (!(depth >= 0f && depth <= 1f)) {
			throw new IllegalArgumentException("clearDepth: " + depth + " is not in [0, 1]");
		}
		checkClearRect(rect, "clearDepth");
	}

	private void checkClearRect(final PixelRect rect, final String operation) {
		checkRect(rect, operation);
		checkInArea(rect, operation);
	}

	/** A scissor or a cleared rectangle stays inside the area of the pass: GL would write outside it, Vulkan cannot. */
	private void checkInArea(final PixelRect rect, final String operation) {
		if (rect.x() < this.area.x() || rect.y() < this.area.y() || (long) rect.x() + rect.width() > (long) this.area.x() + this.area.width()
				|| (long) rect.y() + rect.height() > (long) this.area.y() + this.area.height()) {
			throw new IllegalArgumentException(operation + ": " + rect + " is outside the area of pass '" + this.desc.label() + "' " + this.area);
		}
	}

	/**
	 * Check a draw.
	 * @param vertexCount number of vertices
	 * @param firstVertex first vertex
	 */
	public void draw(final int vertexCount, final int firstVertex) {
		requireOpen("draw");
		if (vertexCount <= 0 || firstVertex < 0) {
			throw new IllegalArgumentException("draw: vertexCount " + vertexCount + ", firstVertex " + firstVertex);
		}
		checkDrawState();
		for (final VertexBinding slot : this.pipeline.state().vertexLayout().bindings()) {
			final GpuBuffer bound = this.vertexBuffers[slot.binding()];
			if (!slot.perInstance()
					&& this.vertexOffsets[slot.binding()] + ((long) firstVertex + vertexCount) * slot.stride() > bound.desc().size()) {
				throw new IllegalArgumentException("draw: vertices " + firstVertex + ".." + (firstVertex + vertexCount)
						+ " go past the buffer '" + bound.label() + "' bound at slot " + slot.binding());
			}
		}
		markDrawn(false);
	}

	/**
	 * Check an indexed draw.
	 * @param indexCount number of indices
	 * @param firstIndex first index
	 * @param baseVertex added to each index
	 */
	public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
		requireOpen("drawIndexed");
		if (indexCount <= 0 || firstIndex < 0) {
			throw new IllegalArgumentException("drawIndexed: indexCount " + indexCount + ", firstIndex " + firstIndex);
		}
		checkDrawState();
		if (this.index == null) {
			throw new IllegalStateException("drawIndexed: no index buffer bound");
		}
		final long end = this.index.offset() + ((long) firstIndex + indexCount) * this.index.type().size();
		if (end > this.index.buffer().desc().size()) {
			throw new IllegalArgumentException("drawIndexed: indices " + firstIndex + ".." + (firstIndex + indexCount)
					+ " go past the index buffer '" + this.index.buffer().label() + "'");
		}
		markDrawn(true);
	}

	private void checkDrawState() {
		if (this.pipeline == null) {
			throw new IllegalStateException("draw: no pipeline set");
		}
		RenderRules.requireAlive(this.pipeline, "draw pipeline");
		RenderRules.requireAlive(this.pipeline.state().program(), "draw program");
		final ProgramReflection reflection = this.pipeline.state().program().reflection();
		for (final SetLayout layout : reflection.sets()) {
			final int set = layout.set();
			if (set == 2 && this.drawBlock != null) {
				checkDrawAlone(layout);
				continue;
			}
			final ResourceSet bound = this.sets[set];
			if (bound == null) {
				throw new IllegalStateException("draw: set " + set + " is not bound (program '" + this.pipeline.state().program().label() + "')");
			}
			RenderRules.requireAlive(bound, "draw set ", set);
			RenderRules.requireMembersAlive(bound, "draw set ", set);
			if (!this.drawStateKnown) {
				checkCompatible(set, bound.layout());
				checkNotAttached(bound);
			}
			if (layout.hasRingBlock() && this.ringData[set] == null) {
				throw new IllegalStateException("draw: set " + set + " needs its ring block data");
			}
		}
		final BlockLayout push = reflection.pushConstants();
		if (push != null && this.pushData == null) {
			throw new IllegalStateException("draw: the push constants of program '" + this.pipeline.state().program().label()
					+ "' were never set");
		}
		for (final VertexBinding slot : this.pipeline.state().vertexLayout().bindings()) {
			final GpuBuffer bound = this.vertexBuffers[slot.binding()];
			if (bound == null) {
				throw new IllegalStateException("draw: vertex slot " + slot.binding() + " has no buffer");
			}
			RenderRules.requireAlive(bound, "draw vertex slot ", slot.binding());
		}
	}

	private void markDrawn(final boolean indexed) {
		if (this.drawStateKnown) {
			// the buffers and textures of this draw were noted by a draw of the pass already, but maybe not the index buffer
			if (indexed && !this.indexNoted) {
				this.frame.drawn(this.index.buffer());
				this.indexNoted = true;
			}
			return;
		}
		for (final VertexBinding slot : this.pipeline.state().vertexLayout().bindings()) {
			this.frame.drawn(this.vertexBuffers[slot.binding()]);
		}
		if (indexed) {
			this.frame.drawn(this.index.buffer());
			this.indexNoted = true;
		}
		for (final SetLayout layout : this.pipeline.state().program().reflection().sets()) {
			final ResourceSet bound = this.sets[layout.set()];
			if (bound == null) {
				continue;
			}
			for (final ResourceBinding binding : bound.bindings()) {
				if (binding instanceof final ResourceBinding.Block block && block.buffer().desc().update() == BufferUpdate.DYNAMIC) {
					this.frame.drawn(block.buffer());
				} else if (binding instanceof final ResourceBinding.Textures textures) {
					for (final GpuTexture texture : textures.textures()) {
						this.frame.sampled(texture);
					}
				}
			}
		}
		this.drawStateKnown = true;
	}

	// ---- what is bound, for the backend that makes the draw (read after draw or drawIndexed accepted it) ----

	/**
	 * The description of the pass.
	 * @return the description
	 */
	public RenderPassDesc desc() {
		return this.desc;
	}

	/**
	 * The pipeline of the next draws.
	 * @return the pipeline, null before setPipeline
	 */
	public Pipeline pipeline() {
		return this.pipeline;
	}

	/**
	 * The resources bound to a set.
	 * @param set set index
	 * @return the set, null when none (or when the Draw block was given by setDrawUniforms for set 2)
	 */
	public ResourceSet boundSet(final int set) {
		return this.sets[set];
	}

	/**
	 * The values of the ring block of a set (bindSet data, or the Draw block of setDrawUniforms for set 2).
	 * @param set set index
	 * @return the values, null when none
	 */
	public UniformData ringBlock(final int set) {
		return this.ringData[set];
	}

	/**
	 * The buffer bound to a vertex binding.
	 * @param binding the binding
	 * @return the buffer, null when none
	 */
	public GpuBuffer vertexBuffer(final int binding) {
		return this.vertexBuffers[binding];
	}

	/**
	 * The byte offset of the buffer bound to a vertex binding.
	 * @param binding the binding
	 * @return the offset
	 */
	public long vertexOffset(final int binding) {
		return this.vertexOffsets[binding];
	}

	/**
	 * The index buffer.
	 * @return the buffer, null when none
	 */
	public GpuBuffer indexBuffer() {
		return this.index == null ? null : this.index.buffer();
	}

	/**
	 * The byte offset of the index buffer.
	 * @return the offset
	 */
	public long indexOffset() {
		return this.index == null ? 0L : this.index.offset();
	}

	/**
	 * The width of the indices.
	 * @return the type, null when no index buffer is bound
	 */
	public IndexType indexType() {
		return this.index == null ? null : this.index.type();
	}
}
