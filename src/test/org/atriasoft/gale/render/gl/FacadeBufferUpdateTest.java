package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/** When the buffer of a facade resource is updated in place and what size it is made: no context needed. */
class FacadeBufferUpdateTest {
	@Test
	void aBufferMadeForUpdatesGetsHeadroom() {
		assertEquals(64, GlInterop.capacityFor(1));
		assertEquals(64, GlInterop.capacityFor(64));
		assertEquals(128, GlInterop.capacityFor(65));
		assertEquals(1024, GlInterop.capacityFor(1000));
		assertEquals(1024, GlInterop.capacityFor(1024));
		assertEquals(1L << 31, GlInterop.capacityFor((1L << 30) + 1));
	}

	@Test
	void onlyADynamicBufferThatIsBigEnoughIsUpdatedInPlace() {
		try (NullDevice device = new NullDevice()) {
			final GpuBuffer dynamic = device.createBuffer(
					new BufferDesc("dynamic", 128, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), MemorySegment.ofArray(new float[8]));
			final GpuBuffer fixed = device.createBuffer(new BufferDesc("fixed", 32, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					MemorySegment.ofArray(new float[8]));
			assertTrue(GlInterop.fitsInPlace(dynamic, 32));
			assertTrue(GlInterop.fitsInPlace(dynamic, 128), "it fits up to its size");
			assertFalse(GlInterop.fitsInPlace(dynamic, 129), "a bigger content makes a new buffer");
			assertFalse(GlInterop.fitsInPlace(fixed, 16), "a STATIC buffer is never written again");
			assertFalse(GlInterop.fitsInPlace(null, 16));
			device.destroyLater(dynamic);
			assertFalse(GlInterop.fitsInPlace(dynamic, 16), "a buffer given back is not written");
		}
	}
}
