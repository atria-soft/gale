package org.atriasoft.gale.render.gl;

/** The OpenGL capabilities the state cache tracks (what {@code glEnable} and {@code glDisable} take; not all are supported by every platform). */
enum GlFlag {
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
