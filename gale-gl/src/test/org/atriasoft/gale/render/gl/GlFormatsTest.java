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
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.junit.jupiter.api.Test;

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
		assertEquals(Gl.GL_R32F, GlFormats.pixelFormat(TextureFormat.R32F).internalFormat());
		assertEquals(Gl.GL_FLOAT, GlFormats.pixelFormat(TextureFormat.R32F).type());
		assertEquals(Gl.GL_DEPTH_COMPONENT24, GlFormats.pixelFormat(TextureFormat.DEPTH24).internalFormat());
		assertEquals(Gl.GL_DEPTH_COMPONENT16, GlFormats.pixelFormat(TextureFormat.DEPTH16).internalFormat());
		assertEquals(TextureFormat.DEPTH16, GlFormats.fromInternalFormat(Gl.GL_DEPTH_COMPONENT16));
		assertEquals(Gl.GL_DEPTH_COMPONENT32F, GlFormats.pixelFormat(TextureFormat.DEPTH32F).internalFormat());
		assertEquals(Gl.GL_SRGB8_ALPHA8, GlFormats.pixelFormat(TextureFormat.RGBA8_SRGB).internalFormat());
		// BGRA8 is stored as RGBA8 and sent as BGRA
		assertEquals(Gl.GL_RGBA8, GlFormats.pixelFormat(TextureFormat.BGRA8).internalFormat());
		assertEquals(Gl.GL_BGRA, GlFormats.pixelFormat(TextureFormat.BGRA8).format());
		assertEquals(Gl.GL_HALF_FLOAT, GlFormats.pixelFormat(TextureFormat.RGBA16F).type());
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
		assertEquals(Gl.GL_TEXTURE_2D, GlFormats.target(TextureKind.TEXTURE_2D));
		assertEquals(Gl.GL_TEXTURE_2D_ARRAY, GlFormats.target(TextureKind.TEXTURE_2D_ARRAY));
		assertEquals(Gl.GL_TEXTURE_CUBE_MAP, GlFormats.target(TextureKind.CUBE));
		for (final Topology topology : Topology.values()) {
			assertTrue(GlFormats.primitive(topology) >= Gl.GL_POINTS && GlFormats.primitive(topology) <= Gl.GL_TRIANGLE_FAN, topology.toString());
		}
		assertEquals(Gl.GL_TRIANGLE_FAN, GlFormats.primitive(Topology.TRIANGLE_FAN));
	}

	@Test
	void samplerFilters() {
		assertEquals(Gl.GL_LINEAR, GlFormats.minFilter(Filter.LINEAR, MipFilter.NONE));
		assertEquals(Gl.GL_NEAREST, GlFormats.minFilter(Filter.NEAREST, MipFilter.NONE));
		assertEquals(Gl.GL_LINEAR_MIPMAP_LINEAR, GlFormats.minFilter(Filter.LINEAR, MipFilter.LINEAR));
		assertEquals(Gl.GL_LINEAR_MIPMAP_NEAREST, GlFormats.minFilter(Filter.LINEAR, MipFilter.NEAREST));
		assertEquals(Gl.GL_NEAREST_MIPMAP_LINEAR, GlFormats.minFilter(Filter.NEAREST, MipFilter.LINEAR));
		assertArrayEquals(new float[] { 1f, 1f, 1f, 1f }, GlFormats.borderColor(BorderColor.OPAQUE_WHITE));
		assertEquals(Gl.GL_LEQUAL, GlFormats.compare(org.atriasoft.gale.render.CompareFunc.LEQUAL));
	}

	@Test
	void blendCullAndVertexFormats() {
		assertEquals(Gl.GL_MAX, GlFormats.blendOp(BlendOp.MAX));
		assertEquals(Gl.GL_FRONT, GlFormats.cullFace(CullMode.FRONT));
		assertThrows(IllegalArgumentException.class, () -> GlFormats.cullFace(CullMode.NONE));
		final GlFormats.AttributeFormat colour = GlFormats.attribute(VertexFormat.UNORM8X4);
		assertEquals(4, colour.size());
		assertEquals(Gl.GL_UNSIGNED_BYTE, colour.type());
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
		assertEquals(UniformType.MAT4, GlFormats.uniformType(Gl.GL_FLOAT_MAT4));
		assertEquals(UniformType.VEC3, GlFormats.uniformType(Gl.GL_FLOAT_VEC3));
		assertEquals(UniformType.BOOL, GlFormats.uniformType(Gl.GL_BOOL));
		assertNull(GlFormats.uniformType(Gl.GL_SAMPLER_2D));
		assertEquals(TextureKind.TEXTURE_2D, GlFormats.samplerKind(Gl.GL_SAMPLER_2D_SHADOW));
		assertTrue(GlFormats.isShadowSampler(Gl.GL_SAMPLER_2D_SHADOW));
		assertEquals(TextureKind.CUBE, GlFormats.samplerKind(Gl.GL_SAMPLER_CUBE));
		assertNull(GlFormats.samplerKind(Gl.GL_FLOAT_VEC2));
	}

	@Test
	void rgbIsWidenedToRgba() {
		assertArrayEquals(new byte[] { 1, 2, 3, (byte) 255, 4, 5, 6, (byte) 255 }, GlFormats.widenRgbToRgba(new byte[] { 1, 2, 3, 4, 5, 6 }));
		assertThrows(IllegalArgumentException.class, () -> GlFormats.widenRgbToRgba(new byte[4]));
	}
}
