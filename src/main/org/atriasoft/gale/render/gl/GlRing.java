package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.EnumSet;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RingAllocator;
import org.atriasoft.gale.render.TransientSlice;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;

/**
 * The ring of the OpenGL device (RENDER_API.md section 3): one buffer, persistently mapped and coherent, with a region per
 * frame in flight ({@link RingAllocator}); the vertices, indices and uniform blocks of a frame are written straight into
 * it. The fences of the frames ({@link FrameFences}) keep the CPU from writing a region the GPU still reads. When a frame
 * needs more, a larger buffer replaces it and the old one goes through the device's deferred destruction. Render thread only.
 */
final class GlRing {
	private static final int FLAGS = GL30C.GL_MAP_WRITE_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;

	private final GlDevice device;
	private final RingAllocator allocator;
	private GlBuffer buffer;
	private MemorySegment memory;
	private int generation;

	/**
	 * @param device the device
	 * @param regionBytes size of the region of one frame
	 * @param framesInFlight number of regions
	 */
	GlRing(final GlDevice device, final long regionBytes, final int framesInFlight) {
		this.device = device;
		this.allocator = new RingAllocator(regionBytes, framesInFlight);
		final MappedBuffer first = makeBuffer(this.allocator.bufferBytes());
		this.buffer = first.buffer();
		this.memory = first.memory();
	}

	/** A buffer made and mapped, not yet in use. */
	private record MappedBuffer(GlBuffer buffer, MemorySegment memory) {
	}

	/**
	 * Make a ring buffer and map it. Nothing of the ring changes: the caller swaps it in once this returned.
	 * @param size bytes
	 * @return the buffer and its mapping
	 * @throws RenderException when the buffer cannot be mapped (what was made is deleted)
	 */
	private MappedBuffer makeBuffer(final long size) {
		final int name = GL45C.glCreateBuffers();
		GL45C.glNamedBufferStorage(name, size, GlRing.FLAGS);
		final long address = GL45C.nglMapNamedBufferRange(name, 0L, size, GlRing.FLAGS);
		if (address == 0L) {
			GL15C.glDeleteBuffers(name);
			throw new RenderException("ring", "the ring buffer of " + size + " bytes cannot be mapped", "");
		}
		this.generation++;
		final String label = "ring." + this.generation;
		// the mapping lives as long as the buffer: its arena closes when the buffer is deleted, so a slice kept past that
		// fails (IllegalStateException) instead of writing into memory that is no longer mapped
		final Arena mapping = Arena.ofShared();
		final MemorySegment memory = MemorySegment.ofAddress(address).reinterpret(size, mapping, null);
		final GlBuffer buffer = this.device.adopt(new GlBuffer(this.device,
				new BufferDesc(label, size, EnumSet.of(BufferUsage.VERTEX, BufferUsage.INDEX, BufferUsage.UNIFORM), BufferUpdate.DYNAMIC), name, mapping));
		return new MappedBuffer(buffer, memory);
	}

	/**
	 * The buffer the slices of this frame are taken from now.
	 * @return the ring buffer
	 */
	GlBuffer buffer() {
		return this.buffer;
	}

	/**
	 * Size of the region of one frame now.
	 * @return bytes
	 */
	long regionBytes() {
		return this.allocator.regionBytes();
	}

	/**
	 * A frame begins: its region is recycled (its fence was waited for).
	 * @param frameIndex the frame
	 */
	void beginFrame(final long frameIndex) {
		this.allocator.beginFrame(frameIndex);
	}

	/**
	 * Take a slice of the current frame, growing the ring when the region is full.
	 * @param frameIndex the frame
	 * @param bytes size
	 * @param alignment alignment of the offset
	 * @return the slice, its memory mapped for writing
	 */
	TransientSlice allocate(final long frameIndex, final long bytes, final long alignment) {
		long offset = this.allocator.allocate(bytes, alignment);
		if (offset < 0) {
			final long region = this.allocator.grownRegion(bytes);
			// the new buffer first: when it cannot be made or mapped, the ring is as it was (RenderException, the frame may go on
			// with what is left of its region or give up)
			final MappedBuffer grown = makeBuffer(this.allocator.bufferBytesFor(region));
			// the slices already taken in this frame stay in the old buffer, deleted once the frames in flight are over
			this.device.retireInternal(this.buffer);
			this.buffer = grown.buffer();
			this.memory = grown.memory();
			this.allocator.grow(region);
			offset = this.allocator.allocate(bytes, alignment);
		}
		return new TransientSlice(this.buffer, offset, bytes, this.memory.asSlice(offset, bytes), frameIndex);
	}
}
