package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL.ShaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The include directive of the shader sources (moved from ege's ShaderAssembler). */
class ShaderIncludesTest {
	@Test
	void anIncludeIsReplacedWhereItStands() {
		final Map<String, String> files = Map.of("a.glsl", "float a;\n", "b.glsl", "#include \"a.glsl\"\nfloat b;");
		final String out = ShaderIncludes.expand("#version 400\n  #include \"b.glsl\"\nvoid main() {}\n", files::get);
		assertEquals("#version 400\n#line 1\n#line 1\nfloat a;\n#line 2\nfloat b;\n#line 3\nvoid main() {}\n", out);
	}

	@Test
	void lineDirectivesPointBackAtTheRealLines() {
		final String out = ShaderIncludes.expand("a\nb\n#include \"x\"\nc", name -> "x1\nx2\n");
		assertEquals("a\nb\n#line 1\nx1\nx2\n#line 4\nc", out);
	}

	@Test
	void theResolverReceivesTheNameAsWritten() {
		final StringBuilder seen = new StringBuilder();
		ShaderIncludes.expand("#include \"gale:view_scene.glsl\"\n#include \"shadow/csm.glsl\"\n", name -> {
			seen.append(name).append(';');
			return "";
		});
		assertEquals("gale:view_scene.glsl;shadow/csm.glsl;", seen.toString());
	}

	@Test
	void anIncludeWithoutLibraryIsReadInTheLibraryOfTheIncludingFile() {
		final Map<String, String> files = new HashMap<>();
		files.put("gale:view.glsl", "#include \"inner.glsl\"\n#include \"ege:csm.glsl\"\n#include \"after.glsl\"\n");
		files.put("gale:inner.glsl", "float galeInner;\n");
		files.put("gale:after.glsl", "float galeAfter;\n");
		files.put("ege:csm.glsl", "#include \"cascade.glsl\"\n");
		files.put("ege:cascade.glsl", "float egeCascade;\n");
		files.put("dementia:own.glsl", "float dementiaOwn;\n#include \"gale:view.glsl\"\n");
		final List<String> asked = new ArrayList<>();
		final String out = ShaderIncludes.expand("#version 450\n#include \"own.glsl\"\n", "dementia", name -> {
			asked.add(name);
			return files.get(name);
		});
		assertEquals(List.of("dementia:own.glsl", "gale:view.glsl", "gale:inner.glsl", "ege:csm.glsl", "ege:cascade.glsl", "gale:after.glsl"), asked);
		assertTrue(out.contains("float dementiaOwn;") && out.contains("float galeInner;") && out.contains("float egeCascade;") && out.contains("float galeAfter;"), out);
	}

	@Test
	void withoutADefaultLibraryTheNamesStayAsWrittenUntilAFileNamesItsLibrary() {
		final Map<String, String> files = Map.of("shadow/csm.glsl", "#include \"sub.glsl\"\n", "sub.glsl", "float sub;\n");
		final List<String> asked = new ArrayList<>();
		ShaderIncludes.expand("#include \"shadow/csm.glsl\"\n", name -> {
			asked.add(name);
			return files.get(name);
		});
		assertEquals(List.of("shadow/csm.glsl", "sub.glsl"), asked, "ege's expand(source, resolver) keeps resolving what it was given");
	}

	@Test
	void aCycleAcrossLibrariesIsRefused() {
		final Map<String, String> files = Map.of("a:x.glsl", "#include \"b:y.glsl\"\n", "b:y.glsl", "#include \"a:x.glsl\"\n");
		assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.expand("#include \"a:x.glsl\"\n", "a", files::get));
	}

	@Test
	void aLibraryPrefixSplitsTheName() {
		assertArrayEquals(new String[] { "gale", "view_scene.glsl" }, ShaderIncludes.splitName("gale:view_scene.glsl", "ege"));
		assertArrayEquals(new String[] { "ege", "shadow/csm.glsl" }, ShaderIncludes.splitName("Ege:shadow/csm.glsl", null));
		assertArrayEquals(new String[] { "ege", "shadow/csm.glsl" }, ShaderIncludes.splitName("shadow/csm.glsl", "ege"));
		assertArrayEquals(new String[] { null, "x.glsl" }, ShaderIncludes.splitName("x.glsl", null));
	}

	@Test
	void onlyTheFirstQuotedTokenCounts() {
		final String out = ShaderIncludes.expand("#include \"a\" \"b\" // \"c\"\n", name -> "[" + name + "]");
		assertEquals("#line 1\n[a]\n#line 2\n", out);
	}

	@Test
	void theDirectiveMustBeExactlyInclude() {
		final String source = "#includes \"a\"\n#include_next \"a\"\n";
		assertEquals(source, ShaderIncludes.expand(source, name -> {
			throw new AssertionError(name);
		}));
		assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.expand("#include\n", name -> ""));
		assertEquals("#line 1\nz\n#line 2", ShaderIncludes.expand("\t#include\t\"a\"", name -> "z"));
	}

	@Test
	void anIncludeInsideABlockCommentIsIgnored() {
		final String source = "/*\n#include \"nope\"\n*/\n// #include \"nope\"\nfloat a; /* x\n#include \"nope\" */\n";
		assertEquals(source, ShaderIncludes.expand(source, name -> {
			throw new AssertionError(name);
		}));
		final String after = "/* c */ float a;\n#include \"a\"";
		assertEquals("/* c */ float a;\n#line 1\nz\n#line 3", ShaderIncludes.expand(after, name -> "z"));
	}

	@Test
	void badIncludesAreRefused() {
		assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.expand("#include \"x\"\n", name -> null));
		assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.expand("#include x\n", name -> ""));
		assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.expand("#include \"x\"\n", name -> "#include \"x\"\n"));
	}

	@Test
	void aSourceWithoutIncludeIsUntouched() {
		final String source = "#version 400\nvoid main() {}";
		assertEquals(source, ShaderIncludes.expand(source, name -> null));
	}

	@Test
	void theAssembledTextIsCachedPerDefaultLibraryUntilInvalidated(@TempDir final Path directory) throws IOException {
		final Path file = directory.resolve("t.frag");
		Files.writeString(file, "one", StandardCharsets.UTF_8);
		final Uri uri = new Uri("FILE", file.toAbsolutePath().toString());
		ShaderIncludes.invalidate();
		assertEquals("one", ShaderIncludes.assemble(uri));
		Files.writeString(file, "two", StandardCharsets.UTF_8);
		assertEquals("one", ShaderIncludes.assemble(uri));
		ShaderIncludes.invalidate();
		assertEquals("two", ShaderIncludes.assemble(uri));
		assertEquals("two", ShaderIncludes.shader(uri, ShaderType.FRAGMENT).firstText());
		Files.delete(file);
		ShaderIncludes.invalidate();
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.assemble(uri));
		assertTrue(error.getMessage().contains(uri.toString()), error.getMessage());
	}

	@Test
	void aMissingIncludeNamesTheShaderAndTheInclude(@TempDir final Path directory) throws IOException {
		Gale.init();
		final Path file = directory.resolve("t.frag");
		Files.writeString(file, "#version 450\n#include \"gale:nope.glsl\"\n", StandardCharsets.UTF_8);
		final Uri uri = new Uri("FILE", file.toAbsolutePath().toString());
		ShaderIncludes.invalidate();
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> ShaderIncludes.assemble(uri));
		assertTrue(error.getMessage().contains(uri.toString()) && error.getMessage().contains("gale:nope.glsl"), error.getMessage());
	}
}
