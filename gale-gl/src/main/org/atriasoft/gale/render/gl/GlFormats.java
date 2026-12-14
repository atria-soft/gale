package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BorderColor;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.Wrap;
import org.atriasoft.gale.render.gl.ffi.Gl;

/**
 * The tables between the neutral API and OpenGL constants (RENDER_API.md section 3). Pure: nothing here calls
 * OpenGL, the constants are compile-time values.
 */
public final class GlFormats {
	private GlFormats() {
	}

	/**
	 * How a format is stored and how pixels are sent to it.
	 * @param internalFormat sized internal format (glTextureStorage2D)
	 * @param format pixel format of an upload
	 * @param type pixel type of an upload
	 */
	public record PixelFormat(int internalFormat, int format, int type) {
	}

	/**
	 * The OpenGL storage of a format. DEPTH24 is GL_DEPTH_COMPONENT24, which every OpenGL 4.5 implementation has (it is
	 * Vulkan that may have to use D32F instead). BGRA8 is stored as RGBA8 and uploaded as GL_BGRA.
	 * @param format a format of the API
	 * @return the internal format and the pixel format and type of an upload (depth formats take no upload: 0, 0)
	 */
	public static PixelFormat pixelFormat(final TextureFormat format) {
		return switch (format) {
			case RGBA8 -> new PixelFormat(Gl.GL_RGBA8, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE);
			case RGBA8_SRGB -> new PixelFormat(Gl.GL_SRGB8_ALPHA8, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE);
			case BGRA8 -> new PixelFormat(Gl.GL_RGBA8, Gl.GL_BGRA, Gl.GL_UNSIGNED_BYTE);
			case R8 -> new PixelFormat(Gl.GL_R8, Gl.GL_RED, Gl.GL_UNSIGNED_BYTE);
			case RG8 -> new PixelFormat(Gl.GL_RG8, Gl.GL_RG, Gl.GL_UNSIGNED_BYTE);
			case RGBA16F -> new PixelFormat(Gl.GL_RGBA16F, Gl.GL_RGBA, Gl.GL_HALF_FLOAT);
			case R32F -> new PixelFormat(Gl.GL_R32F, Gl.GL_RED, Gl.GL_FLOAT);
			case DEPTH16 -> new PixelFormat(Gl.GL_DEPTH_COMPONENT16, 0, 0);
			case DEPTH24 -> new PixelFormat(Gl.GL_DEPTH_COMPONENT24, 0, 0);
			case DEPTH32F -> new PixelFormat(Gl.GL_DEPTH_COMPONENT32F, 0, 0);
			case DEPTH24_STENCIL8 -> new PixelFormat(Gl.GL_DEPTH24_STENCIL8, 0, 0);
		};
	}

	/**
	 * The format of the API of an OpenGL internal format (an attachment of a framebuffer).
	 * @param internalFormat the internal format
	 * @return the format, null when the API has none for it
	 */
	public static TextureFormat fromInternalFormat(final int internalFormat) {
		for (final TextureFormat format : TextureFormat.values()) {
			if (format != TextureFormat.BGRA8 && GlFormats.pixelFormat(format).internalFormat() == internalFormat) {
				return format;
			}
		}
		return null;
	}

	/**
	 * The texture target of a kind.
	 * @param kind the kind
	 * @return GL_TEXTURE_2D, GL_TEXTURE_2D_ARRAY or GL_TEXTURE_CUBE_MAP
	 */
	public static int target(final TextureKind kind) {
		return switch (kind) {
			case TEXTURE_2D -> Gl.GL_TEXTURE_2D;
			case TEXTURE_2D_ARRAY -> Gl.GL_TEXTURE_2D_ARRAY;
			case CUBE -> Gl.GL_TEXTURE_CUBE_MAP;
		};
	}

	/**
	 * Tell if a texture is a renderbuffer in OpenGL: an attachment that is neither sampled nor a copy target (every
	 * multisample target, the depth of a pass nobody reads), RENDER_API.md section 3.
	 * @param desc the texture
	 * @return true for a renderbuffer, false for a texture object
	 */
	public static boolean isRenderbuffer(final TextureDesc desc) {
		return desc.kind() == TextureKind.TEXTURE_2D && !desc.usage().contains(TextureUsage.SAMPLED)
				&& !desc.usage().contains(TextureUsage.TRANSFER_DST)
				&& (desc.usage().contains(TextureUsage.COLOR_TARGET) || desc.usage().contains(TextureUsage.DEPTH_TARGET));
	}

	/**
	 * The primitive of a topology.
	 * @param topology the topology
	 * @return GL_POINTS, GL_LINES, GL_LINE_STRIP, GL_TRIANGLES, GL_TRIANGLE_STRIP or GL_TRIANGLE_FAN
	 */
	public static int primitive(final Topology topology) {
		return switch (topology) {
			case POINTS -> Gl.GL_POINTS;
			case LINES -> Gl.GL_LINES;
			case LINE_STRIP -> Gl.GL_LINE_STRIP;
			case TRIANGLES -> Gl.GL_TRIANGLES;
			case TRIANGLE_STRIP -> Gl.GL_TRIANGLE_STRIP;
			case TRIANGLE_FAN -> Gl.GL_TRIANGLE_FAN;
		};
	}

	/**
	 * The type of an index buffer.
	 * @param type the index type
	 * @return GL_UNSIGNED_SHORT or GL_UNSIGNED_INT
	 */
	public static int indexType(final IndexType type) {
		return type == IndexType.UINT16 ? Gl.GL_UNSIGNED_SHORT : Gl.GL_UNSIGNED_INT;
	}

	/**
	 * Size of an index.
	 * @param type the index type
	 * @return 2 or 4
	 */
	public static int indexSize(final IndexType type) {
		return type == IndexType.UINT16 ? 2 : 4;
	}

	/**
	 * A comparison function.
	 * @param func the function
	 * @return GL_LESS...
	 */
	public static int compare(final CompareFunc func) {
		return switch (func) {
			case NEVER -> Gl.GL_NEVER;
			case LESS -> Gl.GL_LESS;
			case EQUAL -> Gl.GL_EQUAL;
			case LEQUAL -> Gl.GL_LEQUAL;
			case GREATER -> Gl.GL_GREATER;
			case NOTEQUAL -> Gl.GL_NOTEQUAL;
			case GEQUAL -> Gl.GL_GEQUAL;
			case ALWAYS -> Gl.GL_ALWAYS;
		};
	}

	/**
	 * A blend operation.
	 * @param op the operation
	 * @return GL_FUNC_ADD...
	 */
	public static int blendOp(final BlendOp op) {
		return switch (op) {
			case ADD -> Gl.GL_FUNC_ADD;
			case SUBTRACT -> Gl.GL_FUNC_SUBTRACT;
			case REVERSE_SUBTRACT -> Gl.GL_FUNC_REVERSE_SUBTRACT;
			case MIN -> Gl.GL_MIN;
			case MAX -> Gl.GL_MAX;
		};
	}

	/**
	 * The face glCullFace culls.
	 * @param mode FRONT or BACK
	 * @return GL_FRONT or GL_BACK
	 */
	public static int cullFace(final CullMode mode) {
		if (mode == CullMode.NONE) {
			throw new IllegalArgumentException("NONE culls nothing: the flag is off");
		}
		return mode == CullMode.FRONT ? Gl.GL_FRONT : Gl.GL_BACK;
	}

	/**
	 * The winding of a front face.
	 * @param frontFace the winding
	 * @return GL_CCW or GL_CW
	 */
	public static int frontFace(final FrontFace frontFace) {
		return frontFace == FrontFace.CCW ? Gl.GL_CCW : Gl.GL_CW;
	}

	/**
	 * The minification filter of a sampler.
	 * @param min filter inside a level
	 * @param mip filter between levels
	 * @return GL_NEAREST, GL_LINEAR or one of the four mipmap filters
	 */
	public static int minFilter(final Filter min, final MipFilter mip) {
		return switch (mip) {
			case NONE -> min == Filter.NEAREST ? Gl.GL_NEAREST : Gl.GL_LINEAR;
			case NEAREST -> min == Filter.NEAREST ? Gl.GL_NEAREST_MIPMAP_NEAREST : Gl.GL_LINEAR_MIPMAP_NEAREST;
			case LINEAR -> min == Filter.NEAREST ? Gl.GL_NEAREST_MIPMAP_LINEAR : Gl.GL_LINEAR_MIPMAP_LINEAR;
		};
	}

	/**
	 * The magnification filter of a sampler.
	 * @param mag the filter
	 * @return GL_NEAREST or GL_LINEAR
	 */
	public static int magFilter(final Filter mag) {
		return mag == Filter.NEAREST ? Gl.GL_NEAREST : Gl.GL_LINEAR;
	}

	/**
	 * A wrap mode.
	 * @param wrap the mode
	 * @return GL_REPEAT...
	 */
	public static int wrap(final Wrap wrap) {
		return switch (wrap) {
			case REPEAT -> Gl.GL_REPEAT;
			case MIRRORED_REPEAT -> Gl.GL_MIRRORED_REPEAT;
			case CLAMP_TO_EDGE -> Gl.GL_CLAMP_TO_EDGE;
			case CLAMP_TO_BORDER -> Gl.GL_CLAMP_TO_BORDER;
		};
	}

	/**
	 * A border colour.
	 * @param border the colour
	 * @return red, green, blue, alpha
	 */
	public static float[] borderColor(final BorderColor border) {
		return switch (border) {
			case TRANSPARENT_BLACK -> new float[] { 0f, 0f, 0f, 0f };
			case OPAQUE_BLACK -> new float[] { 0f, 0f, 0f, 1f };
			case OPAQUE_WHITE -> new float[] { 1f, 1f, 1f, 1f };
		};
	}

	/**
	 * How a vertex attribute is declared to OpenGL.
	 * @param size number of components
	 * @param type component type (GL_FLOAT, GL_INT, GL_UNSIGNED_INT, GL_UNSIGNED_BYTE)
	 * @param normalized true to map integers to [0, 1] (floats attributes only)
	 * @param integer true for glVertexArrayAttribIFormat (the shader reads ints)
	 */
	public record AttributeFormat(int size, int type, boolean normalized, boolean integer) {
	}

	/**
	 * The OpenGL declaration of a vertex format.
	 * @param format the format
	 * @return its declaration
	 */
	public static AttributeFormat attribute(final VertexFormat format) {
		return switch (format) {
			case FLOAT -> new AttributeFormat(1, Gl.GL_FLOAT, false, false);
			case FLOAT2 -> new AttributeFormat(2, Gl.GL_FLOAT, false, false);
			case FLOAT3 -> new AttributeFormat(3, Gl.GL_FLOAT, false, false);
			case FLOAT4 -> new AttributeFormat(4, Gl.GL_FLOAT, false, false);
			case UNORM8X4 -> new AttributeFormat(4, Gl.GL_UNSIGNED_BYTE, true, false);
			case INT -> new AttributeFormat(1, Gl.GL_INT, false, true);
			case INT2 -> new AttributeFormat(2, Gl.GL_INT, false, true);
			case INT3 -> new AttributeFormat(3, Gl.GL_INT, false, true);
			case INT4 -> new AttributeFormat(4, Gl.GL_INT, false, true);
			case UINT -> new AttributeFormat(1, Gl.GL_UNSIGNED_INT, false, true);
		};
	}

	/**
	 * The type of a GL active uniform or attribute (what glGetActiveUniform gives), for the reflection of a legacy
	 * program.
	 * @param glType a GL type constant
	 * @return the matching type, null when the API has none (doubles, 3D samplers...)
	 */
	public static UniformType uniformType(final int glType) {
		return switch (glType) {
			case Gl.GL_FLOAT -> UniformType.FLOAT;
			case Gl.GL_FLOAT_VEC2 -> UniformType.VEC2;
			case Gl.GL_FLOAT_VEC3 -> UniformType.VEC3;
			case Gl.GL_FLOAT_VEC4 -> UniformType.VEC4;
			case Gl.GL_INT -> UniformType.INT;
			case Gl.GL_INT_VEC2 -> UniformType.IVEC2;
			case Gl.GL_INT_VEC3 -> UniformType.IVEC3;
			case Gl.GL_INT_VEC4 -> UniformType.IVEC4;
			case Gl.GL_UNSIGNED_INT -> UniformType.UINT;
			case Gl.GL_BOOL -> UniformType.BOOL;
			case Gl.GL_FLOAT_MAT3 -> UniformType.MAT3;
			case Gl.GL_FLOAT_MAT4 -> UniformType.MAT4;
			default -> null;
		};
	}

	/**
	 * The kind of texture a GL sampler type reads.
	 * @param glType a sampler type (GL_SAMPLER_2D...)
	 * @return the kind, null when the type is not a sampler of the API
	 */
	public static TextureKind samplerKind(final int glType) {
		return switch (glType) {
			case Gl.GL_SAMPLER_2D, Gl.GL_SAMPLER_2D_SHADOW -> TextureKind.TEXTURE_2D;
			case Gl.GL_SAMPLER_CUBE -> TextureKind.CUBE;
			case Gl.GL_SAMPLER_2D_ARRAY, Gl.GL_SAMPLER_2D_ARRAY_SHADOW -> TextureKind.TEXTURE_2D_ARRAY;
			default -> null;
		};
	}

	/**
	 * Tell if a GL sampler type compares (sampler2DShadow).
	 * @param glType a sampler type
	 * @return true for the shadow samplers
	 */
	public static boolean isShadowSampler(final int glType) {
		return glType == Gl.GL_SAMPLER_2D_SHADOW || glType == Gl.GL_SAMPLER_2D_ARRAY_SHADOW;
	}

	/**
	 * Widen RGB pixels to RGBA8 (alpha 255): the API has no RGB8 (RENDER_API.md section 2.3), a caller with RGB data
	 * widens it before the upload.
	 * @param rgb tightly packed RGB bytes
	 * @return tightly packed RGBA bytes, 4/3 of the size
	 */
	public static byte[] widenRgbToRgba(final byte[] rgb) {
		if (rgb.length % 3 != 0) {
			throw new IllegalArgumentException("RGB data is a multiple of 3 bytes, got " + rgb.length);
		}
		final byte[] rgba = new byte[rgb.length / 3 * 4];
		for (int pixel = 0, in = 0, out = 0; pixel < rgb.length / 3; pixel++) {
			rgba[out++] = rgb[in++];
			rgba[out++] = rgb[in++];
			rgba[out++] = rgb[in++];
			rgba[out++] = (byte) 0xFF;
		}
		return rgba;
	}
}
