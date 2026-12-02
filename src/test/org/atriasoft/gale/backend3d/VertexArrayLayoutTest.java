package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.atriasoft.gale.backend3d.VertexArray.Attribute;
import org.atriasoft.gale.backend3d.VertexArray.AttributeType;
import org.junit.jupiter.api.Test;

/** The check of a vertex layout, without a context. */
class VertexArrayLayoutTest {
	private static final int FLOAT = Float.BYTES;

	@Test
	void interleavedLayoutsAreAccepted() {
		// position 3, normal 3, colour 4: the lit meshes.
		assertDoesNotThrow(() -> VertexArray.validate(10 * FLOAT, Attribute.floats(0, 3, 0),
				Attribute.floats(2, 3, 3 * FLOAT), Attribute.floats(3, 4, 6 * FLOAT)));
		// a gap in the locations is fine.
		assertDoesNotThrow(() -> VertexArray.validate(5 * FLOAT, Attribute.floats(0, 3, 0), Attribute.floats(3, 2, 3 * FLOAT)));
	}

	@Test
	void packedBytesAreMeasuredByType() {
		final Attribute colour = new Attribute(1, 4, AttributeType.UNSIGNED_BYTE, true, 12);
		assertEquals(4, colour.sizeBytes());
		assertDoesNotThrow(() -> VertexArray.validate(16, Attribute.floats(0, 3, 0), colour));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(15, Attribute.floats(0, 3, 0), colour));
	}

	@Test
	void badLayoutsAreRefused() {
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(0, Attribute.floats(0, 3, 0)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(12));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(12, Attribute.floats(-1, 3, 0)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(12, Attribute.floats(0, 5, 0)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(12, Attribute.floats(0, 0, 0)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(12, Attribute.floats(0, 3, 4)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(12, Attribute.floats(0, 3, -4)));
		assertThrows(IllegalArgumentException.class,
				() -> VertexArray.validate(24, Attribute.floats(0, 3, 0), Attribute.floats(0, 3, 12)));
	}
}
