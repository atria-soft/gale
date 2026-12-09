package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What the tracker of the OpenGL state holds before the backend sets anything, and its texture bindings (no context needed). */
class GlStateTest {
	@Test
	void startsInTheStateOfOpenGL() {
		final GlState state = new GlState();
		assertEquals(0, state.getDrawFramebuffer());
		assertEquals(0, state.getReadFramebuffer());
		assertNull(state.getViewport());
		assertNull(state.getScissor());
		assertEquals(GlBlendFactor.ONE, state.getBlendSource());
		assertEquals(GlBlendFactor.ZERO, state.getBlendDestination());
		assertEquals(GlBlendFactor.ONE, state.getBlendSourceAlpha());
		assertEquals(GlBlendFactor.ZERO, state.getBlendDestinationAlpha());
		assertEquals(GlCompareFunc.LESS, state.getDepthFunc());
		assertTrue(state.isDepthMask());
		assertEquals(GlPolygonMode.FILL, state.getPolygonMode());
		assertEquals(0, state.getProgram());
		for (int unit = 0; unit < GlState.MAX_TEXTURE_UNITS; unit++) {
			assertEquals(0, state.getTexture2D(unit));
		}
	}

	@Test
	void textureBindingsAreKeptPerUnit() {
		final GlState state = new GlState();
		state.setTexture2D(0, 3);
		state.setTexture2D(4, 9);
		assertEquals(9, state.getTexture2D(4));
		assertEquals(3, state.getTexture2D(0));
		assertEquals(0, state.getTexture2D(1));
		state.textureDeleted(9);
		assertEquals(0, state.getTexture2D(4));
		assertEquals(3, state.getTexture2D(0));
	}

	@Test
	void aDeletedTextureIsUnboundOnEveryUnit() {
		final GlState state = new GlState();
		state.setTexture2D(0, 8);
		state.setTexture2D(3, 8);
		state.setTexture2D(5, 2);
		state.textureDeleted(8);
		assertEquals(0, state.getTexture2D(0));
		assertEquals(0, state.getTexture2D(3));
		assertEquals(2, state.getTexture2D(5));
	}
}
