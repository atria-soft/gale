package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** The key of the cache of vertex arrays: layout and bound buffers. */
class VaoKeyTest {
	private static final VertexLayout INTERLEAVED = new VertexLayout(List.of(new VertexBinding(0, 20, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12)));

	@Test
	void sameLayoutAndBuffersAreTheSameKey() {
		final VaoKey a = new VaoKey(INTERLEAVED, new int[] { 5 }, new long[] { 0 }, 9);
		final VaoKey b = new VaoKey(INTERLEAVED, new int[] { 5 }, new long[] { 0 }, 9);
		assertEquals(a, b);
		assertEquals(a.hashCode(), b.hashCode());
	}

	@Test
	void aBufferAnOffsetOrAnIndexBufferMakeAnotherKey() {
		final VaoKey base = new VaoKey(INTERLEAVED, new int[] { 5 }, new long[] { 0 }, 9);
		assertNotEquals(base, new VaoKey(INTERLEAVED, new int[] { 6 }, new long[] { 0 }, 9));
		assertNotEquals(base, new VaoKey(INTERLEAVED, new int[] { 5 }, new long[] { 40 }, 9));
		assertNotEquals(base, new VaoKey(INTERLEAVED, new int[] { 5 }, new long[] { 0 }, 0));
		assertNotEquals(base, new VaoKey(VertexLayout.SEPARATE_STREAMS, new int[] { 5, 0, 0, 0 }, new long[4], 9));
	}

	@Test
	void theKeyKnowsTheBuffersItUses() {
		final VaoKey key = new VaoKey(INTERLEAVED, new int[] { 5 }, new long[] { 0 }, 9);
		assertTrue(key.uses(5));
		assertTrue(key.uses(9));
		assertFalse(key.uses(6));
	}

	@Test
	void theBuffersAreCopied() {
		final int[] buffers = { 5 };
		final VaoKey key = new VaoKey(INTERLEAVED, buffers, new long[] { 0 }, 0);
		buffers[0] = 7;
		assertEquals(5, key.buffers()[0]);
	}

	@Test
	void oneBufferAndOneOffsetPerBinding() {
		assertThrows(IllegalArgumentException.class, () -> new VaoKey(INTERLEAVED, new int[] { 5, 6 }, new long[] { 0, 0 }, 0));
		assertThrows(IllegalArgumentException.class, () -> new VaoKey(INTERLEAVED, new int[] { 5 }, new long[0], 0));
	}
}
