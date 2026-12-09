package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;

/**
 * A piece of the frame's ring: write it through memory, use it in this frame only.
 * @param buffer the ring buffer the slice belongs to
 * @param offset byte offset in the buffer
 * @param size size in bytes
 * @param memory where to write the data
 * @param frame index of the frame the slice was taken in
 */
public record TransientSlice(GpuBuffer buffer, long offset, long size, MemorySegment memory, long frame) {
}
