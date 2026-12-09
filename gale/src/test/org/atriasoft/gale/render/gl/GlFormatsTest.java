package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;

import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BorderColor;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexFormat;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/** The tables between the API and OpenGL, which need no context. */
class GlFormatsTest {
	private static TextureDesc desc(final TextureKind kind, final TextureFormat format, final Set<TextureUsage> usage, final int samples) {
		return new TextureDesc("t", kind, format, 16, 16, kind == TextureKind.CUBE ? 6 : 1, 1, samples, usage);
	}

	@Test
	void everyFormatHasAStorage() {
		for (final TextureFormat format : TextureFormat.values()) {
			final GlFormats.PixelFormat pixel = GlFormats.pixelFormat(format);
			assertNotNull(pixel);
			assertTrue(pixel.internalFormat() != 0, format.toString());
			// a depth format takes no upload; every other has the pixel layout of its bytesPerPixel
			assertEquals(format.isDepth(), pixel.format() == 0, format.toString());
		}
	}

	@Test
	void theFormatsTheDesignNames() {
		assertEquals(GL30.GL_R32F, GlFormats.pixelFormat(TextureFormat.R32F).internalFormat());
		assertEquals(GL11.GL_FLOAT, GlFormats.pixelFormat(TextureFormat.R32F).type());
		assertEquals(GL14.GL_DEPTH_COMPONENT24, GlFormats.pixelFormat(TextureFormat.DEPTH24).internalFormat());
		assertEquals(GL14.GL_DEPTH_COMPONENT16, GlFormats.pixelFormat(TextureFormat.DEPTH16).internalFormat());
		assertEquals(TextureFormat.DEPTH16, GlFormats.fromInternalFormat(GL14.GL_DEPTH_COMPONENT16));
		assertEquals(GL30.GL_DEPTH_COMPONENT32F, GlFormats.pixelFormat(TextureFormat.DEPTH32F).internalFormat());
		assertEquals(GL21.GL_SRGB8_ALPHA8, GlFormats.pixelFormat(TextureFormat.RGBA8_SRGB).internalFormat());
		// BGRA8 is stored as RGBA8 and sent as BGRA
		assertEquals(GL11.GL_RGBA8, GlFormats.pixelFormat(TextureFormat.BGRA8).internalFormat());
		assertEquals(GL12.GL_BGRA, GlFormats.pixelFormat(TextureFormat.BGRA8).format());
		assertEquals(GL30.GL_HALF_FLOAT, GlFormats.pixelFormat(TextureFormat.RGBA16F).type());
	}

	@Test
	void anAttachmentThatNobodyReadsIsARenderbuffer() {
		assertTrue(GlFormats.isRenderbuffer(desc(TextureKind.TEXTURE_2D, TextureFormat.RGBA8, EnumSet.of(TextureUsage.COLOR_TARGET), 4)));
		assertTrue(GlFormats.isRenderbuffer(desc(TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, EnumSet.of(TextureUsage.DEPTH_TARGET), 1)));
		assertFalse(GlFormats.isRenderbuffer(desc(TextureKind.TEXTURE_2D, TextureFormat.DEPTH24,
				EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED), 1)));
		assertFalse(GlFormats.isRenderbuffer(desc(TextureKind.TEXTURE_2D, TextureFormat.RGBA8,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST), 1)));
		assertFalse(GlFormats.isRenderbuffer(desc(TextureKind.CUBE, TextureFormat.RGBA8, EnumSet.of(TextureUsage.COLOR_TARGET), 1)));
		assertFalse(GlFormats.isRenderbuffer(desc(TextureKind.TEXTURE_2D, TextureFormat.RGBA8, EnumSet.of(TextureUsage.SAMPLED), 1)));
	}

	@Test
	void targetsAndTopologies() {
		assertEquals(GL11.GL_TEXTURE_2D, GlFormats.target(TextureKind.TEXTURE_2D));
		assertEquals(GL30.GL_TEXTURE_2D_ARRAY, GlFormats.target(TextureKind.TEXTURE_2D_ARRAY));
		assertEquals(org.lwjgl.opengl.GL13.GL_TEXTURE_CUBE_MAP, GlFormats.target(TextureKind.CUBE));
		for (final Topology topology : Topology.values()) {
			assertTrue(GlFormats.primitive(topology) >= GL11.GL_POINTS && GlFormats.primitive(topology) <= GL11.GL_TRIANGLE_FAN, topology.toString());
		}
		assertEquals(GL11.GL_TRIANGLE_FAN, GlFormats.primitive(Topology.TRIANGLE_FAN));
	}

	@Test
	void samplerFilters() {
		assertEquals(GL11.GL_LINEAR, GlFormats.minFilter(Filter.LINEAR, MipFilter.NONE));
		assertEquals(GL11.GL_NEAREST, GlFormats.minFilter(Filter.NEAREST, MipFilter.NONE));
		assertEquals(GL11.GL_LINEAR_MIPMAP_LINEAR, GlFormats.minFilter(Filter.LINEAR, MipFilter.LINEAR));
		assertEquals(GL11.GL_LINEAR_MIPMAP_NEAREST, GlFormats.minFilter(Filter.LINEAR, MipFilter.NEAREST));
		assertEquals(GL11.GL_NEAREST_MIPMAP_LINEAR, GlFormats.minFilter(Filter.NEAREST, MipFilter.LINEAR));
		assertArrayEquals(new float[] { 1f, 1f, 1f, 1f }, GlFormats.borderColor(BorderColor.OPAQUE_WHITE));
		assertEquals(GL11.GL_LEQUAL, GlFormats.compare(org.atriasoft.gale.render.CompareFunc.LEQUAL));
	}

	@Test
	void blendCullAndVertexFormats() {
		assertEquals(GL14.GL_MAX, GlFormats.blendOp(BlendOp.MAX));
		assertEquals(GL11.GL_FRONT, GlFormats.cullFace(CullMode.FRONT));
		assertThrows(IllegalArgumentException.class, () -> GlFormats.cullFace(CullMode.NONE));
		final GlFormats.AttributeFormat colour = GlFormats.attribute(VertexFormat.UNORM8X4);
		assertEquals(4, colour.size());
		assertEquals(GL11.GL_UNSIGNED_BYTE, colour.type());
		assertTrue(colour.normalized());
		assertFalse(colour.integer());
		for (final VertexFormat format : VertexFormat.values()) {
			final GlFormats.AttributeFormat attribute = GlFormats.attribute(format);
			assertEquals(format.components(), attribute.size(), format.toString());
			assertEquals(format.isInteger(), attribute.integer(), format.toString());
		}
	}

	@Test
	void glTypesOfALegacyProgram() {
		assertEquals(UniformType.MAT4, GlFormats.uniformType(GL20.GL_FLOAT_MAT4));
		assertEquals(UniformType.VEC3, GlFormats.uniformType(GL20.GL_FLOAT_VEC3));
		assertEquals(UniformType.BOOL, GlFormats.uniformType(GL20.GL_BOOL));
		assertNull(GlFormats.uniformType(GL20.GL_SAMPLER_2D));
		assertEquals(TextureKind.TEXTURE_2D, GlFormats.samplerKind(GL20.GL_SAMPLER_2D_SHADOW));
		assertTrue(GlFormats.isShadowSampler(GL20.GL_SAMPLER_2D_SHADOW));
		assertEquals(TextureKind.CUBE, GlFormats.samplerKind(GL20.GL_SAMPLER_CUBE));
		assertNull(GlFormats.samplerKind(GL20.GL_FLOAT_VEC2));
	}

	@Test
	void rgbIsWidenedToRgba() {
		assertArrayEquals(new byte[] { 1, 2, 3, (byte) 255, 4, 5, 6, (byte) 255 }, GlFormats.widenRgbToRgba(new byte[] { 1, 2, 3, 4, 5, 6 }));
		assertThrows(IllegalArgumentException.class, () -> GlFormats.widenRgbToRgba(new byte[4]));
	}
}
