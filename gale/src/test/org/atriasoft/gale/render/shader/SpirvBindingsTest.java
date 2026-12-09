package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The binding rewrite, on a hand-made module (a header and the decorations of two variables). */
class SpirvBindingsTest {
	private static final int DECORATE = 71;

	private static void decorate(final ByteBuffer buffer, final int target, final int decoration, final int value) {
		buffer.putInt((4 << 16) | DECORATE);
		buffer.putInt(target);
		buffer.putInt(decoration);
		buffer.putInt(value);
	}

	private static byte[] module(final ByteOrder order) {
		final ByteBuffer buffer = ByteBuffer.allocate((5 + 4 * 5 + 3) * 4).order(order);
		buffer.putInt(0x07230203).putInt(0x00010600).putInt(0).putInt(20).putInt(0);
		decorate(buffer, 7, 34, 0); // variable 7: set 0, binding 1 (a texture array)
		decorate(buffer, 7, 33, 1);
		decorate(buffer, 9, 34, 2); // variable 9: set 2, binding 0 (the Draw block)
		decorate(buffer, 9, 33, 0);
		decorate(buffer, 11, 30, 5); // a location: not touched
		buffer.putInt((3 << 16) | 5).putInt(7).putInt(0x6e6d6e); // OpName: not touched
		return buffer.array();
	}

	private static int word(final byte[] module, final int index, final ByteOrder order) {
		return ByteBuffer.wrap(module).order(order).getInt(index * 4);
	}

	@Test
	void theBindingBecomesTheGlSlotAndTheSetBecomesZero() {
		final byte[] original = module(ByteOrder.LITTLE_ENDIAN);
		final byte[] remapped = SpirvBindings.remap(original, Map.of(SpirvBindings.key(0, 1), 1, SpirvBindings.key(2, 0), 16));
		final ByteOrder order = ByteOrder.LITTLE_ENDIAN;
		assertEquals(0, word(remapped, 5 + 3, order)); // set of 7
		assertEquals(1, word(remapped, 5 + 4 + 3, order)); // binding of 7 (slot 1)
		assertEquals(0, word(remapped, 5 + 8 + 3, order)); // set of 9: was 2
		assertEquals(16, word(remapped, 5 + 12 + 3, order)); // binding of 9
		assertEquals(5, word(remapped, 5 + 16 + 3, order)); // the location stays
		assertEquals(2, word(original, 5 + 8 + 3, order), "the input is not modified");
	}

	@Test
	void aVariableNotInTheMapIsLeftAlone() {
		final byte[] original = module(ByteOrder.LITTLE_ENDIAN);
		assertArrayEquals(original, SpirvBindings.remap(original, Map.of()));
	}

	@Test
	void aBigEndianModuleIsRead() {
		final byte[] remapped = SpirvBindings.remap(module(ByteOrder.BIG_ENDIAN), Map.of(SpirvBindings.key(2, 0), 16));
		assertEquals(16, word(remapped, 5 + 12 + 3, ByteOrder.BIG_ENDIAN));
	}

	@Test
	void somethingElseIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> SpirvBindings.remap(new byte[] { 1, 2, 3 }, Map.of()));
		assertThrows(IllegalArgumentException.class, () -> SpirvBindings.remap(new byte[40], Map.of()));
	}
}
