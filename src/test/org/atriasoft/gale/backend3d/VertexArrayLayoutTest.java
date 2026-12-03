package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.backend3d.OpenGL.Usage;
import org.atriasoft.gale.backend3d.VertexArray.Attribute;
import org.atriasoft.gale.backend3d.VertexArray.AttributeType;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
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

	@Test
	void unnormalizedIntegersAreIntegerAttributes() {
		assertTrue(Attribute.integers(2, 1, AttributeType.INT, 0).isInteger());
		assertTrue(Attribute.integers(2, 1, AttributeType.UNSIGNED_INT, 4).isInteger());
		assertFalse(new Attribute(2, 1, AttributeType.INT, true, 0).isInteger());
		assertFalse(Attribute.floats(0, 3, 0).isInteger());
		assertFalse(new Attribute(1, 4, AttributeType.UNSIGNED_BYTE, false, 0).isInteger());
		assertThrows(IllegalArgumentException.class, () -> Attribute.integers(0, 1, AttributeType.FLOAT, 0));
		assertDoesNotThrow(() -> VertexArray.validate(8, Attribute.floats(0, 1, 0), Attribute.integers(1, 1, AttributeType.INT, 4)));
	}

	@Test
	void aDestroyedVertexArrayCannotBeBound() {
		final VertexArray array = VertexArray.destroyedInstance(12);
		assertTrue(array.isDestroyed());
		assertThrows(IllegalStateException.class, array::bind);
		assertThrows(IllegalStateException.class, () -> array.upload(null, Usage.staticDraw));
		assertThrows(IllegalStateException.class, () -> array.setIndices(null, Usage.staticDraw));
		// Nothing is drawn, and OpenGL is not called (there is no context here).
		assertDoesNotThrow(() -> array.drawArrays(RenderMode.TRIANGLE, 0, 3));
		assertDoesNotThrow(() -> array.drawElements(RenderMode.TRIANGLE, 0, 3));
		assertDoesNotThrow(array::destroy);
	}

	@Test
	void theLayoutOfTheRenderApiHasOneBindingAndTheAttributesAtTheirLocations() {
		final VertexLayout layout = VertexArray.layout(10 * FLOAT, Attribute.floats(0, 3, 0), Attribute.floats(2, 3, 3 * FLOAT),
				Attribute.floats(3, 4, 6 * FLOAT));
		assertEquals(1, layout.bindings().size());
		assertEquals(10 * FLOAT, layout.binding(0).stride());
		assertEquals(VertexFormat.FLOAT3, layout.attribute(0).format());
		assertEquals(3 * FLOAT, layout.attribute(2).offset());
		assertEquals(VertexFormat.FLOAT4, layout.attribute(3).format());
		assertEquals(VertexFormat.UNORM8X4, VertexArray.layout(16, Attribute.floats(0, 3, 0),
				new Attribute(1, 4, AttributeType.UNSIGNED_BYTE, true, 12)).attribute(1).format());
		assertEquals(VertexFormat.INT2, VertexArray.layout(8, Attribute.integers(1, 2, AttributeType.INT, 0)).attribute(1).format());
		assertEquals(VertexFormat.UINT, VertexArray.layout(4, Attribute.integers(1, 1, AttributeType.UNSIGNED_INT, 0)).attribute(1).format());
	}

	@Test
	void anAttributeTheRenderApiCannotDescribeIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> VertexArray.layout(8, new Attribute(0, 2, AttributeType.SHORT, true, 0)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.layout(4, new Attribute(0, 4, AttributeType.UNSIGNED_BYTE, false, 0)));
		assertThrows(IllegalArgumentException.class, () -> VertexArray.layout(8, Attribute.integers(0, 2, AttributeType.UNSIGNED_INT, 0)));
	}

	@Test
	void theCheckAndTheLayoutRefuseTheSameAttributes() {
		final Attribute[] unsupported = { new Attribute(0, 2, AttributeType.SHORT, true, 0), new Attribute(0, 4, AttributeType.UNSIGNED_BYTE, false, 0),
				new Attribute(0, 1, AttributeType.INT, true, 0), new Attribute(0, 1, AttributeType.BYTE, false, 0),
				new Attribute(0, 2, AttributeType.UNSIGNED_INT, false, 0) };
		for (final Attribute attribute : unsupported) {
			assertThrows(IllegalArgumentException.class, () -> VertexArray.validate(16, attribute), attribute.toString());
			assertThrows(IllegalArgumentException.class, () -> VertexArray.layout(16, attribute), attribute.toString());
		}
		// an integer attribute with two unsigned integers is refused at once, with its reason
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> Attribute.integers(0, 2, AttributeType.UNSIGNED_INT, 0));
		assertTrue(refused.getMessage().contains("unsigned integer"));
		assertDoesNotThrow(() -> VertexArray.validate(16, Attribute.integers(0, 4, AttributeType.INT, 0)));
	}
}
