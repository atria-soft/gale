package org.atriasoft.gale.render.gl.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.atriasoft.gale.render.gl.gen.GlBindgen.Output;
import org.atriasoft.gale.render.gl.gen.GlBindgen.Subset;
import org.atriasoft.gale.render.gl.gen.GlHeader.Prototype;
import org.junit.jupiter.api.Test;

/** The reader of glcorearb.h, the reader of the list and the choices of the generator, on a small header (no system header, no C compiler). */
class GlBindgenTest {
	/** A header in the shape of glcorearb.h: a version block, a later one, an extension and its end markers. */
	private static final String HEADER = """
			#ifndef GL_VERSION_1_0
			#define GL_VERSION_1_0 1
			typedef unsigned int GLenum;
			#define GL_FALSE                          0
			#define GL_TRUE                           1
			#define GL_COLOR_BUFFER_BIT               0x00004000
			#define GL_TIMEOUT_IGNORED                0xFFFFFFFFFFFFFFFFull
			#define GL_INVALID_INDEX                  0xFFFFFFFFu
			#ifdef GL_GLEXT_PROTOTYPES
			GLAPI void APIENTRY glClear (GLbitfield mask);
			GLAPI GLenum APIENTRY glGetError (void);
			GLAPI const GLubyte *APIENTRY glGetString (GLenum name);
			GLAPI void APIENTRY glShaderSource (GLuint shader, GLsizei count, const GLchar *const*string, const GLint *length);
			GLAPI void APIENTRY glGetFloatv (GLenum pname, GLfloat *data);
			#endif
			#endif /* GL_VERSION_1_0 */
			#ifndef GL_VERSION_4_6
			#define GL_VERSION_4_6 1
			#define GL_POLYGON_OFFSET_CLAMP           0x8E1B
			#ifdef GL_GLEXT_PROTOTYPES
			GLAPI void APIENTRY glPolygonOffsetClamp (GLfloat factor, GLfloat units, GLfloat clamp);
			#endif
			#endif /* GL_VERSION_4_6 */
			#ifndef GL_KHR_debug
			#define GL_KHR_debug 1
			#define GL_DEBUG_OUTPUT                   0x92E0
			#ifdef GL_GLEXT_PROTOTYPES
			GLAPI void APIENTRY glDebugMessageCallback (GLDEBUGPROC callback, const void *userParam);
			GLAPI void APIENTRY glFunction (GLenum default);
			#endif
			#endif /* GL_KHR_debug */
			#ifndef GL_ARB_polygon_offset_clamp
			#define GL_ARB_polygon_offset_clamp 1
			#endif /* GL_ARB_polygon_offset_clamp */
			""";

	private static GlHeader header() throws IOException {
		return GlHeader.parse(GlBindgenTest.HEADER.getBytes(StandardCharsets.UTF_8));
	}

	private static Output generate(final String subset) throws IOException {
		return GlBindgen.generate(GlBindgenTest.header(), subset.getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void theHeaderGivesPrototypesConstantsAndTheirBlocks() throws IOException {
		final GlHeader header = GlBindgenTest.header();
		assertEquals(Set.of("GL_KHR_debug", "GL_ARB_polygon_offset_clamp"), header.extensions);
		assertEquals("GL_VERSION_1_0", header.prototypes.get("glClear").block());
		assertEquals("GL_VERSION_4_6", header.prototypes.get("glPolygonOffsetClamp").block());
		assertEquals("GL_KHR_debug", header.prototypes.get("glDebugMessageCallback").block());
		assertEquals(45, GlHeader.versionOf("GL_VERSION_4_5"));
		assertEquals(10, GlHeader.versionOf("GL_VERSION_1_0"));
		assertEquals(0, GlHeader.versionOf("GL_KHR_debug"));
		assertEquals(0x4000L, header.constants.get("GL_COLOR_BUFFER_BIT").value());
		assertEquals(-1L, header.constants.get("GL_TIMEOUT_IGNORED").value(), "all the bits of 64");
		assertEquals(0xFFFFFFFFL, header.constants.get("GL_INVALID_INDEX").value());
		assertEquals(1L, header.constants.get("GL_TRUE").value());
		assertNull(header.constants.get("GL_VERSION_1_0"), "the macro of a block is not a constant of the subset");
	}

	@Test
	void theTypesAndTheNamesOfTheParametersAreRead() throws IOException {
		final GlHeader header = GlBindgenTest.header();
		final Prototype source = header.prototypes.get("glShaderSource");
		assertEquals(List.of("GLuint", "GLsizei", "const GLchar *const*", "const GLint *"), source.params().stream().map(GlHeader.Param::type).toList());
		assertEquals(List.of("shader", "count", "string", "length"), source.params().stream().map(GlHeader.Param::name).toList());
		assertEquals("const GLubyte *", header.prototypes.get("glGetString").returnType());
		assertEquals("GLenum", header.prototypes.get("glGetError").returnType());
		assertTrue(header.prototypes.get("glGetError").params().isEmpty(), "(void) is no parameter");
	}

	@Test
	void theListIsReadWithItsOptions() throws IOException {
		final Subset subset = GlBindgen.readSubset(List.of("# comment", "", "extension GL_KHR_debug  # trailing", "extension GL_EXT_x name-only",
				"function glClear critical", "function glPolygonOffsetClamp critical also=GL_ARB_polygon_offset_clamp", "constant GL_TRUE"));
		assertEquals(2, subset.extensions().size());
		assertTrue(subset.extensions().get(1).nameOnly());
		assertTrue(subset.functions().get(0).critical());
		assertEquals("GL_ARB_polygon_offset_clamp", subset.functions().get(1).also());
		assertEquals(List.of("GL_TRUE"), subset.constants());
		assertThrows(IOException.class, () -> GlBindgen.readSubset(List.of("function")), "no name");
		assertThrows(IOException.class, () -> GlBindgen.readSubset(List.of("function glClear fast")), "unknown option");
		assertThrows(IOException.class, () -> GlBindgen.readSubset(List.of("struct VkX")), "unknown kind");
		assertThrows(IOException.class, () -> GlBindgen.readSubset(List.of("function glClear", "function glClear")), "listed twice");
		assertThrows(IOException.class, () -> GlBindgen.readSubset(List.of("extension GL_X maybe")), "unknown extension option");
	}

	@Test
	void aFunctionUpToTheRequiredVersionIsLinkedByTheConstructorAndALaterOneOnRequest() throws IOException {
		final Output output = GlBindgenTest.generate("extension GL_ARB_polygon_offset_clamp\nextension GL_KHR_debug\nfunction glClear critical\nfunction glGetString\n"
				+ "function glPolygonOffsetClamp critical also=GL_ARB_polygon_offset_clamp\nfunction glDebugMessageCallback\nconstant GL_COLOR_BUFFER_BIT\n");
		final String functions = output.files().get("GlFunctions.java");
		assertTrue(functions.contains("private final MethodHandle glClear;"), "required: final");
		assertTrue(functions.contains("private MethodHandle glPolygonOffsetClamp;"), "4.6: linked later");
		assertTrue(functions.contains("private MethodHandle glDebugMessageCallback;"), "extension: linked later");
		assertTrue(functions.contains("this.glClear = Gl.link(provider, \"glClear\", FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT), this.criticalCalls, absent);"),
				"critical follows the device");
		assertTrue(functions.contains("this.glGetString = Gl.link(provider, \"glGetString\", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT), false, absent);"),
				"the others never");
		assertTrue(functions.contains("if (version >= 46 || extensions.contains(Gl.GL_ARB_POLYGON_OFFSET_CLAMP_EXTENSION_NAME)) {"), "version or the extension that also has it");
		assertTrue(functions.contains("if (extensions.contains(Gl.GL_KHR_DEBUG_EXTENSION_NAME)) {"), "the extension of its block");
		assertTrue(functions.contains("throw Gl.missing(\"glPolygonOffsetClamp\");"), "an optional function that was not linked names itself");
		assertFalse(functions.contains("throw Gl.missing(\"glClear\");"), "a required one has no such test");
		assertTrue(output.files().get("Gl.java").contains("public static final int GL_COLOR_BUFFER_BIT = 0x00004000;"));
	}

	@Test
	void theTypesAreCheckedAndEveryPrototypeIsAssertedAgainstTheHeader() throws IOException {
		final Output output = GlBindgenTest.generate("function glShaderSource\nfunction glGetError\nconstant GL_TRUE\nconstant GL_TIMEOUT_IGNORED\n");
		assertTrue(output.checkProgram().contains("FUNCTION(glShaderSource, void, GLuint, GLsizei, const GLchar *const*, const GLint *);"));
		assertTrue(output.checkProgram().contains("FUNCTION(glGetError, GLenum, void);"));
		assertEquals(List.of("T GLenum 4 1", "T GLsizei 4 1", "T GLuint 4 1", "F glGetError", "F glShaderSource", "C GL_TIMEOUT_IGNORED 18446744073709551615",
				"C GL_TRUE 1"), output.expectedCheck());
		assertTrue(output.files().get("Gl.java").contains("public static final long GL_TIMEOUT_IGNORED = 0xFFFFFFFFFFFFFFFFL;"), "above 32 bits: a long");
		assertTrue(output.files().get("Gl.java").contains("public static final int GL_TRUE = 1;"));
	}

	@Test
	void aParameterNamedLikeAJavaKeywordIsRenamed() throws IOException {
		final Output output = GlBindgenTest.generate("extension GL_KHR_debug\nfunction glFunction\n");
		assertTrue(output.files().get("GlFunctions.java").contains("public void glFunction(final int default_)"));
	}

	@Test
	void whatTheHeaderDoesNotHaveStopsTheGenerator() {
		assertThrows(IOException.class, () -> GlBindgenTest.generate("function glNothing\n"), "no such function");
		assertThrows(IOException.class, () -> GlBindgenTest.generate("constant GL_NOTHING\n"), "no such constant");
		assertThrows(IOException.class, () -> GlBindgenTest.generate("function glDebugMessageCallback\n"), "an extension function needs its extension listed");
		assertThrows(IOException.class, () -> GlBindgenTest.generate("function glClear also=GL_KHR_debug\n"), "also= needs its extension listed");
		assertThrows(IOException.class, () -> GlBindgenTest.generate("extension GL_EXT_unknown\n"), "an extension of the header, or name-only");
		assertThrows(IOException.class, () -> GlBindgenTest.generate("extension GL_KHR_debug name-only\n"), "name-only is for what the header does not have");
	}

	@Test
	void aTypeThatTheTableDoesNotKnowStopsTheGeneratorOnItsFunction() {
		final String header = GlBindgenTest.HEADER.replace("GLAPI void APIENTRY glClear (GLbitfield mask);", "GLAPI void APIENTRY glClear (GLweird mask);");
		final IOException error = assertThrows(IOException.class,
				() -> GlBindgen.generate(GlHeader.parse(header.getBytes(StandardCharsets.UTF_8)), "function glClear\n".getBytes(StandardCharsets.UTF_8)));
		assertTrue(error.getMessage().contains("GLweird") && error.getMessage().contains("glClear"), error.getMessage());
	}

	/** The functions that wait, read back, compile or report an error are never critical (SDL_S5.md section 3.5): a critical call holds the thread out of the safe points of the GC. */
	@Test
	void theListNeverMarksAFunctionThatWaitsOrReadsBackAsCritical() throws IOException {
		final Set<String> never = Set.of("glClientWaitSync", "glReadPixels", "glGetTextureSubImage", "glMapNamedBufferRange", "glCompileShader", "glLinkProgram",
				"glGetError", "glFenceSync", "glGetString", "glGetStringi", "glGetIntegerv", "glGetFloatv", "glGetProgramiv", "glGetShaderiv", "glGetProgramInfoLog",
				"glGetShaderInfoLog", "glDebugMessageCallback", "glDebugMessageControl", "glPushDebugGroup", "glPopDebugGroup", "glObjectLabel", "glShaderSource",
				"glNamedBufferSubData", "glNamedBufferStorage", "glTextureSubImage2D", "glTextureSubImage3D", "glGetNamedBufferSubData", "glDrawArrays", "glDrawElements", "glDrawElementsBaseVertex", "glUseProgram");
		final Subset subset = GlBindgen.readSubset(Files.readAllLines(Path.of("../tools/gl-subset.txt")));
		final Map<String, Boolean> critical = new TreeMap<>();
		subset.functions().forEach(function -> critical.put(function.name(), function.critical()));
		for (final String name : never) {
			assertTrue(critical.containsKey(name), name + " is in the list");
			assertFalse(critical.get(name), name + " must not be critical");
		}
		assertTrue(critical.get("glViewport") && critical.get("glProgramUniform4fv"), "states and uniforms are");
	}
}
