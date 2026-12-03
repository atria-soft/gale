package org.atriasoft.gale.backend3d;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector3i;
import org.atriasoft.etk.math.Vector4f;
import org.atriasoft.gale.render.gl.GlStateCache;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The OpenGL facade: static calls over the global OpenGL state of the render thread, with what gale knows of it ({@link GlState},
 * shared with the OpenGL device of the render API: {@code GlStateCache.shared()}, its draws give the state back to the facade).
 * <p>
 * It follows the render backend of the window ({@link FacadeMode}, RENDER_API.md section 4): it calls OpenGL under the OpenGL
 * backend; under the null backend it calls nothing but still tracks what it is told, and its queries give sane defaults (names
 * that are never 0, a complete framebuffer, a linked program, active locations, a blank image), so that an application built on
 * it runs headless; under any other API (Vulkan) every entry throws {@link IllegalStateException}. Inside a pass of the render
 * API, binding another framebuffer than the pass's, or deleting the pass's, is refused.
 * @deprecated new code draws through the render API ({@link org.atriasoft.gale.render.RenderDevice}: frames, passes, pipelines);
 *             legacy code that meets it goes through {@code org.atriasoft.gale.render.gl.GlInterop}. The facade and GlInterop go at
 *             the end of lot R4 (gale/doc/RENDER_BACKENDS.md), and a ratchet in each module counts their uses.
 */
@Deprecated
public class OpenGL {
	static final Logger LOGGER = LoggerFactory.getLogger(OpenGL.class);

	public enum ClearFlag {
		clearFlag_colorBuffer, // !< Indicates the buffers currently enabled for color writing.
		clearFlag_depthBuffer, // !< Indicates the depth buffer.
		clearFlag_stencilBuffer // !< Indicates the stencil buffer.
	}
	
	// We map all the flag, but not all is supported by all platform...
	public enum Flag {
		flag_blend, // !< If enabled, blend the computed fragment color values with the values in the color buffers. See glBlendFunc.
		flag_clipDistanceI, // !< If enabled, clip geometry against user-defined half space i.
		flag_colorLogigOP, // !< If enabled, apply the currently selected logical operation to the computed
		// fragment color and color buffer values. See glLogicOp.
		flag_cullFace, // !< If enabled, cull polygons based on their winding in window coordinates.
		// See glCullFace.
		flag_debugOutput, // !< If enabled, debug messages are produced by a debug context. When disabled,
		// the debug message log is silenced. Note that in a non-debug context, very
		// few, if any messages might be produced, even when GLDEBUGOUTPUT is enabled.
		flag_debugOutputSynchronous, // !< If enabled, debug messages are produced synchronously by a debug context.
		// If disabled, debug messages may be produced asynchronously. In particular,
		// they may be delayed relative to the execution of GL commands, and the debug
		// callback function may be called from a thread other than that in which the
		// commands are executed. See glDebugMessageCallback.
		flag_depthClamp, // !< If enabled, the -wcdzcdwc plane equation is ignored by view volume
		// clipping (effectively, there is no near or far plane clipping). See
		// glDepthRange.
		flag_depthTest, // !< If enabled, do depth comparisons and update the depth buffer. Note that
		// even if the depth buffer exists and the depth mask is non-zero, the depth
		// buffer is not updated if the depth test is disabled. See glDepthFunc and glDepthRange.
		flag_dither, // !< If enabled, dither color components or indices before they are written to the color buffer.
		flag_framebufferSRGB, // !< If enabled and the value of GLFRAMEBUFFERATTACHMENTCOLORENCODING for the
		// framebuffer attachment corresponding to the destination buffer is GLSRGB, the
		// R, G, and B destination color values (after conversion from fixed-point to
		// floating-point) are considered to be encoded for the sRGB color space and
		// hence are linearized prior to their use in blending.
		flag_lineSmooth, // !< If enabled, draw lines with correct filtering. Otherwise, draw aliased
		// lines. See glLineWidth.
		flag_multisample, // !< If enabled, use multiple fragment samples in computing the final color of
		// a pixel. See glSampleCoverage.
		flag_polygonOffsetFill, // !< If enabled, and if the polygon is rendered in GLFILL mode, an offset is
		// added to depth values of a polygon's fragments before the depth comparison is
		// performed. See glPolygonOffset.
		flag_polygonOffsetLine, // !< If enabled, and if the polygon is rendered in GLLINE mode, an offset is
		// added to depth values of a polygon's fragments before the depth comparison is
		// performed. See glPolygonOffset.
		flag_polygonOffsetPoint, // !< If enabled, an offset is added to depth values of a polygon's fragments
		// before the depth comparison is performed, if the polygon is rendered in
		// GLPOINT mode. See glPolygonOffset.
		flag_polygonSmooth, // !< If enabled, draw polygons with proper filtering. Otherwise, draw aliased
		// polygons. For correct antialiased polygons, an alpha buffer is needed and the
		// polygons must be sorted front to back.
		flag_primitiveRestart, // !< enables primitive restarting. If enabled, any one of the draw commands
		// which transfers a set of generic attribute array elements to the GL will
		// restart the primitive when the index of the vertex is equal to the primitive
		// restart index. See glPrimitiveRestartIndex.
		flag_primitiveRestartFixedIndex, // !< enables primitive restarting with a fixed index. If enabled, any one of
		// the draw commands which transfers a set of generic attribute array
		// elements to the GL will restart the primitive when the index of the
		// vertex is equal to the fixed primitive index for the specified index
		// type. The fixed index is equal to 2n1 where n is equal to 8 for
		// GLUNSIGNEDBYTE, 16 for GLUNSIGNEDSHORT and 32 for GLUNSIGNEDINT.
		flag_sampleAlphaToCoverage, // !< If enabled, compute a temporary coverage value where each bit is
		// determined by the alpha value at the corresponding sample location. The
		// temporary coverage value is then ANDed with the fragment coverage value.
		flag_sampleAlphaToOne, // !< If enabled, each sample alpha value is replaced by the maximum
		// representable alpha value.
		flag_sampleCoverage, // !< If enabled, the fragment's coverage is ANDed with the temporary coverage
		// value. If GLSAMPLECOVERAGEINVERT is set to GLTRUE, invert the coverage value.
		// See glSampleCoverage.
		flag_sampleShading, // !< If enabled, the active fragment shader is run once for each covered
		// sample, or at fraction of this rate as determined by the current value of
		// GLMINSAMPLESHADINGVALUE. See glMinSampleShading.
		flag_sampleMask, // !< If enabled, the sample coverage mask generated for a fragment during
		// rasterization will be ANDed with the value of GLSAMPLEMASKVALUE before
		// shading occurs. See glSampleMaski.
		flag_scissorTest, // !< If enabled, discard fragments that are outside the scissor rectangle. See
		// glScissor.
		flag_stencilTest, // !< If enabled, do stencil testing and update the stencil buffer. See
		// glStencilFunc and glStencilOp. GLTEXTURECUBEMAPSEAMLESS = 1+0, //!< If
		// enabled, cubemap textures are sampled such that when linearly sampling from
		// the border between two adjacent faces, texels from both faces are used to
		// generate the final sample value. When disabled, texels from only a single
		// face are used to ruct the final sample value.
		flag_programPointSize, // !< If enabled and a vertex or geometry shader is active, then the derived
		// point size is taken from the (potentially clipped) shader builtin
		// gthis.PointSize and clamped to the implementation-dependent point size range.
		flag_texture2D, // !<
		flag_alphaTest, // !<
		flag_fog, flag_back
	}
	
	public enum RenderMode {
		POINT, LINE, LINE_STRIP, // !< Not supported in GALE (TODO Later)
		LINE_LOOP, TRIANGLE, TRIANGLE_STRIP, // !< Not supported in GALE (TODO Later)
		TRIANGLE_FAN, // !< Not supported in GALE (TODO Later)
		QUAD, // !< Not supported in OpenGL-ES2
		QUAD_STRIP, // !< Not supported in OpenGL-ES2
		POLYGON // !< Not supported in OpenGL-ES2
	}
	
	/* Shader wrapping : */
	public enum ShaderType {
		VERTEX, FRAGMENT
	}
	
	public static class StateFlag {
		public boolean current = false;
		public boolean mustBeSet = false;
	}
	
	public enum Usage {
		streamDraw, staticDraw, dynamicDraw
	}
	
	private static final int[] TEXTURE_ID_BINDING = { GL13.GL_TEXTURE0, GL13.GL_TEXTURE1, GL13.GL_TEXTURE2,
			GL13.GL_TEXTURE3, GL13.GL_TEXTURE4, GL13.GL_TEXTURE5, GL13.GL_TEXTURE6, GL13.GL_TEXTURE7, GL13.GL_TEXTURE8,
			GL13.GL_TEXTURE9, GL13.GL_TEXTURE10, GL13.GL_TEXTURE11, GL13.GL_TEXTURE12, GL13.GL_TEXTURE13,
			GL13.GL_TEXTURE14, GL13.GL_TEXTURE15, GL13.GL_TEXTURE16, GL13.GL_TEXTURE17, GL13.GL_TEXTURE18,
			GL13.GL_TEXTURE19, GL13.GL_TEXTURE20, GL13.GL_TEXTURE21, GL13.GL_TEXTURE22, GL13.GL_TEXTURE23,
			GL13.GL_TEXTURE24, GL13.GL_TEXTURE25, GL13.GL_TEXTURE26, GL13.GL_TEXTURE27, GL13.GL_TEXTURE28,
			GL13.GL_TEXTURE29, GL13.GL_TEXTURE30, GL13.GL_TEXTURE31 };
	
	public static final int GL_RGB = GL11.GL_RGB;
	
	public static final int GL_RGBA = GL11.GL_RGBA;
	public static final int GL_UNSIGNED_BYTE = GL11.GL_UNSIGNED_BYTE;
	
	public static final int GL_TEXTURE_2D = GL11.GL_TEXTURE_2D;
	
	static final boolean DEBUG = false; // TODO externalize this ...

	static final boolean CHECKERROROPENGL = false; // TODO externalize this ...

	static final boolean DIRECT_MODE = false; // TODO externalize this ...;
	
	private static final List<Matrix4f> MATRIX_LIST = new ArrayList<>();
	
	private static Matrix4f matrixCamera = Matrix4f.IDENTITY;
	
	/** What gale knows of the OpenGL state, shared with the OpenGL backend of the render API (see {@link GlStateCache}). */
	private static final GlStateCache CACHE = GlStateCache.shared();
	/** The part of it the facade sets: updated each time the facade sets one (see {@link GlState}). The program in use is in it too. */
	private static final GlState STATE = OpenGL.CACHE.tracker();
	private static final Map<RenderMode, Integer> CONVERT_RENDER_MODE = Map.of(RenderMode.POINT, GL11.GL_POINTS,
			RenderMode.LINE, GL11.GL_LINES, RenderMode.LINE_STRIP, GL11.GL_LINE_STRIP, RenderMode.LINE_LOOP,
			GL11.GL_LINE_LOOP, RenderMode.TRIANGLE, GL11.GL_TRIANGLES, RenderMode.TRIANGLE_STRIP,
			GL11.GL_TRIANGLE_STRIP, RenderMode.TRIANGLE_FAN, GL11.GL_TRIANGLE_FAN, RenderMode.QUAD, GL11.GL_QUADS,
			RenderMode.QUAD_STRIP, GL11.GL_QUAD_STRIP, RenderMode.POLYGON, GL11.GL_POLYGON);
	
	private static final Map<Flag, Integer> BASIC_FLAG;
	private static boolean flagsStatesChange = false;
	
	/** The flags asked for and applied, shared with the render API: one {@link StateFlag} per flag. */
	private static final Map<Flag, StateFlag> FLAGS_STATES = OpenGL.CACHE.flagStates();
	public static Map<Usage, Integer> convertUsage;
	static {
		BASIC_FLAG = new HashMap<>();
		OpenGL.BASIC_FLAG.put(Flag.flag_blend, GL11.GL_BLEND);
		// basicFlag.put(Flag.flag_clipDistanceI, GL_CLIP_DISTANCE0);
		// basicFlag.put(Flag.flag_colorLogigOP, GL_COLOR_LOGIC_OP);
		OpenGL.BASIC_FLAG.put(Flag.flag_cullFace, GL11.GL_CULL_FACE);
		// basicFlag.put(Flag.flag_debugOutput, GLDEBUGOUTPUT);
		// basicFlag.put(Flag.flag_debugOutputSynchronous, GLDEBUGOUTPUTSYNCHRONOUS);
		// basicFlag.put(Flag.flag_depthClamp, GLDEPTHCLAMP);
		OpenGL.BASIC_FLAG.put(Flag.flag_depthTest, GL11.GL_DEPTH_TEST);
		OpenGL.BASIC_FLAG.put(Flag.flag_dither, GL11.GL_DITHER);
		// basicFlag.put(Flag.flag_framebufferSRGB, GLFRAMEBUFFERSRGB);
		// basicFlag.put(Flag.flag_lineSmooth, GLLINESMOOTH);
		// basicFlag.put(Flag.flag_multisample, GLMULTISAMPLE);
		OpenGL.BASIC_FLAG.put(Flag.flag_polygonOffsetFill, GL11.GL_POLYGON_OFFSET_FILL);
		OpenGL.BASIC_FLAG.put(Flag.flag_polygonOffsetLine, GL11.GL_POLYGON_OFFSET_LINE);
		// basicFlag.put(Flag.flag_polygonOffsetPoint, GLPOLYGONOFFSETPOINT);
		// basicFlag.put(Flag.flag_polygonSmooth, GLPOLYGONSMOOTH);
		// basicFlag.put(Flag.flag_primitiveRestart, GLPRIMITIVERESTART);
		// basicFlag.put(Flag.flag_primitiveRestartFixedIndex,
		// GLPRIMITIVERESTARTFIXEDINDEX);
		OpenGL.BASIC_FLAG.put(Flag.flag_sampleAlphaToCoverage, GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
		// basicFlag.put(Flag.flag_sampleAlphaToOne, GLSAMPLEALPHATOONE);
		OpenGL.BASIC_FLAG.put(Flag.flag_sampleCoverage, GL13.GL_SAMPLE_COVERAGE);
		// basicFlag.put(Flag.flag_sampleShading, GLSAMPLESHADING);
		// basicFlag.put(Flag.flag_sampleMask, GLSAMPLEMASK);
		OpenGL.BASIC_FLAG.put(Flag.flag_scissorTest, GL11.GL_SCISSOR_TEST);
		OpenGL.BASIC_FLAG.put(Flag.flag_stencilTest, GL11.GL_STENCIL_TEST);
		// basicFlag.put(Flag.flag_programPointSize, GLPROGRAMPOINTSIZE);
		OpenGL.BASIC_FLAG.put(Flag.flag_texture2D, GL11.GL_TEXTURE_2D);
		// basicFlag.put(Flag.flag_alphaTest, GLALPHATEST);
		// basicFlag.put(Flag.flag_fog, GLFOG);
		OpenGL.BASIC_FLAG.put(Flag.flag_back, GL11.GL_BACK);
		OpenGL.convertUsage = new HashMap<>();
		OpenGL.convertUsage.put(Usage.streamDraw, GL15.GL_STREAM_DRAW);
		OpenGL.convertUsage.put(Usage.staticDraw, GL15.GL_STATIC_DRAW);
		OpenGL.convertUsage.put(Usage.dynamicDraw, GL15.GL_DYNAMIC_DRAW);
	}
	private static final Map<Long, Boolean> THREAD_HAS_CONTEXT = new HashMap<>();
	private static final Map<ClearFlag, Integer> BASIC_FLAG_CLEAR = Map.of(ClearFlag.clearFlag_colorBuffer,
			GL11.GL_COLOR_BUFFER_BIT, ClearFlag.clearFlag_depthBuffer, GL11.GL_DEPTH_BUFFER_BIT,
			ClearFlag.clearFlag_stencilBuffer, GL11.GL_STENCIL_BUFFER_BIT);
	/** The names the facade gives under the null backend, where no OpenGL makes them: never 0, never twice. */
	private static final AtomicInteger NULL_NAMES = new AtomicInteger();
	/** What {@link #maxSamples()} says under the null backend: the least OpenGL 3.0 guarantees. */
	private static final int NULL_MAX_SAMPLES = 4;

	/** @return a name for an object made under the null backend: never 0 */
	private static int nullName() {
		return OpenGL.NULL_NAMES.incrementAndGet();
	}

	/**
	 * enable Texture on the system
	 * @param textureID Id of the texture 0 .. 13
	 */
	public static void activeTexture(final int textureID) {
		final boolean gl = FacadeMode.callsGl();
		if (gl) {
			OpenGL.handBack();
		}
		if (OpenGL.STATE.getProgram() >= 0) {
			if (gl) {
				GL13.glActiveTexture(OpenGL.TEXTURE_ID_BINDING[textureID]);
			}
			OpenGL.STATE.setActiveTexture(textureID);
			OpenGL.checkGlError("glActiveTexture");
		} else {
			LOGGER.warn("activeTexture({}): programId={} < 0, skipping glActiveTexture call!", textureID, OpenGL.STATE.getProgram());
		}
	}
	
	public static void bindBuffer(final int bufferId) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, bufferId);
		OpenGL.checkGlError("glBindBuffer");
	}
	
	/**
	 * Bind a texture 2D on the active texture unit (see {@link #activeTexture(int)}).
	 * @param texId OpenGL texture name, 0 for none
	 */
	public static void bindTexture2D(final int texId) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
		}
		OpenGL.STATE.setTexture2D(texId);
	}

	/**
	 * Bind a cubemap texture.
	 * @param texId OpenGL texture name
	 */
	public static void bindTextureCubeMap(final int texId) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, texId);
		}
		OpenGL.CACHE.cubeTextureSet(texId);
	}

	/**
	 * Upload pixel data for one face of a cubemap texture.
	 * @param face   One of GL_TEXTURE_CUBE_MAP_POSITIVE_X, etc.
	 * @param level  Mipmap level
	 * @param internalFormat Internal format (e.g. GL_RGBA)
	 * @param width  Width in pixels
	 * @param height Height in pixels
	 * @param border Border (must be 0)
	 * @param format Pixel data format (e.g. GL_RGBA)
	 * @param type   Pixel data type (e.g. GL_UNSIGNED_BYTE)
	 * @param data   Raw pixel data
	 */
	public static void glTexImage2DCubeMapFace(
			final int face,
			final int level,
			final int internalFormat,
			final int width,
			final int height,
			final int border,
			final int format,
			final int type,
			final byte[] data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final ByteBuffer dataBuffer = ByteBuffer.allocateDirect(data.length);
		for (final byte element : data) {
			dataBuffer.put(element);
		}
		dataBuffer.flip();
		GL11.glTexImage2D(face, level, internalFormat, width, height, border, format, type, dataBuffer);
	}

	/**
	 * Set cubemap texture filtering to linear.
	 */
	public static void setTextureCubeMapFilterLinear() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
		GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
	}

	/**
	 * Set cubemap texture wrapping to clamp-to-edge.
	 */
	public static void setTextureCubeMapWrapClampToEdge() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
		GL11.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
	}

	/**
	 * Force active texture unit without checking programId.
	 * Use this for texture updates outside of rendering context.
	 * @param textureID Id of the texture 0 .. 13
	 */
	public static void forceActiveTexture(final int textureID) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL13.glActiveTexture(OpenGL.TEXTURE_ID_BINDING[textureID]);
		}
		OpenGL.STATE.setActiveTexture(textureID);
		OpenGL.checkGlError("glActiveTexture (forced)");
	}
	
	public static void blendFuncAuto() {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
		}
		OpenGL.STATE.setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
	}

	public static void blendFunc(final int sfactor, final int dfactor) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glBlendFunc(sfactor, dfactor);
		}
		OpenGL.STATE.setBlendFunc(BlendFactor.fromGl(sfactor), BlendFactor.fromGl(dfactor));
		OpenGL.checkGlError("glBlendFunc");
	}

	public static void bufferData(final Color[] data, final Usage usage) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final FloatBuffer buffer = OpenGL.storeDataInFloatBuffer(data);
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, OpenGL.convertUsage.get(usage));
		OpenGL.checkGlError("glBufferData");
	}
	
	public static void bufferData(final float[] data, final Usage usage) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final FloatBuffer buffer = OpenGL.storeDataInFloatBuffer(data);
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, OpenGL.convertUsage.get(usage));
		OpenGL.checkGlError("glBufferData");
	}
	
	public static void bufferData(final int[] data, final Usage usage) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final IntBuffer buffer = OpenGL.storeDataInFloatBuffer(data);
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, OpenGL.convertUsage.get(usage));
		OpenGL.checkGlError("glBufferData");
	}
	
	public static void bufferData(final Vector2f[] data, final Usage usage) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final FloatBuffer buffer = OpenGL.storeDataInFloatBuffer(data);
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, OpenGL.convertUsage.get(usage));
		OpenGL.checkGlError("glBufferData");
	}
	
	public static void bufferData(final Vector3f[] data, final Usage usage) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final FloatBuffer buffer = OpenGL.storeDataInFloatBuffer(data);
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, OpenGL.convertUsage.get(usage));
		OpenGL.checkGlError("glBufferData");
	}
	
	public static void checkGlError(final String op) {
		FacadeMode.check();
		//int localLine = Thread.currentThread().getStackTrace()[2].getLineNumber();
		//		if (CHECKERROROPENGL) {
		//			boolean hasError = false;
		//			for (int error = GL11.glGetError(); error != null; error = GL11.glGetError()) {
		//				LOGGER.error("after " + op + "():" + localLine + " glError(" + error + ")");
		//				hasError = true;
		//			}
		//			if (hasError) {
		//				LOGGER.critical("plop");
		//              System.exit(-1);
		//			}
		//			for (GLint error = glGetError(); error; error = glGetError()) {
		//				LOGGER.error("after " + op + "() glError (" + error + ")");
		//			}
		//		}
	}
	
	/**
	 * clear sets the bitplane area of the window to values previously
	 *        selected by clearColor, clearDepth, and clearStencil. Multiple color
	 *        buffers can be cleared simultaneously by selecting more than one
	 *        buffer at a time using drawBuffer. The pixel ownership test, the
	 *        scissor test, dithering, and the buffer writemasks affect the
	 *        operation of clear. The scissor box bounds the cleared region. Alpha
	 *        function, blend function, logical operation, stenciling, texture
	 *        mapping, and depth-buffering are ignored by clear.
	 * @param flag This is the bitwise OR of several values indicating which buffer
	 *              is to be cleared.
	 */
	public static void clear(final ClearFlag flag) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL11.glClear(OpenGL.BASIC_FLAG_CLEAR.get(flag));
		OpenGL.checkGlError("glClear");
	}
	
	/**
	 *  Specifies the clear color value When clear is requested
	 * @param color cleear color of the screen
	 */
	public static void clearColor(final Color color) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glClearColor(color.r(), color.g(), color.b(), color.a());
		}
		OpenGL.STATE.setClearColor(color.r(), color.g(), color.b(), color.a());
		OpenGL.checkGlError("glClearColor");
	}
	
	/**
	 *  Specifies the depth value used when the depth buffer is cleared. The
	 *        initial value is 1.
	 * @param value to set [0..1]
	 */
	public static void clearDepth(final float value) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glClearDepth(value);
		}
		OpenGL.STATE.setClearDepth(value);
		OpenGL.checkGlError("glClearDepth");
	}
	
	
	/**
	 *  Specifies the index used by clear to clear the stencil buffer. s is
	 *        masked with 2 m - 1 , where m is the number of bits in the stencil
	 *        buffer.
	 * @param value
	 */
	public static void clearStencil(final int value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glClearStencil(value);
		OpenGL.checkGlError("glClearStencil");
	}

	/**
	 * Set front and back function and reference value for stencil testing.
	 * @param func Test function (e.g. GL11.GL_ALWAYS, GL11.GL_NOTEQUAL)
	 * @param ref Reference value for the stencil test
	 * @param mask Mask that is ANDed with both the reference value and the stored stencil value
	 */
	public static void stencilFunc(final int func, final int ref, final int mask) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glStencilFunc(func, ref, mask);
		}
		OpenGL.CACHE.stencilFuncSet(func, ref, mask);
		OpenGL.checkGlError("glStencilFunc");
	}

	/**
	 * Set front and back stencil test actions.
	 * @param sfail Action when stencil test fails
	 * @param dpfail Action when stencil passes but depth test fails
	 * @param dppass Action when both stencil and depth test pass
	 */
	public static void stencilOp(final int sfail, final int dpfail, final int dppass) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glStencilOp(sfail, dpfail, dppass);
		}
		OpenGL.CACHE.stencilOpSet(sfail, dpfail, dppass);
		OpenGL.checkGlError("glStencilOp");
	}

	/**
	 * Control the front and back writing of individual bits in the stencil planes.
	 * @param mask Bit mask to enable and disable writing of individual bits in the stencil planes
	 */
	public static void stencilMask(final int mask) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glStencilMask(mask);
		}
		OpenGL.CACHE.stencilMaskSet(mask);
		OpenGL.checkGlError("glStencilMask");
	}

	/**
	 * Bind a vertex array, the cache of the render API knows which one is bound.
	 * @param vertexArray OpenGL vertex array name, 0 for none
	 */
	public static void bindVertexArray(final int vertexArray) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL30.glBindVertexArray(vertexArray);
		}
		OpenGL.CACHE.vertexArraySet(vertexArray);
	}

	/**
	 * Specify the width of rasterized lines.
	 * @param width Line width in pixels
	 */
	public static void lineWidth(final float width) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glLineWidth(width);
		}
		OpenGL.CACHE.lineWidthSet(width);
		OpenGL.checkGlError("glLineWidth");
	}

	// --- Framebuffer Object (FBO) support ---

	public static int glGenFramebuffers() {
		final int fbo = FacadeMode.callsGl() ? GL30.glGenFramebuffers() : OpenGL.nullName();
		OpenGL.CACHE.framebufferGenerated(fbo);
		OpenGL.checkGlError("glGenFramebuffers");
		return fbo;
	}

	public static void bindFramebuffer(final int framebuffer) {
		final boolean gl = FacadeMode.callsGl();
		if (gl) {
			OpenGL.handBack();
		}
		OpenGL.refuseInsideAPass(framebuffer);
		if (gl) {
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
		}
		OpenGL.STATE.setDrawFramebuffer(framebuffer);
		OpenGL.STATE.setReadFramebuffer(framebuffer);
		OpenGL.checkGlError("glBindFramebuffer");
	}

	public static void glFramebufferTexture2D(final int attachment, final int textureId) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, textureId, 0);
		OpenGL.CACHE.framebufferAttached();
		OpenGL.checkGlError("glFramebufferTexture2D");
	}

	public static int glGenRenderbuffers() {
		if (!FacadeMode.callsGl()) {
			return OpenGL.nullName();
		}
		final int rbo = GL30.glGenRenderbuffers();
		OpenGL.checkGlError("glGenRenderbuffers");
		return rbo;
	}

	public static void glBindRenderbuffer(final int renderbuffer) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, renderbuffer);
		OpenGL.CACHE.renderbufferBound(renderbuffer);
		OpenGL.checkGlError("glBindRenderbuffer");
	}

	public static void glRenderbufferStorage(final int internalFormat, final int width, final int height) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, internalFormat, width, height);
		OpenGL.CACHE.renderbufferStorageSet();
		OpenGL.checkGlError("glRenderbufferStorage");
	}

	public static void glFramebufferRenderbuffer(final int attachment, final int renderbuffer) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, attachment, GL30.GL_RENDERBUFFER, renderbuffer);
		OpenGL.CACHE.framebufferAttached();
		OpenGL.checkGlError("glFramebufferRenderbuffer");
	}

	public static boolean checkFramebufferStatus() {
		if (!FacadeMode.callsGl()) {
			return true;
		}
		return GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
	}

	public static void glDeleteFramebuffers(final int framebuffer) {
		final boolean gl = FacadeMode.callsGl();
		if (OpenGL.CACHE.isPassOpen() && framebuffer != 0
				&& (framebuffer == OpenGL.STATE.getDrawFramebuffer() || framebuffer == OpenGL.STATE.getReadFramebuffer())) {
			// OpenGL would bind the framebuffer 0 in its place, to draw to or to read from: a framebuffer change inside the pass
			throw new IllegalStateException("glDeleteFramebuffers(" + framebuffer + "): a pass of the render API is open on it");
		}
		if (gl) {
			GL30.glDeleteFramebuffers(framebuffer);
		}
		OpenGL.CACHE.framebufferDeleted(framebuffer);
		OpenGL.checkGlError("glDeleteFramebuffers");
	}

	public static void glDeleteRenderbuffers(final int renderbuffer) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL30.glDeleteRenderbuffers(renderbuffer);
		OpenGL.CACHE.renderbufferDeleted(renderbuffer);
		OpenGL.checkGlError("glDeleteRenderbuffers");
	}

	// --- Color mask ---

	public static void colorMask(final boolean red, final boolean green, final boolean blue, final boolean alpha) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glColorMask(red, green, blue, alpha);
		}
		OpenGL.CACHE.colorMaskSet(red, green, blue, alpha);
		OpenGL.checkGlError("glColorMask");
	}

	public static boolean deleteBuffers(final int[] buffers) {
		if (!FacadeMode.callsGl()) {
			Arrays.fill(buffers, -1);
			return true;
		}
		if (buffers.length == 0) {
			LOGGER.warn("try to delete vector buffer with size 0");
			return true;
		}
		// TODO Check if we are in the correct thread
		GL15.glDeleteBuffers(buffers);
		OpenGL.checkGlError("glDeleteBuffers");
		Arrays.fill(buffers, -1);
		return true;
	}
	
	/**
	 *  disable Texture on the system
	 * @param flagID The flag requested
	 */
	// TODO rename Disable
	public static void desActiveTexture(final int flagID) {
		FacadeMode.check();
		// if (this.programId >= 0) {
		//
		// }
	}
	
	/**
	 *  disable a flag on the system
	 * @param flagID The flag requested
	 */
	public static void disable(final Flag flagID) {
		// LOGGER.info("Disable : " + flagID);
		FacadeMode.check();
		OpenGL.STATE.setFlag(flagID, false);
		if (OpenGL.DIRECT_MODE) {
			GL11.glDisable(OpenGL.BASIC_FLAG.get(flagID));
			OpenGL.checkGlError("glDisable");
		} else {
			// LOGGER.debug("Disable FLAGS = " + this.flagsStates);
			OpenGL.FLAGS_STATES.get(flagID).mustBeSet = false;
			OpenGL.flagsStatesChange = true;
			// LOGGER.debug(" == >" + this.flagsStates);
		}
	}
	
	/**
	 *  draw a specific array == > this enable mode difference ...
	 */
	public static void drawArrays(final RenderMode mode, final int first, final int count) {
		FacadeMode.check();
		if (OpenGL.STATE.getProgram() >= 0) {
			OpenGL.updateAllFlags();
			if (!FacadeMode.callsGl()) {
				return;
			}
			GL11.glDrawArrays(OpenGL.CONVERT_RENDER_MODE.get(mode), first, count);
			OpenGL.checkGlError("glDrawArrays");
		}
	}
	
	public static void drawElements(final RenderMode mode, final int vertexCount) {
		FacadeMode.check();
		if (OpenGL.STATE.getProgram() >= 0) {
			OpenGL.updateAllFlags();
			if (!FacadeMode.callsGl()) {
				return;
			}
			GL11.glDrawElements(OpenGL.CONVERT_RENDER_MODE.get(mode), vertexCount, GL11.GL_UNSIGNED_INT, 0);
			OpenGL.checkGlError("glDrawElements");
		}
	}
	
	/**
	 *  enable a flag on the system
	 * @param flagID The flag requested
	 */
	public static void enable(final Flag flagID) {
		// LOGGER.info("Enable : " + flagID);
		FacadeMode.check();
		OpenGL.STATE.setFlag(flagID, true);
		if (OpenGL.DIRECT_MODE) {
			GL11.glEnable(OpenGL.BASIC_FLAG.get(flagID));
			OpenGL.checkGlError("glEnable");
		} else {
			// LOGGER.debug("Enable FLAGS = " + this.flagsStates);
			OpenGL.FLAGS_STATES.get(flagID).mustBeSet = true;
			OpenGL.flagsStatesChange = true;
			// LOGGER.debug(" == >" + this.flagsStates);
		}
	}
	
	/**
	 *
	 */
	public static void finish() {
		FacadeMode.check();
		OpenGL.STATE.setProgram(-1);
	}
	
	/**
	 * Read back a rectangle of the framebuffer being displayed (the back buffer of the window, never the object
	 * being rendered to): the image is top-down, {@link BufferedImage#TYPE_INT_ARGB}, with the alpha the
	 * framebuffer holds. Call it on the GL thread, with the context current, at the end of the frame (what a
	 * {@link FrameCapture} does); it waits for the GPU to finish what it draws.
	 * @param x left of the rectangle in pixels (0 = left of the window)
	 * @param y bottom of the rectangle in pixels (0 = bottom of the window, as OpenGL counts)
	 * @param width width in pixels
	 * @param height height in pixels
	 * @return the pixels, flipped so that the first row is the top of the window
	 */
	public static BufferedImage readPixels(final int x, final int y, final int width, final int height) {
		if (!FacadeMode.callsGl()) {
			// nothing drawn: a blank (transparent black) image of the size asked
			return FrameCapture.toImage(new byte[width * height * 4], width, height);
		}
		OpenGL.handBack();
		// The read buffer belongs to each framebuffer: it is queried, set and restored with the framebuffer 0 bound,
		// and only then is the read framebuffer of the caller bound again.
		final int previousReadFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
		final int previousPack = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
		final int previousReadBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
		GL11.glReadBuffer(GL11.GL_BACK);
		GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
		final ByteBuffer buffer = BufferUtils.createByteBuffer(width * height * 4);
		GL11.glReadPixels(x, y, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
		GL11.glReadBuffer(previousReadBuffer);
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);
		GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, previousPack);
		OpenGL.CACHE.packAlignmentSet(previousPack);
		OpenGL.checkGlError("glReadPixels");
		final byte[] rgba = new byte[width * height * 4];
		buffer.get(rgba);
		return FrameCapture.toImage(rgba, width, height);
	}

	/**
	 *
	 */
	public static void flush() {
		final boolean gl = FacadeMode.callsGl();
		OpenGL.STATE.setProgram(-1);
		if (gl) {
			GL11.glFlush();
		}
		// checkGlError("glFlush");
		// LOGGER.info("========================" );
		// LOGGER.info("== FLUSH OPEN GL ==" );
		// LOGGER.info("========================");
	}
	
	public static int genBuffers() {
		if (!FacadeMode.callsGl()) {
			return OpenGL.nullName();
		}
		return GL15.glGenBuffers();
	}
	
	public static boolean genBuffers(final int[] buffers) {
		if (!FacadeMode.callsGl()) {
			for (int iii = 0; iii < buffers.length; iii++) {
				buffers[iii] = OpenGL.nullName();
			}
			return false;
		}
		if (buffers.length == 0) {
			LOGGER.warn("try to generate vector buffer with size 0");
			return true;
		}
		LOGGER.debug("Create N={} Buffer", buffers.length);
		GL15.glGenBuffers(buffers);
		OpenGL.checkGlError("glGenBuffers");
		boolean hasError = false;
		for (int iii = 0; iii < buffers.length; iii++) {
			if (buffers[iii] == 0) {
				LOGGER.error("[{}] error to create a buffer id={}", iii, buffers[iii]);
				hasError = true;
			}
		}
		return hasError;
	}
	
	/**
	 *  get a reference on the current matrix camera destinate to opengl
	 *        renderer.
	 * @return The requested matrix.
	 */
	public static Matrix4f getCameraMatrix() {
		FacadeMode.check();
		return OpenGL.matrixCamera;
	}
	
	/**
	 *  get a reference on the current matrix destinate to opengl renderer.
	 * @return The requested matrix.
	 */
	public static Matrix4f getMatrix() {
		FacadeMode.check();
		if (OpenGL.MATRIX_LIST.size() == 0) {
			LOGGER.error("set matrix list is not corect size in the stack: 0");
			OpenGL.MATRIX_LIST.add(Matrix4f.IDENTITY);
		}
		return OpenGL.MATRIX_LIST.get(OpenGL.MATRIX_LIST.size() - 1);
	}
	
	public static void glDeleteTextures(final int textureId) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glDeleteTextures(textureId);
		}
		OpenGL.CACHE.textureDeleted(textureId);
	}
	
	public static int glGenTextures() {
		final int texture = FacadeMode.callsGl() ? GL11.glGenTextures() : OpenGL.nullName();
		OpenGL.STATE.textureGenerated(texture);
		return texture;
	}
	
	public static void glTexImage2D(
			final int level,
			final int internalFormat,
			final int width,
			final int height,
			final int border,
			final int format,
			final int sizeObject,
			final byte[] data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		final ByteBuffer dataBuffer = ByteBuffer.allocateDirect(data.length);
		for (final byte element : data) {
			dataBuffer.put(element);
		}
		dataBuffer.flip();
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, internalFormat, width, height, border, format, sizeObject,
				dataBuffer);
		OpenGL.CACHE.textureImageSet();
	}
	
	public static void glTexImage2D(
			final int level,
			final int internalFormat,
			final int width,
			final int height,
			final int border,
			final int format,
			final int sizeObject,
			final ByteBuffer data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, internalFormat, width, height, border, format, sizeObject, data);
		OpenGL.CACHE.textureImageSet();
	}

	public static void glTexImage2D(
			final int level,
			final int internalFormat,
			final int width,
			final int height,
			final int border,
			final int format,
			final int type) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, internalFormat, width, height, border, format, type,
				(ByteBuffer) null);
		OpenGL.CACHE.textureImageSet();
		OpenGL.checkGlError("glTexImage2D (empty)");
	}

	public static void glTexSubImage2D(
			final int level,
			final int xOffset,
			final int yOffset,
			final int width,
			final int height,
			final int format,
			final int sizeObject,
			final byte[] data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		final ByteBuffer dataBuffer = ByteBuffer.allocateDirect(data.length);
		for (final byte element : data) {
			dataBuffer.put(element);
		}
		dataBuffer.flip();
		GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level, xOffset, yOffset, width, height, format, sizeObject,
				dataBuffer);
	}
	
	public static void glTexSubImage2D(
			final int level,
			final int xOffset,
			final int yOffset,
			final int width,
			final int height,
			final int format,
			final int sizeObject,
			final ByteBuffer data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level, xOffset, yOffset, width, height, format, sizeObject, data);
	}
	
	/**
	 *  Get the current thread context status.
	 * @return true The threflagsStates.putn acces to
	 *         openGL.flagsStates.put(Flag.@return false The Thread Can not acces to
	 *         OpenGL.
	 */
	public static boolean hasContext() {
		FacadeMode.check();
		final long curentThreadId = Thread.currentThread().getId();
		if (!OpenGL.THREAD_HAS_CONTEXT.containsKey(curentThreadId)) {
			return false;
		}
		return OpenGL.THREAD_HAS_CONTEXT.get(curentThreadId);
	}
	
	/**
	 *  Lock the openGL context for one user only == > better to keep flags
	 *        and other things ...
	 */
	public static void lock() {
		// mutexOpenGl().lock();
		FacadeMode.check();
		OpenGL.MATRIX_LIST.clear();
		final Matrix4f tmpMat = Matrix4f.IDENTITY;
		OpenGL.MATRIX_LIST.add(tmpMat);
		OpenGL.matrixCamera = Matrix4f.IDENTITY;
		OpenGL.resetFlagState();
		OpenGL.STATE.setProgram(-1);
	}
	
	/**
	 *  remove the current matrix and get the last one from the matrix stack.
	 */
	public static void pop() {
		FacadeMode.check();
		LOGGER.trace("Pop OpenGl Matrix: {}", OpenGL.MATRIX_LIST.size());
		if (OpenGL.MATRIX_LIST.size() <= 1) {
			LOGGER.error("set matrix list is not correct size in the stack: {}", OpenGL.MATRIX_LIST.size());
			OpenGL.MATRIX_LIST.clear();
			OpenGL.MATRIX_LIST.add(Matrix4f.IDENTITY);
			OpenGL.matrixCamera = Matrix4f.IDENTITY;
			return;
		}
		OpenGL.MATRIX_LIST.remove(OpenGL.MATRIX_LIST.size() - 1);
		OpenGL.matrixCamera = Matrix4f.IDENTITY;
	}
	
	public static boolean programAttach(final int prog, final int shader) {
		final boolean gl = FacadeMode.callsGl();
		if (prog < 0) {
			LOGGER.error("wrong program ID");
			return false;
		}
		if (shader < 0) {
			LOGGER.error("wrong shader ID");
			return false;
		}
		if (!gl) {
			return true;
		}
		GL20.glAttachShader(prog, shader);
		OpenGL.checkGlError("glAttachShader");
		return true;
	}
	
	public static void programBindAttribute(final int prog, final int attribute, final String variableName) {
		final boolean gl = FacadeMode.callsGl();
		if (prog < 0) {
			LOGGER.error("wrong program ID");
			return;
		}
		if (!gl) {
			return;
		}
		GL20.glBindAttribLocation(prog, attribute, variableName);
	}
	
	public static boolean programCompile(final int prog) {
		final boolean gl = FacadeMode.callsGl();
		if (prog < 0) {
			LOGGER.error("wrong program ID");
			return false;
		}
		if (!gl) {
			// nothing to link: the program is linked
			return true;
		}
		GL20.glLinkProgram(prog);
		OpenGL.checkGlError("glLinkProgram");
		if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
			LOGGER.error("Cannot link the program {}:\n{}", prog, GL20.glGetProgramInfoLog(prog));
			return false;
		}
		GL20.glValidateProgram(prog);
		
		// GLint linkStatus = GLFALSE;
		// glGetProgramiv(GLint(prog), GLLINKSTATUS, linkStatus);
		// checkGlError("glGetProgramiv");
		// if (linkStatus != GLTRUE) {
		// GLint bufLength = 0;
		// this.bufferDisplayError[0] = '\0';
		// glGetProgramInfoLog(GLint(prog), LOGOGLINTERNALBUFFERLEN, bufLength,
		// this.bufferDisplayError);
		// char tmpLog[256];
		// int idOut=0;
		// LOGGER.error("Could not compile 'PROGRAM':");
		// for (sizet iii=0; iii<LOGOGLINTERNALBUFFERLEN ; iii++) {
		// tmpLog[idOut] = this.bufferDisplayError[iii];
		// if ( tmpLog[idOut] == '\n'
		// || tmpLog[idOut] == '\0'
		// || idOut >= 256) {
		// tmpLog[idOut] = '\0';
		// LOGGER.error(" == > " + tmpLog);
		// idOut=0;
		// } else {
		// idOut++;
		// }
		// if (this.bufferDisplayError[iii] == '\0') {
		// break;
		// }
		// }
		// if (idOut != 0) {
		// tmpLog[idOut] = '\0';
		// LOGGER.error(" == > " + tmpLog);
		// }
		// return false;
		// }
		return true;
	}
	
	// ------------------------------------------------------------------------------------
	// -- Open GL program ...
	// ------------------------------------------------------------------------------------
	public static int programCreate() {
		if (!FacadeMode.callsGl()) {
			return OpenGL.nullName();
		}
		final int programId = GL20.glCreateProgram();
		if (programId == 0) {
			LOGGER.error("program creation return error ...");
			OpenGL.checkGlError("glCreateProgram");
			return -1;
		}
		LOGGER.trace("Create program with oglID={}", programId);
		return programId;
	}
	
	public static boolean programDetach(final int prog, final int shader) {
		final boolean gl = FacadeMode.callsGl();
		if (prog < 0) {
			LOGGER.error("wrong program ID");
			return false;
		}
		if (shader < 0) {
			LOGGER.error("wrong shader ID");
			return false;
		}
		if (!gl) {
			return true;
		}
		GL20.glDetachShader(prog, shader);
		OpenGL.checkGlError("glDetachShader");
		return true;
	}
	
	public static int programGetAttributeLocation(final int prog, final String name) {
		final boolean gl = FacadeMode.callsGl();
		if (prog < 0) {
			LOGGER.error("wrong program ID");
			return -1;
		}
		if (name.length() == 0) {
			LOGGER.error("wrong name of attribure");
			return -1;
		}
		if (!gl) {
			// no program to ask: every attribute is active, at the location 0 (what is sent there goes nowhere)
			return 0;
		}
		final int val = GL20.glGetAttribLocation(prog, name);
		if (val < 0) {
			OpenGL.checkGlError("glGetAttribLocation");
			LOGGER.warn("glGetAttribLocation('{}') = {}", name, val);
			return -1;
		}
		return val;
	}
	
	public static int programGetUniformLocation(final int prog, final String name) {
		final boolean gl = FacadeMode.callsGl();
		if (prog < 0) {
			LOGGER.error("wrong program ID");
			return -1;
		}
		if (name.length() == 0) {
			LOGGER.error("wrong name of uniform");
			return -1;
		}
		if (!gl) {
			// no program to ask: every uniform is active, at the location 0 (what is set there goes nowhere)
			return 0;
		}
		final int val = GL20.glGetUniformLocation(prog, name);
		if (val == GL11.GL_INVALID_VALUE) {
			OpenGL.checkGlError("glGetUniformLocation");
			LOGGER.warn("glGetUniformLocation('{}') = GL_INVALID_VALUE", name);
		} else if (val == GL11.GL_INVALID_OPERATION) {
			OpenGL.checkGlError("glGetUniformLocation");
			LOGGER.warn("glGetUniformLocation('{}') = GL_INVALID_OPERATION", name);
		} else if (val < 0) {
			// Not an active uniform of the program: an optional uniform its shaders do not declare, or one
			// unused and removed by the GLSL compiler. Setting it is a no-op in OpenGL, so it is not a failure.
			OpenGL.checkGlError("glGetUniformLocation");
			LOGGER.debug("glGetUniformLocation('{}') = {} (inactive uniform)", name, val);
		}
		return val;
	}
	
	public static void programLoadUniformBoolean(final int location, final boolean value) {
		// System.out.println("set value " + value + " " + (value==true?1.0f:0.0f));
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform1f(location, value ? 1.0f : 0.0f);
	}
	
	public static void programLoadUniformColor(final int location, final Color value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform4f(location, value.r(), value.g(), value.b(), value.a());
	}
	
	public static void programLoadUniformColorRGB(final int location, final Color value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform3f(location, value.r(), value.g(), value.b());
	}
	
	public static void programLoadUniformFloat(final int location, final float value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform1f(location, value);
	}
	
	public static void programLoadUniformFloat(final int location, final float value, final float value2) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform2f(location, value, value2);
	}
	
	public static void programLoadUniformFloat(
			final int location,
			final float value,
			final float value2,
			final float value3) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform3f(location, value, value2, value3);
	}
	
	public static void programLoadUniformFloat(
			final int location,
			final float value,
			final float value2,
			final float value3,
			final float value4) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform4f(location, value, value2, value3, value4);
	}
	
	public static void programLoadUniformInt(final int location, final int value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform1i(location, value);
	}
	
	public static void programLoadUniformInt(final int location, final int value, final int value2) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform2i(location, value, value2);
	}
	
	public static void programLoadUniformInt(final int location, final int value, final int value2, final int value3) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform3i(location, value, value2, value3);
	}
	
	public static void programLoadUniformInt(
			final int location,
			final int value,
			final int value2,
			final int value3,
			final int value4) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform4i(location, value, value2, value3, value4);
	}
	
	public static void programLoadUniformMatrix(final int location, final Matrix4f value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniformMatrix4fv(location, true, value.asArray());
	}
	
	public static void programLoadUniformMatrix(final int location, final Matrix4f value, final boolean transpose) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniformMatrix4fv(location, transpose, value.asArray());
	}
	
	public static void programLoadUniformVector(final int location, final Vector2f value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform2f(location, value.x(), value.y());
	}
	
	public static void programLoadUniformVector(final int location, final Vector2i value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform2i(location, value.x(), value.y());
	}
	
	public static void programLoadUniformVector(final int location, final Vector3f value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform3f(location, value.x(), value.y(), value.z());
	}
	
	public static void programLoadUniformVector(final int location, final Vector3i value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform3i(location, value.x(), value.y(), value.z());
	}
	
	public static void programLoadUniformVector(final int location, final Vector4f value) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL20.glUniform4f(location, value.x(), value.y(), value.z(), value.w());
	}
	
	public static void programRemove(final int prog) {
		if (!FacadeMode.callsGl() || prog < 0) {
			return;
		}
		// TODO Check if we are in the correct thread
		GL20.glDeleteProgram(prog);
		OpenGL.checkGlError("glDeleteProgram");
	}
	
	public static void programUnUse(final int id) {
		// nothing to do ...
		FacadeMode.check();
	}
	
	// public static void drawElements(RenderMode mode, List<Integer> indices) {
	// if (this.programId >= 0) {
	// updateAllFlags();
	// //LOGGER.debug("Request draw of " + indices.size() + "elements");
	// GL15.glDrawElements(convertRenderMode.get(mode), indices.size(),
	// GL11.GL_UNSIGNED_INT);//, &indices[0]);
	// checkGlError("glDrawElements");
	// }
	// }
	// public static void drawElements16(RenderMode mode, List<int> indices) {
	// if (this.programId >= 0) {
	// updateAllFlags();
	// GL20.glDrawElements(convertRenderMode.get(mode), indices.size(),
	// GLUNSIGNEDSHORT, &indices[0]);
	// checkGlError("glDrawElements");
	// }
	// }
	// public static void drawElements8 (enum renderMode mode, List<int> indices) {
	// if (this.programId >= 0) {
	// updateAllFlags();
	// GL20.glDrawElements(convertRenderMode[int(mode)], indices.size(),
	// GLUNSIGNEDBYTE, &indices[0]);
	// checkGlError("glDrawElements");
	// }
	// }
	/**
	 *  Use openGL program
	 * @param id Id of the program that might be used
	 */
	public static void programUse(final int id) {
		final boolean gl = FacadeMode.callsGl();
		if (gl) {
			OpenGL.handBack();
		}
		// LOGGER.trace("USE prog : " + id);
		// note : In normal openGL case, the system might call with the program ID and
		// at the end with 0,
		// here, we wrap this use to prevent over call of glUseProgram == > then we set
		// -1 when the
		// user no more use this program, and just stop grnerating. (chen 0 == > this is
		// an errored program ...
		if (id == -1) {
			// not used == > because it is unneded
			return;
		}
		if (OpenGL.STATE.getProgram() != id) {
			OpenGL.STATE.setProgram(id);
			if (gl) {
				GL20.glUseProgram(id);
			}
		}
		OpenGL.checkGlError("glUseProgram");
	}
	
	/**
	 *  store current matrix in the matrix stack.
	 */
	public static void push() {
		FacadeMode.check();
		LOGGER.trace("push OpenGl Matrix: {}", OpenGL.MATRIX_LIST.size());
		if (OpenGL.MATRIX_LIST.size() == 0) {
			LOGGER.error("set matrix list is not correct size in the stack: {}", OpenGL.MATRIX_LIST.size());
			OpenGL.MATRIX_LIST.add(Matrix4f.IDENTITY);
			return;
		}
		final Matrix4f tmp = OpenGL.MATRIX_LIST.get(OpenGL.MATRIX_LIST.size() - 1);
		OpenGL.MATRIX_LIST.add(tmp);
	}
	
	/**
	 * Read a text file of the file system.
	 * @param name Path of the file.
	 * @return its content.
	 * @throws UncheckedIOException if the file cannot be read.
	 */
	protected static StringBuilder readLocalFile(final String name) {
		final StringBuilder fileSource = new StringBuilder();
		try (final BufferedReader reader = new BufferedReader(new FileReader(name, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				fileSource.append(line).append("\n");
			}
		} catch (final IOException e) {
			throw new UncheckedIOException("Cannot read the file " + name, e);
		}
		return fileSource;
	}
	
	/**
	 * Read a text file (a shader) given by its URI.
	 * @param name URI of the file.
	 * @return its content.
	 * @throws UncheckedIOException if the file does not exist or cannot be read.
	 */
	protected static StringBuilder readLocalFile(final Uri name) {
		final StringBuilder fileSource = new StringBuilder();
		final InputStream inputStream = Uri.getStream(name);
		if (inputStream == null) {
			throw new UncheckedIOException(new FileNotFoundException("Cannot find the file " + name));
		}
		try (final Reader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
			int c = 0;
			while ((c = reader.read()) != -1) {
				fileSource.append((char) c);
			}
		} catch (final IOException e) {
			throw new UncheckedIOException("Cannot read the file " + name, e);
		}
		return fileSource;
	}
	
	public static void reset() {
		FacadeMode.check();
		if (OpenGL.DIRECT_MODE) {
			LOGGER.error("TODO ...");
		} else {
			OpenGL.resetFlagState();
			OpenGL.STATE.setProgram(-1);
			OpenGL.updateAllFlags();
		}
	}
	
	/**
	 * Forget the flags asked for: none is asked for any more, and the next draw (or {@link #updateAllFlags()})
	 * disables the ones OpenGL still has enabled. What OpenGL has (the applied flags) is kept, so that it stays
	 * true: this is what {@link #lock()} does at the start of each frame, a frame asks for its flags again.
	 */
	public static void resetFlagState() {
		FacadeMode.check();
		OpenGL.resetRequestedFlags(OpenGL.FLAGS_STATES);
		OpenGL.STATE.clearFlags();
		OpenGL.flagsStatesChange = true;
	}

	/** @param states the flags: none is asked for any more, the applied ones are left as they are */
	static void resetRequestedFlags(final Map<Flag, StateFlag> states) {
		for (final StateFlag state : states.values()) {
			state.mustBeSet = false;
		}
	}

	/** Where {@link #applyFlags} enables or disables a flag in OpenGL. */
	interface FlagWriter {
		void write(Flag flag, boolean enabled);
	}

	/**
	 * Enable or disable (through {@code writer}) each flag whose applied value differs from the one asked for, and
	 * record it as applied.
	 * @param states the flags
	 * @param writer where OpenGL is told
	 */
	static void applyFlags(final Map<Flag, StateFlag> states, final FlagWriter writer) {
		for (final Map.Entry<Flag, StateFlag> elem : states.entrySet()) {
			final StateFlag value = elem.getValue();
			if (value.current != value.mustBeSet) {
				value.current = value.mustBeSet;
				writer.write(elem.getKey(), value.current);
			}
		}
	}

	/** @return the flags asked for and applied, for the tests */
	static Map<Flag, StateFlag> flagStates() {
		return OpenGL.FLAGS_STATES;
	}

	/** @return whether OpenGL has the flag enabled, as far as gale told it: what was applied, not what is asked for */
	static boolean isFlagApplied(final Flag flag) {
		return OpenGL.FLAGS_STATES.get(flag).current;
	}
	
	/**
	 *  When you will done an opengl rendering, you might call this reset
	 *        matrix first. It remove all the stach of the matrix pushed.
	 * @param newOne the default matrix that might be set for the graphic card for
	 *               renderer. if too more pop will be done, this is the last that
	 *               mmight survived
	 */
	public static void setBasicMatrix(final Matrix4f newOne) {
		FacadeMode.check();
		if (OpenGL.MATRIX_LIST.size() != 1) {
			LOGGER.error("matrix is not correct size in the stack: {}", OpenGL.MATRIX_LIST.size());
		}
		OpenGL.MATRIX_LIST.clear();
		OpenGL.MATRIX_LIST.add(newOne);
	}
	
	/**
	 *  set a reference on the current camera to opengl renderer.
	 * @param newOne The requested matrix.
	 */
	public static void setCameraMatrix(final Matrix4f newOne) {
		FacadeMode.check();
		OpenGL.matrixCamera = newOne;
	}
	
	public static void setDeathMask(final boolean state) {
		OpenGL.depthMask(state);
	}
	
	/**
	 *  this funtion configure the current use matrix for the renderer
	 *        (call @ref Push before, and @ref Pop when no more needed).
	 * @param newOne The new current matrix use for the render.
	 * @note We did not use opengl standard system, due to the fact that is not
	 *       supported in opengl ES-2
	 */
	public static void setMatrix(final Matrix4f newOne) {
		FacadeMode.check();
		if (OpenGL.MATRIX_LIST.size() == 0) {
			LOGGER.error("set matrix list is not correct size in the stack: {}", OpenGL.MATRIX_LIST.size());
			OpenGL.MATRIX_LIST.add(newOne);
			return;
		}
		OpenGL.MATRIX_LIST.set(OpenGL.MATRIX_LIST.size() - 1, newOne);
	}
	
	public static void setTexture2DFilterLinear() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
	}
	
	public static void setTexture2DFilterNearest() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
	}
	
	public static void setTexture2DWrapClampToEdge() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
	}
	
	public static void setTexture2DWrapRepeat() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(OpenGL.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
		GL11.glTexParameteri(OpenGL.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
	}
	
	/**
	 * Get the current viewport dimensions in pixels.
	 * @return Viewport width and height as a Vector2f
	 */
	public static Vector2f getViewportSize() {
		FacadeMode.check();
		return new Vector2f(OpenGL.STATE.getViewportWidth(), OpenGL.STATE.getViewportHeight());
	}

	public static void setViewPort(final Vector2f start, final Vector2f stop) {
		OpenGL.viewport((int) start.x(), (int) start.y(), (int) stop.x(), (int) stop.y());
	}

	public static void setViewPort(final Vector2i start, final Vector2i stop) {
		OpenGL.viewport(start.x(), start.y(), stop.x(), stop.y());
	}

	public static void setViewPort(final Vector3f start, final Vector3f stop) {
		OpenGL.viewport((int) start.x(), (int) start.y(), (int) stop.x(), (int) stop.y());
	}

	public static void setViewPort(final Vector3i start, final Vector3i stop) {
		OpenGL.viewport(start.x(), start.y(), stop.x(), stop.y());
	}
	
	private static int shaderCreate(final ShaderType type) {
		int shaderId = 0;
		if (type == ShaderType.VERTEX) {
			LOGGER.trace("create shader: VERTEX");
			shaderId = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
		} else if (type == ShaderType.FRAGMENT) {
			LOGGER.trace("create shader: FRAGMENT");
			shaderId = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
		} else {
			LOGGER.error("create shader with wrong type ...");
			return -1;
		}
		LOGGER.trace("create shader: ... (done)");
		if (shaderId == 0) {
			LOGGER.error("glCreateShader return error ...");
			OpenGL.checkGlError("glCreateShader");
			return -1;
		}
		return shaderId;
	}
	
	/**
	 * Load and compile a shader. A shader that does not compile is journaled with
	 * its whole compilation log and deleted.
	 * @param file URI of the source of the shader.
	 * @param type Type of the shader.
	 * @return the OpenGL id of the shader, or -1 if it does not compile.
	 * @throws UncheckedIOException if the source cannot be read.
	 */
	public static int shaderLoad(final Uri file, final ShaderType type) {
		FacadeMode.check();
		LOGGER.debug("Load shader: '{}'", file);
		return OpenGL.shaderLoadSource(file.toString(), OpenGL.readLocalFile(file), type);
	}

	/**
	 * Compile a shader given as text (no file). A shader that does not compile is journaled with its whole
	 * compilation log and deleted.
	 * @param name Name of the shader, for the journal.
	 * @param source The GLSL source.
	 * @param type Type of the shader.
	 * @return the OpenGL id of the shader, or -1 if it does not compile.
	 */
	public static int shaderLoadSource(final String name, final CharSequence source, final ShaderType type) {
		if (!FacadeMode.callsGl()) {
			// nothing to compile: the shader compiles
			return OpenGL.nullName();
		}
		final int shaderID = OpenGL.shaderCreate(type);
		if (shaderID < 0) {
			return -1;
		}
		GL20.glShaderSource(shaderID, source);
		GL20.glCompileShader(shaderID);
		if (GL20.glGetShaderi(shaderID, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
			LOGGER.error("Cannot compile the shader '{}':\n{}", name, GL20.glGetShaderInfoLog(shaderID));
			GL20.glDeleteShader(shaderID);
			return -1;
		}
		return shaderID;
	}
	
	public static void shaderRemove(final int shader) {
		if (!FacadeMode.callsGl() || shader < 0) {
			return;
		}
		// TODO Check if we are in the correct thread
		GL20.glDeleteShader(shader);
		OpenGL.checkGlError("glDeleteShader");
	}
	
	public static FloatBuffer storeDataInFloatBuffer(final Color[] data) {
		FacadeMode.check();
		final float[] tmpData = new float[data.length * 4];
		for (int iii = 0; iii < data.length; iii++) {
			tmpData[iii * 4] = data[iii].r();
			tmpData[iii * 4 + 1] = data[iii].g();
			tmpData[iii * 4 + 2] = data[iii].b();
			tmpData[iii * 4 + 3] = data[iii].a();
		}
		return OpenGL.storeDataInFloatBuffer(tmpData);
		// does not work...
		/*
		final FloatBuffer buffer = FloatBuffer.allocate(data.length * 4);
		for (int iii = 0; iii < data.length; iii++) {
			buffer.put(iii * 4, data[iii].r());
			buffer.put(iii * 4 + 1, data[iii].g());
			buffer.put(iii * 4 + 2, data[iii].b());
			buffer.put(iii * 4 + 3, data[iii].a());
		}
		buffer.flip();
		return buffer;
		*/
	}
	
	private static FloatBuffer storeDataInFloatBuffer(final float[] data) {
		final FloatBuffer buffer = BufferUtils.createFloatBuffer(data.length);
		buffer.put(data);
		buffer.flip();
		return buffer;
	}
	
	private static IntBuffer storeDataInFloatBuffer(final int[] data) {
		final IntBuffer buffer = BufferUtils.createIntBuffer(data.length);
		buffer.put(data);
		buffer.flip();
		return buffer;
	}
	
	public static FloatBuffer storeDataInFloatBuffer(final Vector2f[] data) {
		FacadeMode.check();
		final float[] tmpData = new float[data.length * 2];
		for (int iii = 0; iii < data.length; iii++) {
			tmpData[iii * 2] = data[iii].x();
			tmpData[iii * 2 + 1] = data[iii].y();
		}
		return OpenGL.storeDataInFloatBuffer(tmpData);
		// does not work...
		/*
		final FloatBuffer buffer = FloatBuffer.allocate(data.length * 2);
		for (int iii = 0; iii < data.length; iii++) {
			buffer.put(iii * 2, data[iii].x());
			buffer.put(iii * 2 + 1, data[iii].y());
		}
		buffer.flip();
		return buffer;
		*/
	}
	
	public static FloatBuffer storeDataInFloatBuffer(final Vector3f[] data) {
		FacadeMode.check();
		final float[] tmpData = new float[data.length * 3];
		for (int iii = 0; iii < data.length; iii++) {
			tmpData[iii * 3] = data[iii].x();
			tmpData[iii * 3 + 1] = data[iii].y();
			tmpData[iii * 3 + 2] = data[iii].z();
		}
		return OpenGL.storeDataInFloatBuffer(tmpData);
		// does not work...
		/*
		final FloatBuffer buffer = FloatBuffer.allocate(data.length * 3);
		for (int iii = 0; iii < data.length; iii++) {
			buffer.put(data[iii].x());
			buffer.put(data[iii].y());
			buffer.put(data[iii].z());
		}
		//buffer.flip();
		//buffer.limit(data.length * 3);
		//return buffer.asReadOnlyBuffer();
		return buffer;
		*/
	}
	
	/**
	 *
	 */
	public static void swap() {
		FacadeMode.check();
	}
	
	/**
	 *  must be called by the thread that has openGl context to notify the
	 *        system
	 * @note Call @ref gale::openGL::threadHasNoMoreContext when ended
	 */
	public static void threadHasContext() {
		FacadeMode.check();
		final long curentThreadId = Thread.currentThread().getId();
		OpenGL.THREAD_HAS_CONTEXT.put(curentThreadId, true);
	}
	
	/**
	 *  At the end of the thread exection, set the thead has no more openGL
	 *        cotext
	 */
	public static void threadHasNoMoreContext() {
		FacadeMode.check();
		final long curentThreadId = Thread.currentThread().getId();
		OpenGL.THREAD_HAS_CONTEXT.remove(curentThreadId);
	}
	
	public static boolean unbindBuffer() {
		if (!FacadeMode.callsGl()) {
			return true;
		}
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
		OpenGL.checkGlError("glBindBuffer(0)");
		return true;
	}
	
	/**
	 *  Un-lock the openGL context for an other user...
	 */
	public static void unLock() {
		// mutexOpenGl().unLock();
		FacadeMode.check();
	}
	
	/**
	 * The render API wrote states since the facade last did (RENDER_API.md section 4): give the facade back what it had
	 * before it sets or uses any. One test of a field when the API is not used.
	 */
	private static void handBack() {
		if (OpenGL.CACHE.isApiTouched()) {
			OpenGL.CACHE.restoreForFacade();
		}
	}

	/**
	 * Inside a pass of the render API, the facade draws into the pass: binding another framebuffer is refused.
	 * @param framebuffer the framebuffer asked for
	 */
	private static void refuseInsideAPass(final int framebuffer) {
		if (OpenGL.CACHE.isPassOpen() && framebuffer != OpenGL.STATE.getDrawFramebuffer()) {
			throw new IllegalStateException("bindFramebuffer(" + framebuffer + "): a pass of the render API is open on framebuffer "
					+ OpenGL.STATE.getDrawFramebuffer());
		}
	}

	/**
	 * @brieg update all the internal flag needed to be set from tre previous
	 *        element set ...
	 */
	public static void updateAllFlags() {
		if (!FacadeMode.callsGl()) {
			// the flags asked for are the ones applied: nothing to tell OpenGL
			OpenGL.flagsStatesChange = false;
			OpenGL.applyFlags(OpenGL.FLAGS_STATES, (flag, enabled) -> {});
			return;
		}
		OpenGL.handBack();
		if (OpenGL.DIRECT_MODE) {
			return;
		}
		// check if flags has change :
		// a draw of the render API may have changed the flags applied since the last look
		final boolean applied = OpenGL.CACHE.takeFlagsDirty();
		if (!OpenGL.flagsStatesChange && !applied) {
			return;
		}
		OpenGL.flagsStatesChange = false;
		OpenGL.applyFlags(OpenGL.FLAGS_STATES, (flag, enabled) -> {
			if (enabled) {
				GL11.glEnable(OpenGL.BASIC_FLAG.get(flag));
				OpenGL.checkGlError("glEnable");
			} else {
				GL11.glDisable(OpenGL.BASIC_FLAG.get(flag));
				OpenGL.checkGlError("glDisable");
			}
		});
	}
	
	public static void vertexAttribPointerFloat(final int id, final int size) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL20.glVertexAttribPointer(id, size, GL11.GL_FLOAT, false, 0, 0);
		OpenGL.checkGlError("glVertexAttribPointer");
	}
	
	// --- Shadow mapping support ---

	/**
	 * Select a color buffer for drawing. Use GL11.GL_NONE for depth-only FBOs.
	 * @param mode The buffer to draw to (e.g., GL11.GL_NONE, GL30.GL_COLOR_ATTACHMENT0)
	 */
	public static void glDrawBuffer(final int mode) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL11.glDrawBuffer(mode);
		OpenGL.checkGlError("glDrawBuffer");
	}

	/**
	 * Select a color buffer as the source for reading. Use GL11.GL_NONE for depth-only FBOs.
	 * @param mode The buffer to read from (e.g., GL11.GL_NONE, GL30.GL_COLOR_ATTACHMENT0)
	 */
	public static void glReadBuffer(final int mode) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL11.glReadBuffer(mode);
		OpenGL.checkGlError("glReadBuffer");
	}

	/**
	 * Set an integer texture parameter.
	 * @param target Texture target (e.g., GL11.GL_TEXTURE_2D)
	 * @param pname  Parameter name (e.g., GL14.GL_TEXTURE_COMPARE_MODE)
	 * @param param  Parameter value
	 */
	public static void glTexParameteri(final int target, final int pname, final int param) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(target, pname, param);
		OpenGL.checkGlError("glTexParameteri");
	}

	/**
	 * Set a float-array texture parameter (e.g., border color).
	 * @param target Texture target (e.g., GL11.GL_TEXTURE_2D)
	 * @param pname  Parameter name (e.g., GL11.GL_TEXTURE_BORDER_COLOR)
	 * @param params Float array of parameter values
	 */
	public static void glTexParameterfv(final int target, final int pname, final float[] params) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameterfv(target, pname, params);
		OpenGL.checkGlError("glTexParameterfv");
	}

	/**
	 * Specify the depth comparison function.
	 * @param func Depth function (e.g., GL11.GL_LESS, GL11.GL_LEQUAL)
	 */
	public static void glDepthFunc(final int func) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glDepthFunc(func);
		}
		OpenGL.STATE.setDepthFunc(CompareFunc.fromGl(func));
		OpenGL.checkGlError("glDepthFunc");
	}

	/**
	 * Set texture 2D wrap mode to CLAMP_TO_BORDER.
	 * Fragments outside [0,1] use the border color set by {@link #setTexture2DBorderColor}.
	 */
	public static void setTexture2DWrapClampToBorder() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
	}

	/**
	 * Set the border color for CLAMP_TO_BORDER wrap mode.
	 * For shadow maps, typically (1,1,1,1) so areas outside the shadow map are lit.
	 * @param r Red component
	 * @param g Green component
	 * @param b Blue component
	 * @param a Alpha component
	 */
	public static void setTexture2DBorderColor(final float r, final float g, final float b, final float a) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		final float[] borderColor = { r, g, b, a };
		GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, borderColor);
	}

	/**
	 * Enable hardware shadow comparison on a texture (sampler2DShadow).
	 * When enabled, texture() returns a comparison result instead of the raw depth.
	 */
	public static void setTexture2DShadowCompare() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
	}

	// --- Tracked state (nothing is read back from OpenGL, see GlState) ---

	/**
	 * Gives the OpenGL state back when it is closed, see {@link OpenGL#saveState()}. Closing it twice does nothing
	 * more.
	 */
	public static final class StateScope implements AutoCloseable {
		private final GlState saved;
		private final Runnable restore;
		private boolean closed = false;

		/**
		 * @param saved the state seen at the start
		 * @param restore what sets the state again
		 */
		StateScope(final GlState saved, final Runnable restore) {
			this.saved = saved;
			this.restore = restore;
		}

		/** @return the state saved at the start */
		public GlState saved() {
			return this.saved;
		}

		/** Set the state again where it changed since the scope was opened. */
		@Override
		public void close() {
			if (this.closed) {
				return;
			}
			this.closed = true;
			this.restore.run();
		}
	}

	/** Sets the states through the facade, which tracks them: what {@link #restoreState(GlState)} calls. */
	private static final GlState.Sink RESTORER = new GlState.Sink() {
		@Override
		public void bindDrawFramebuffer(final int framebuffer) {
			OpenGL.bindDrawFramebuffer(framebuffer);
		}

		@Override
		public void bindReadFramebuffer(final int framebuffer) {
			OpenGL.bindReadFramebuffer(framebuffer);
		}

		@Override
		public void viewport(final int x, final int y, final int width, final int height) {
			OpenGL.viewport(x, y, width, height);
		}

		@Override
		public void scissor(final int x, final int y, final int width, final int height) {
			OpenGL.setScissor(x, y, width, height);
		}

		@Override
		public void blendFunc(final BlendFactor source, final BlendFactor destination) {
			OpenGL.blendFunc(source, destination);
		}

		@Override
		public void blendFuncSeparate(final BlendFactor source, final BlendFactor destination, final BlendFactor sourceAlpha,
				final BlendFactor destinationAlpha) {
			if (FacadeMode.callsGl()) {
				GL14.glBlendFuncSeparate(source.glValue(), destination.glValue(), sourceAlpha.glValue(), destinationAlpha.glValue());
			}
			OpenGL.STATE.setBlendFuncSeparate(source, destination, sourceAlpha, destinationAlpha);
		}

		@Override
		public void blendColor(final float r, final float g, final float b, final float a) {
			OpenGL.blendColor(r, g, b, a);
		}

		@Override
		public void depthFunc(final CompareFunc func) {
			OpenGL.depthFunc(func);
		}

		@Override
		public void depthMask(final boolean mask) {
			OpenGL.depthMask(mask);
		}

		@Override
		public void polygonOffset(final float factor, final float units) {
			OpenGL.polygonOffset(factor, units);
		}

		@Override
		public void polygonMode(final PolygonMode mode) {
			OpenGL.polygonMode(mode);
		}

		@Override
		public void clearColor(final float r, final float g, final float b, final float a) {
			OpenGL.clearColor(new Color(r, g, b, a));
		}

		@Override
		public void clearDepth(final float depth) {
			OpenGL.clearDepth(depth);
		}

		@Override
		public void useProgram(final int program) {
			if (program == -1) {
				// Given up when the state was taken: OpenGL is not told (programUse(-1) would do nothing and
				// leave the program the scope used), the draws wait for the next programUse as they did.
				OpenGL.finish();
				return;
			}
			OpenGL.programUse(program);
		}

		@Override
		public void activeTexture(final int unit) {
			// Not the guarded activeTexture: a restore has to select the unit whatever the program is.
			OpenGL.forceActiveTexture(unit);
		}

		@Override
		public void bindTexture2D(final int texture) {
			OpenGL.bindTexture2D(texture);
		}

		@Override
		public void flag(final Flag flag, final boolean enabled) {
			if (enabled) {
				OpenGL.enable(flag);
			} else {
				OpenGL.disable(flag);
			}
		}

		@Override
		public void flagsDone() {
			OpenGL.updateAllFlags();
		}
	};

	/**
	 * The state gale tracks now: what it set (through this facade) and nothing OpenGL could say otherwise, so
	 * nothing must call OpenGL directly to change one of these states. The flags are those asked for, which
	 * {@link #updateAllFlags()} applies. Give it back with {@link #restoreState(GlState)}.
	 * @return a copy, that later changes leave alone
	 */
	public static GlState captureState() {
		FacadeMode.check();
		return OpenGL.STATE.copy();
	}

	/**
	 * Set again, through the facade, each state of {@code state} that differs from the state now (the flags are
	 * applied at once). A state gale did not know when it was captured is left as it is.
	 * @param state a state taken by {@link #captureState()}
	 */
	public static void restoreState(final GlState state) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
		}
		state.applyDifferences(OpenGL.STATE, OpenGL.RESTORER);
	}

	/**
	 * Remember the state now, to give it back at the end of the {@code try}:
	 * <pre>
	 * try (OpenGL.StateScope scope = OpenGL.saveState()) {
	 *     OpenGL.bindFramebuffer(target);
	 *     ...
	 * }
	 * </pre>
	 * @return the scope, to close
	 */
	public static StateScope saveState() {
		FacadeMode.check();
		final GlState saved = OpenGL.captureState();
		return new StateScope(saved, () -> OpenGL.restoreState(saved));
	}

	/**
	 * @param flag a flag
	 * @return whether the flag is asked for (applied at the next {@link #updateAllFlags()})
	 */
	public static boolean isEnabled(final Flag flag) {
		FacadeMode.check();
		return OpenGL.STATE.isEnabled(flag);
	}

	/** @return the framebuffer drawn to, 0 for the window */
	public static int currentFramebuffer() {
		FacadeMode.check();
		return OpenGL.STATE.getDrawFramebuffer();
	}

	/** @return the framebuffer read from, 0 for the window */
	public static int currentReadFramebuffer() {
		FacadeMode.check();
		return OpenGL.STATE.getReadFramebuffer();
	}

	/** @return the viewport last set, {@code null} if none was */
	public static PixelRect getViewport() {
		FacadeMode.check();
		return OpenGL.STATE.getViewport();
	}

	/** @return the scissor box last set, {@code null} if none was */
	public static PixelRect getScissor() {
		FacadeMode.check();
		return OpenGL.STATE.getScissor();
	}

	/** @return the active texture unit (0 to 31) */
	public static int getActiveTexture() {
		FacadeMode.check();
		return OpenGL.STATE.getActiveTexture();
	}

	/**
	 * @param unit a texture unit, 0 to 31
	 * @return the texture 2D bound on that unit, 0 if none
	 */
	public static int getBoundTexture2D(final int unit) {
		FacadeMode.check();
		return OpenGL.STATE.getTexture2D(unit);
	}

	/** @return the program in use, 0 if none, -1 after {@link #finish()} */
	public static int currentProgram() {
		FacadeMode.check();
		return OpenGL.STATE.getProgram();
	}

	/** @return the source blend factor, {@code null} if gale does not know it */
	public static BlendFactor getBlendSource() {
		FacadeMode.check();
		return OpenGL.STATE.getBlendSource();
	}

	/** @return the destination blend factor, {@code null} if gale does not know it */
	public static BlendFactor getBlendDestination() {
		FacadeMode.check();
		return OpenGL.STATE.getBlendDestination();
	}

	/** @return the constant blend colour */
	public static Color getBlendColor() {
		FacadeMode.check();
		return OpenGL.STATE.getBlendColor();
	}

	/** @return the depth function, {@code null} if gale does not know it */
	public static CompareFunc getDepthFunc() {
		FacadeMode.check();
		return OpenGL.STATE.getDepthFunc();
	}

	/** @return whether the depth buffer is written */
	public static boolean isDepthMask() {
		FacadeMode.check();
		return OpenGL.STATE.isDepthMask();
	}

	/** @return the colour the colour buffer is cleared with */
	public static Color getClearColor() {
		FacadeMode.check();
		return OpenGL.STATE.getClearColor();
	}

	/** @return the value the depth buffer is cleared with */
	public static float getClearDepth() {
		FacadeMode.check();
		return OpenGL.STATE.getClearDepth();
	}

	/** @return the polygon offset factor */
	public static float getPolygonOffsetFactor() {
		FacadeMode.check();
		return OpenGL.STATE.getPolygonOffsetFactor();
	}

	/** @return the polygon offset units */
	public static float getPolygonOffsetUnits() {
		FacadeMode.check();
		return OpenGL.STATE.getPolygonOffsetUnits();
	}

	/** @return how the polygons are rasterized */
	public static PolygonMode getPolygonMode() {
		FacadeMode.check();
		return OpenGL.STATE.getPolygonMode();
	}

	// --- States set through gale (tracked) ---

	private static void viewport(final int x, final int y, final int width, final int height) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glViewport(x, y, width, height);
		}
		OpenGL.STATE.setViewport(x, y, width, height);
		OpenGL.checkGlError("glViewport");
	}

	/**
	 * Set the scissor box (applied when {@link Flag#flag_scissorTest} is on).
	 * @param x left in pixels
	 * @param y bottom in pixels
	 * @param width width in pixels
	 * @param height height in pixels
	 */
	public static void setScissor(final int x, final int y, final int width, final int height) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glScissor(x, y, width, height);
		}
		OpenGL.STATE.setScissor(x, y, width, height);
		OpenGL.checkGlError("glScissor");
	}

	/**
	 * Set the blend function, colour and alpha alike.
	 * @param source factor of the colour drawn
	 * @param destination factor of the colour already there
	 */
	public static void blendFunc(final BlendFactor source, final BlendFactor destination) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glBlendFunc(source.glValue(), destination.glValue());
		}
		OpenGL.STATE.setBlendFunc(source, destination);
		OpenGL.checkGlError("glBlendFunc");
	}

	/**
	 * Set the constant colour of the {@code CONSTANT_*} blend factors.
	 * @param r red [0..1]
	 * @param g green [0..1]
	 * @param b blue [0..1]
	 * @param a alpha [0..1]
	 */
	public static void blendColor(final float r, final float g, final float b, final float a) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL14.glBlendColor(r, g, b, a);
		}
		OpenGL.STATE.setBlendColor(r, g, b, a);
		OpenGL.checkGlError("glBlendColor");
	}

	/**
	 * Set the depth comparison function.
	 * @param func the function ({@link CompareFunc#LESS} by default)
	 */
	public static void depthFunc(final CompareFunc func) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glDepthFunc(func.glValue());
		}
		OpenGL.STATE.setDepthFunc(func);
		OpenGL.checkGlError("glDepthFunc");
	}

	/**
	 * Allow or forbid the writes in the depth buffer.
	 * @param mask whether the depth buffer is written
	 */
	public static void depthMask(final boolean mask) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glDepthMask(mask);
		}
		OpenGL.STATE.setDepthMask(mask);
		OpenGL.checkGlError("glDepthMask");
	}

	/**
	 * Set the depth offset of the polygons whose offset flag is on ({@link Flag#flag_polygonOffsetFill},
	 * {@link Flag#flag_polygonOffsetLine}, {@link Flag#flag_polygonOffsetPoint}).
	 * @param factor slope scale
	 * @param units constant offset
	 */
	public static void polygonOffset(final float factor, final float units) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glPolygonOffset(factor, units);
		}
		OpenGL.STATE.setPolygonOffset(factor, units);
		// glPolygonOffset sets the clamp of a render API pipeline back to 0
		OpenGL.CACHE.polygonOffsetClampSet(0f);
		OpenGL.checkGlError("glPolygonOffset");
	}

	/**
	 * Set how the polygons are rasterized, front and back faces alike (wireframe).
	 * @param mode the mode ({@link PolygonMode#FILL} by default)
	 */
	public static void polygonMode(final PolygonMode mode) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, mode.glValue());
		}
		OpenGL.STATE.setPolygonMode(mode);
		OpenGL.checkGlError("glPolygonMode");
	}

	// --- Framebuffers (enums instead of GL constants) ---

	/**
	 * Bind a framebuffer to draw to only (the one read from is not changed).
	 * @param framebuffer the framebuffer, 0 for the window
	 */
	public static void bindDrawFramebuffer(final int framebuffer) {
		final boolean gl = FacadeMode.callsGl();
		if (gl) {
			OpenGL.handBack();
		}
		OpenGL.refuseInsideAPass(framebuffer);
		if (gl) {
			GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
		}
		OpenGL.STATE.setDrawFramebuffer(framebuffer);
		OpenGL.checkGlError("glBindFramebuffer(draw)");
	}

	/**
	 * Bind a framebuffer to read from only (the one drawn to is not changed).
	 * @param framebuffer the framebuffer, 0 for the window
	 */
	public static void bindReadFramebuffer(final int framebuffer) {
		final boolean gl = FacadeMode.callsGl();
		if (gl) {
			OpenGL.handBack();
		}
		OpenGL.refuseInsideAPass(framebuffer);
		if (gl) {
			GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
		}
		OpenGL.STATE.setReadFramebuffer(framebuffer);
		OpenGL.checkGlError("glBindFramebuffer(read)");
	}

	/**
	 * Attach a 2D texture (level 0) to the framebuffer bound.
	 * @param attachment where to attach it
	 * @param textureId the texture
	 */
	public static void glFramebufferTexture2D(final FramebufferAttachment attachment, final int textureId) {
		OpenGL.glFramebufferTexture2D(attachment.glValue(), textureId);
	}

	/**
	 * Attach a renderbuffer to the framebuffer bound.
	 * @param attachment where to attach it
	 * @param renderbuffer the renderbuffer
	 */
	public static void glFramebufferRenderbuffer(final FramebufferAttachment attachment, final int renderbuffer) {
		OpenGL.glFramebufferRenderbuffer(attachment.glValue(), renderbuffer);
	}

	/**
	 * Allocate the storage of the renderbuffer bound.
	 * @param format the format
	 * @param width width in pixels
	 * @param height height in pixels
	 */
	public static void glRenderbufferStorage(final TextureFormat format, final int width, final int height) {
		OpenGL.glRenderbufferStorage(format.internalFormat(), width, height);
	}

	/**
	 * Allocate the multisample storage of the renderbuffer bound.
	 * @param samples number of samples per pixel
	 * @param format the format
	 * @param width width in pixels
	 * @param height height in pixels
	 */
	public static void glRenderbufferStorageMultisample(
			final int samples,
			final TextureFormat format,
			final int width,
			final int height) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, samples, format.internalFormat(), width, height);
		OpenGL.CACHE.renderbufferStorageSet();
		OpenGL.checkGlError("glRenderbufferStorageMultisample");
	}

	/**
	 * Copy a rectangle of the framebuffer read from ({@link #bindReadFramebuffer}) into the one drawn to
	 * ({@link #bindDrawFramebuffer}); resolves a multisample framebuffer into a texture one.
	 * @param srcX0 left of the source
	 * @param srcY0 bottom of the source
	 * @param srcX1 right of the source
	 * @param srcY1 top of the source
	 * @param dstX0 left of the destination
	 * @param dstY0 bottom of the destination
	 * @param dstX1 right of the destination
	 * @param dstY1 top of the destination
	 * @param linearFilter whether the copy is filtered (it is not for depth, nor for a multisample source)
	 * @param buffers what to copy: {@link ClearFlag#clearFlag_colorBuffer}, {@link ClearFlag#clearFlag_depthBuffer}
	 *        and {@link ClearFlag#clearFlag_stencilBuffer}
	 */
	public static void blitFramebuffer(
			final int srcX0,
			final int srcY0,
			final int srcX1,
			final int srcY1,
			final int dstX0,
			final int dstY0,
			final int dstX1,
			final int dstY1,
			final boolean linearFilter,
			final ClearFlag... buffers) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		OpenGL.handBack();
		int mask = 0;
		for (final ClearFlag buffer : buffers) {
			mask |= OpenGL.BASIC_FLAG_CLEAR.get(buffer);
		}
		GL30.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask,
				linearFilter ? GL11.GL_LINEAR : GL11.GL_NEAREST);
		OpenGL.checkGlError("glBlitFramebuffer");
	}

	/**
	 * Select the colour buffer drawn to (of the framebuffer bound).
	 * @param buffer the buffer, {@link ColorBuffer#NONE} for a depth-only framebuffer
	 */
	public static void drawBuffer(final ColorBuffer buffer) {
		OpenGL.glDrawBuffer(buffer.glValue());
	}

	/**
	 * Select the colour buffer read from (of the framebuffer bound).
	 * @param buffer the buffer, {@link ColorBuffer#NONE} for a depth-only framebuffer
	 */
	public static void readBuffer(final ColorBuffer buffer) {
		OpenGL.glReadBuffer(buffer.glValue());
	}

	/**
	 * @return the number of samples per pixel of the framebuffer bound (0 or 1: not multisample); the window
	 *         when it is the one bound
	 */
	public static int framebufferSamples() {
		if (!FacadeMode.callsGl()) {
			return 0;
		}
		return GL11.glGetInteger(GL13.GL_SAMPLES);
	}

	/** @return the largest number of samples a multisample renderbuffer can have */
	public static int maxSamples() {
		if (!FacadeMode.callsGl()) {
			return OpenGL.NULL_MAX_SAMPLES;
		}
		return GL11.glGetInteger(GL30.GL_MAX_SAMPLES);
	}

	// --- Textures (enums instead of GL constants) ---

	/**
	 * Allocate the level 0 of the texture 2D bound, without data.
	 * @param format the storage format
	 * @param width width in pixels
	 * @param height height in pixels
	 */
	public static void texImage2D(final TextureFormat format, final int width, final int height) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format.internalFormat(), width, height, 0, format.pixelFormat(),
				format.pixelType(), (ByteBuffer) null);
		OpenGL.CACHE.textureImageSet();
		OpenGL.checkGlError("glTexImage2D");
	}

	/**
	 * Upload the level 0 of the texture 2D bound from bytes (the layout is the one of the format).
	 * @param format the storage format
	 * @param width width in pixels
	 * @param height height in pixels
	 * @param data the pixels, a direct buffer
	 */
	public static void texImage2D(
			final TextureFormat format,
			final int width,
			final int height,
			final ByteBuffer data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format.internalFormat(), width, height, 0, format.pixelFormat(),
				format.pixelType(), data);
		OpenGL.CACHE.textureImageSet();
		OpenGL.checkGlError("glTexImage2D");
	}

	/**
	 * Upload the level 0 of the texture 2D bound from floats ({@link TextureFormat#R32F}...).
	 * @param format the storage format
	 * @param width width in pixels
	 * @param height height in pixels
	 * @param data the pixels, a direct buffer
	 */
	public static void texImage2D(
			final TextureFormat format,
			final int width,
			final int height,
			final FloatBuffer data) {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format.internalFormat(), width, height, 0, format.pixelFormat(),
				format.pixelType(), data);
		OpenGL.CACHE.textureImageSet();
		OpenGL.checkGlError("glTexImage2D");
	}

	/**
	 * Set the row alignment of the pixels uploaded to a texture.
	 * @param alignment 1, 2, 4 or 8 bytes
	 */
	public static void pixelStoreUnpackAlignment(final int alignment) {
		if (FacadeMode.callsGl()) {
			OpenGL.handBack();
			GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, alignment);
		}
		OpenGL.CACHE.unpackAlignmentSet(alignment);
		OpenGL.checkGlError("glPixelStorei");
	}

	/** Turn the shadow comparison of the texture 2D bound off: the shader reads the raw depth. */
	public static void setTexture2DCompareNone() {
		if (!FacadeMode.callsGl()) {
			return;
		}
		GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
	}

	// --- Draw calls and buffers ---

	/**
	 * Draw the indexed vertices of the vertex array bound, from a given index.
	 * @param mode what to draw
	 * @param vertexCount number of indices
	 * @param firstIndex index (not byte) of the first one
	 */
	public static void drawElements(final RenderMode mode, final int vertexCount, final int firstIndex) {
		FacadeMode.check();
		if (OpenGL.STATE.getProgram() >= 0) {
			OpenGL.updateAllFlags();
			if (!FacadeMode.callsGl()) {
				return;
			}
			GL11.glDrawElements(OpenGL.CONVERT_RENDER_MODE.get(mode), vertexCount, GL11.GL_UNSIGNED_INT,
					(long) firstIndex * Integer.BYTES);
			OpenGL.checkGlError("glDrawElements");
		}
	}

	/**
	 * Allocate a direct float buffer in the native order, which the upload methods take.
	 * @param count number of floats
	 * @return the buffer
	 */
	public static FloatBuffer createFloatBuffer(final int count) {
		FacadeMode.check();
		return ByteBuffer.allocateDirect(count * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
	}

	/**
	 * Allocate a direct byte buffer in the native order, which the upload methods take.
	 * @param count number of bytes
	 * @return the buffer
	 */
	public static ByteBuffer createByteBuffer(final int count) {
		FacadeMode.check();
		return ByteBuffer.allocateDirect(count).order(ByteOrder.nativeOrder());
	}

	// --- Programs ---

	/**
	 * What the driver says of a program: linked or not, number of shaders attached, info log.
	 * @param prog the program id
	 * @return its status
	 */
	public static ProgramStatus programStatus(final int prog) {
		final boolean gl = FacadeMode.callsGl();
		if (prog <= 0) {
			return new ProgramStatus(false, 0, "no program");
		}
		if (!gl) {
			// nothing to link: linked, with its two shaders
			return new ProgramStatus(true, 2, "");
		}
		final boolean linked = GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_TRUE;
		final int attached = GL20.glGetProgrami(prog, GL20.GL_ATTACHED_SHADERS);
		return new ProgramStatus(linked, attached, GL20.glGetProgramInfoLog(prog, 500));
	}

	private OpenGL() {}

}
