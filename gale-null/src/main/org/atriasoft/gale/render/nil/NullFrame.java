package org.atriasoft.gale.render.nil;

import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameRules;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.PassRules;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.RingBlockCache;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.WindowTarget;

/** A frame of the null device: the common rules, counters, and black readbacks at the end of the frame. */
final class NullFrame implements Frame {
	private final NullDevice device;
	private final FrameRules rules;
	private final long index;
	private final WindowTarget window;
	/** The last pass begun: the open one unless it has ended. */
	private Pass open = null;
	private final RingBlockCache ringBlocks = new RingBlockCache();
	private final List<Consumer<PixelData>> captures = new ArrayList<>();
	private final List<NullTicket> tickets = new ArrayList<>();
	private final Encoder encoder = new Encoder();
	private final Map<Integer, TransientSlice> lastSlices = new HashMap<>();
	private int pushSends;
	private byte[] lastPush;

	NullFrame(final NullDevice device, final long index) {
		this.device = device;
		this.index = index;
		this.rules = new FrameRules(device.capabilities(), index, device.uploads(), device.guard());
		this.window = device.window();
	}

	FrameRules rules() {
		return this.rules;
	}

	@Override
	public long index() {
		return this.index;
	}

	@Override
	public WindowTarget window() {
		this.rules.requireOpen("window");
		return this.window;
	}

	@Override
	public CommandEncoder encoder() {
		this.rules.requireOpen("encoder");
		return this.encoder;
	}

	@Override
	public TransientSlice transientVertices(final long bytes) {
		this.rules.checkTransient(bytes, "Vertices");
		return this.device.vertexRing().allocate(this.index, bytes);
	}

	@Override
	public TransientSlice transientIndices(final long bytes) {
		this.rules.checkTransient(bytes, "Indices");
		return this.device.indexRing().allocate(this.index, bytes);
	}

	@Override
	public TransientSlice transientUniforms(final long bytes) {
		this.rules.checkTransient(bytes, "Uniforms");
		return this.device.uniformRing().allocate(this.index, bytes);
	}

	@Override
	public void captureWindow(final Consumer<PixelData> consumer) {
		this.rules.requireOpen("captureWindow");
		this.captures.add(Objects.requireNonNull(consumer, "consumer"));
	}

	@Override
	public void close() {
		if (this.rules.isClosed()) {
			this.rules.close();
			return;
		}
		try {
			this.rules.close();
		} finally {
			for (final NullTicket ticket : this.tickets) {
				ticket.complete();
			}
			for (final Consumer<PixelData> capture : this.captures) {
				capture.accept(NullTicket.black(this.window.width(), this.window.height(), this.window.color().texture().desc().format()));
			}
		}
	}

	/** The encoder of the frame. */
	private final class Encoder implements CommandEncoder {
		@Override
		public RenderPassEncoder beginPass(final RenderPassDesc desc) {
			for (final ColorAttachment color : desc.colors()) {
				NullFrame.this.device.owned(color.view().texture(), "beginPass");
			}
			if (desc.depth() != null) {
				NullFrame.this.device.owned(desc.depth().view().texture(), "beginPass");
			}
			final PassRules passRules = NullFrame.this.rules.beginPass(desc);
			NullFrame.this.device.passStarted();
			final Pass opened = new Pass(passRules);
			NullFrame.this.open = opened;
			return opened;
		}

		@Override
		public RenderPassEncoder openPass() {
			final Pass last = NullFrame.this.open;
			return last != null && !last.pass.isClosed() ? last : null;
		}

		@Override
		public void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset,
				final long size) {
			NullFrame.this.device.owned(source, "copyBuffer");
			NullFrame.this.device.owned(target, "copyBuffer");
			NullFrame.this.rules.copyBuffer(source, sourceOffset, target, targetOffset, size);
		}

		@Override
		public void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
			NullFrame.this.device.owned(source.texture(), "copyTexture");
			NullFrame.this.device.owned(target.texture(), "copyTexture");
			NullFrame.this.rules.copyTexture(source, rect, target, x, y);
		}

		@Override
		public void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect,
				final Filter filter) {
			NullFrame.this.device.owned(source.texture(), "blit");
			NullFrame.this.device.owned(target.texture(), "blit");
			NullFrame.this.rules.blit(source, sourceRect, target, targetRect, filter);
		}

		@Override
		public void generateMipmaps(final GpuTexture texture) {
			NullFrame.this.device.owned(texture, "generateMipmaps");
			NullFrame.this.rules.generateMipmaps(texture);
		}

		@Override
		public ReadbackTicket readback(final TextureView source, final PixelRect rect) {
			NullFrame.this.device.owned(source.texture(), "readback");
			NullFrame.this.rules.readback(source, rect);
			final NullTicket ticket = new NullTicket(rect.width(), rect.height(), source.texture().desc().format());
			NullFrame.this.tickets.add(ticket);
			return ticket;
		}

		@Override
		public void pushDebugGroup(final String label) {
			NullFrame.this.rules.pushDebugGroup(label);
		}

		@Override
		public void popDebugGroup() {
			NullFrame.this.rules.popDebugGroup();
		}
	}

	/** A pass of the frame: the rules check, the counters count. */
	private final class Pass implements RenderPassEncoder {
		private final PassRules pass;

		Pass(final PassRules pass) {
			this.pass = pass;
		}

		@Override
		public void setPipeline(final Pipeline pipeline) {
			NullFrame.this.device.owned(pipeline, "setPipeline");
			this.pass.setPipeline(pipeline);
		}

		@Override
		public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
			NullFrame.this.device.owned(buffer, "setVertexBuffer");
			this.pass.setVertexBuffer(binding, buffer, offset);
		}

		@Override
		public void setVertexBuffer(final int binding, final TransientSlice slice) {
			this.pass.setVertexBuffer(binding, slice);
		}

		@Override
		public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
			NullFrame.this.device.owned(buffer, "setIndexBuffer");
			this.pass.setIndexBuffer(buffer, offset, type);
		}

		@Override
		public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
			this.pass.setIndexBuffer(slice, type);
		}

		@Override
		public void bindSet(final int set, final ResourceSet resources) {
			NullFrame.this.device.owned(resources, "bindSet");
			this.pass.bindSet(set, resources);
		}

		@Override
		public void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock) {
			NullFrame.this.device.owned(resources, "bindSet");
			this.pass.bindSet(set, resources, ringBlock);
		}

		@Override
		public void setDrawUniforms(final UniformData block) {
			this.pass.setDrawUniforms(block);
		}

		@Override
		public void pushConstants(final UniformData values) {
			this.pass.pushConstants(values);
		}

		@Override
		public void setViewport(final PixelRect rect) {
			this.pass.setViewport(rect);
		}

		@Override
		public void setScissor(final PixelRect rect) {
			this.pass.setScissor(rect);
		}

		@Override
		public void setBlendConstant(final float r, final float g, final float b, final float a) {
			this.pass.setBlendConstant();
		}

		@Override
		public void clearColor(final PixelRect rect, final int attachment, final Color color) {
			this.pass.clearColor(rect, attachment, color);
		}

		@Override
		public void clearDepth(final PixelRect rect, final float depth) {
			this.pass.clearDepth(rect, depth);
		}

		@Override
		public void draw(final int vertexCount, final int firstVertex) {
			this.pass.draw(vertexCount, firstVertex);
			recordDraw();
			NullFrame.this.device.drawn(vertexCount);
		}

		@Override
		public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
			this.pass.drawIndexed(indexCount, firstIndex, baseVertex);
			recordDraw();
			NullFrame.this.device.drawn(indexCount);
		}

		/** What a real backend does before a draw: the blocks go to the ring with their values of now, the push constants are sent. */
		private void recordDraw() {
			this.pass.forEachRingBlock(data -> NullFrame.this.lastSlices.put(data.setIndex(),
					NullFrame.this.ringBlocks.slice(data, NullFrame.this::transientUniforms)));
			final UniformData push = this.pass.takePendingPushConstants();
			if (push != null) {
				NullFrame.this.pushSends++;
				NullFrame.this.lastPush = push.data().toArray(ValueLayout.JAVA_BYTE);
			}
		}

		@Override
		public void close() {
			this.pass.end();
		}
	}

	/**
	 * How many ring copies were avoided by the version rule (for the tests).
	 * @return the number of binds that reused a slice
	 */
	int ringReuses() {
		return this.ringBlocks.reuses();
	}

	/**
	 * How many ring copies were made for blocks (for the tests).
	 * @return the number of copies
	 */
	int ringCopies() {
		return this.ringBlocks.copies();
	}

	/**
	 * The ring slice a set's block was read from at the last draw (for the tests).
	 * @param set set index
	 * @return the slice, null when no draw used a block of that set
	 */
	TransientSlice lastSlice(final int set) {
		return this.lastSlices.get(set);
	}

	/**
	 * How many times push constants were sent to draws (for the tests).
	 * @return the number of sends
	 */
	int pushSends() {
		return this.pushSends;
	}

	/**
	 * The push constants as the last draw saw them (for the tests).
	 * @return the bytes, null when none were sent
	 */
	byte[] lastPush() {
		return this.lastPush;
	}
}
