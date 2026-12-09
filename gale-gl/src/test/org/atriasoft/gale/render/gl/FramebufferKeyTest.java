package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The keys of the framebuffer cache, without a context. */
class FramebufferKeyTest {
	private static FramebufferKey.Attachment texture(final int name) {
		return new FramebufferKey.Attachment(name, false, false, 0, 0, false);
	}

	@Test
	void theSameAttachmentsShareAFramebuffer() {
		final FramebufferKey a = new FramebufferKey(List.of(texture(3), texture(4)), new FramebufferKey.Attachment(7, true, false, 0, 0, true));
		final FramebufferKey b = new FramebufferKey(List.of(texture(3), texture(4)), new FramebufferKey.Attachment(7, true, false, 0, 0, true));
		assertEquals(a, b);
		assertEquals(a.hashCode(), b.hashCode());
	}

	@Test
	void anyDifferenceMakesAnotherFramebuffer() {
		final FramebufferKey base = new FramebufferKey(List.of(texture(3)), texture(9));
		assertNotEquals(base, new FramebufferKey(List.of(texture(4)), texture(9)), "another texture");
		assertNotEquals(base, new FramebufferKey(List.of(texture(3)), null), "no depth");
		assertNotEquals(base, new FramebufferKey(List.of(texture(3), texture(5)), texture(9)), "one more colour");
		assertNotEquals(base, new FramebufferKey(List.of(new FramebufferKey.Attachment(3, false, false, 1, 0, false)), texture(9)), "level");
		assertNotEquals(base, new FramebufferKey(List.of(new FramebufferKey.Attachment(3, false, true, 0, 2, false)), texture(9)), "layer");
		assertNotEquals(base, new FramebufferKey(List.of(new FramebufferKey.Attachment(3, true, false, 0, 0, false)), texture(9)),
				"a renderbuffer of the same name");
		assertNotEquals(new FramebufferKey(List.of(texture(3), texture(4)), null), new FramebufferKey(List.of(texture(4), texture(3)), null),
				"the order of the colours");
	}

	@Test
	void aDeletedObjectFindsTheFramebuffersThatUseIt() {
		final FramebufferKey key = new FramebufferKey(List.of(texture(3)), new FramebufferKey.Attachment(9, true, false, 0, 0, false));
		assertTrue(key.uses(3, false));
		assertTrue(key.uses(9, true));
		assertFalse(key.uses(9, false), "texture 9 is not renderbuffer 9");
		assertFalse(key.uses(4, false));
	}

	@Test
	void aFramebufferNeedsAnAttachment() {
		assertThrows(IllegalArgumentException.class, () -> new FramebufferKey(List.of(), null));
		assertThrows(IllegalArgumentException.class, () -> texture(0));
	}
}
