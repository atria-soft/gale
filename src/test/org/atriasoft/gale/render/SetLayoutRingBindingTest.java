package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** One dynamic offset per set: a ring block is the binding 0 of its set. */
class SetLayoutRingBindingTest {
	@Test
	void aRingBlockAtAnotherBindingIsRefused() {
		final BindingLayout ring = BindingLayout.block(1, BindingKind.RING_BLOCK, TestLayouts.material(), 9);
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> new SetLayout(1, List.of(ring)));
		assertTrue(error.getMessage().contains("binding 0"), error.getMessage());
	}

	@Test
	void aRingBlockAtBindingZeroAndAStaticBlockElsewhereAreFine() {
		assertDoesNotThrow(() -> new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, TestLayouts.draw(), 16))));
		assertDoesNotThrow(() -> new SetLayout(1, List.of(BindingLayout.block(2, BindingKind.BUFFER_BLOCK, TestLayouts.material(), 10))));
	}
}
