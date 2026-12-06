package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Ratchet on the deprecated facade (gale/doc/RENDER_API.md section 4, lot R2.8): the uses of {@code OpenGL.} and of
 * {@code GlInterop.} in the code of the module (comments, strings and import lines left out; a method reference
 * {@code OpenGL::x} counts like a call) can only go down, so that new code goes to the render API. A count above its ceiling
 * fails (draw through {@code RenderDevice}); a count below it fails too, until the ceiling is lowered to it. A static import of
 * a member of either class (or of all of them) fails outright: it would hide the uses from the count.
 * The facade and GlInterop themselves are not counted.
 */
class FacadeRatchetTest {
	private static final String SOURCE_FOLDER = "src/main";
	/** The facade and the bridge themselves. */
	private static final List<String> EXCLUDED = List.of("org/atriasoft/gale/backend3d/OpenGL.java", "org/atriasoft/gale/render/gl/GlInterop.java");
	/** Uses of {@code OpenGL.} allowed: debt to remove by lot R4 of gale/doc/RENDER_BACKENDS.md. */
	private static final int OPENGL_CEILING = 180;
	/** Uses of {@code GlInterop.} allowed. */
	private static final int GL_INTEROP_CEILING = 21;

	/** An import statement: the names it brings in are not uses, only the code that follows is. */
	private static final Pattern IMPORT = Pattern.compile("\\bimport\\s[^;]*;");
	/** A static import of anything of the facade or of GlInterop, nested types included, or of all of it. */
	private static final Pattern STATIC_IMPORT = Pattern
			.compile("\\bimport\\s+static\\s[^;]*(?<![\\w$])(?:OpenGL|GlInterop)(?![\\w$])[^;]*;");

	/**
	 * The code of a Java source: its comments, strings, text blocks and characters each become a space.
	 * @param source the source
	 * @return the code alone
	 */
	static String code(final String source) {
		final StringBuilder out = new StringBuilder(source.length());
		final int length = source.length();
		int i = 0;
		while (i < length) {
			final char c = source.charAt(i);
			if (source.startsWith("//", i)) {
				while (i < length && source.charAt(i) != '\n') {
					i++;
				}
				out.append(' ');
			} else if (source.startsWith("/*", i)) {
				final int end = source.indexOf("*/", i + 2);
				i = end < 0 ? length : end + 2;
				out.append(' ');
			} else if (source.startsWith("\"\"\"", i)) {
				final int end = source.indexOf("\"\"\"", i + 3);
				i = end < 0 ? length : end + 3;
				out.append(' ');
			} else if (c == '"' || c == '\'') {
				i++;
				while (i < length && source.charAt(i) != c && source.charAt(i) != '\n') {
					if (source.charAt(i) == '\\') {
						i++;
					}
					i++;
				}
				i++;
				out.append(' ');
			} else {
				out.append(c);
				i++;
			}
		}
		return out.toString();
	}

	/** A use of a class of the facade: a member ({@code OpenGL.x}) or a method reference ({@code OpenGL::x}). */
	private static Pattern use(final String name) {
		return Pattern.compile("(?<![\\w$])" + name + "(?:\\.|::)");
	}

	private static int count(final Pattern pattern, final String code) {
		final Matcher matcher = pattern.matcher(code);
		int count = 0;
		while (matcher.find()) {
			count++;
		}
		return count;
	}

	private static void check(final String name, final int ceiling, final Map<String, Integer> perFile, final List<String> errors) {
		final int count = perFile.values().stream().mapToInt(Integer::intValue).sum();
		if (count > ceiling) {
			final List<String> files = perFile.entrySet().stream().sorted(Map.Entry.<String, Integer> comparingByValue(Comparator.reverseOrder()))
					.limit(15).map(entry -> entry.getValue() + " " + entry.getKey()).toList();
			errors.add(count + " uses of " + name + " in " + FacadeRatchetTest.SOURCE_FOLDER + ", " + ceiling + " allowed: new code draws through the"
					+ " render API (org.atriasoft.gale.render.RenderDevice, gale/doc/RENDER_API.md). Most uses: " + files);
		} else if (count < ceiling) {
			errors.add(count + " uses of " + name + " left, below the ceiling " + ceiling + ": lower it to " + count + " in " + FacadeRatchetTest.class.getSimpleName());
		}
	}

	@Test
	void theUsesOfTheFacadeOnlyGoDown() throws IOException {
		final Path root = Paths.get(FacadeRatchetTest.SOURCE_FOLDER);
		assertTrue(Files.isDirectory(root), "source folder not found: " + root.toAbsolutePath());
		final Pattern openGl = FacadeRatchetTest.use("OpenGL");
		final Pattern glInterop = FacadeRatchetTest.use("GlInterop");
		final List<String> staticImports = new ArrayList<>();
		final Map<String, Integer> openGlUses = new TreeMap<>();
		final Map<String, Integer> glInteropUses = new TreeMap<>();
		int files = 0;
		try (Stream<Path> walk = Files.walk(root)) {
			for (final Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
				final String relative = root.relativize(file).toString().replace('\\', '/');
				if (FacadeRatchetTest.EXCLUDED.contains(relative)) {
					continue;
				}
				files++;
				final String code = FacadeRatchetTest.code(Files.readString(file, StandardCharsets.UTF_8));
				if (FacadeRatchetTest.STATIC_IMPORT.matcher(code).find()) {
					staticImports.add(relative);
				}
				final String body = FacadeRatchetTest.IMPORT.matcher(code).replaceAll(" ");
				openGlUses.merge(relative, FacadeRatchetTest.count(openGl, body), Integer::sum);
				glInteropUses.merge(relative, FacadeRatchetTest.count(glInterop, body), Integer::sum);
			}
		}
		assertTrue(files > 100, "the scan must see the whole module, saw " + files + " files");
		openGlUses.values().removeIf(count -> count == 0);
		glInteropUses.values().removeIf(count -> count == 0);
		final List<String> errors = new ArrayList<>();
		if (!staticImports.isEmpty()) {
			errors.add("static import of OpenGL or GlInterop (it hides the uses from the count; write OpenGL.x): " + staticImports);
		}
		FacadeRatchetTest.check("OpenGL.", FacadeRatchetTest.OPENGL_CEILING, openGlUses, errors);
		FacadeRatchetTest.check("GlInterop.", FacadeRatchetTest.GL_INTEROP_CEILING, glInteropUses, errors);
		assertTrue(errors.isEmpty(), String.join("\n", errors));
	}

	@Test
	void commentsAndStringsAreNotCounted() {
		final String source = "// OpenGL.clear\n/* OpenGL.flush */ String a = \"OpenGL.x\"; char b = '\\''; OpenGL.lock(); MyOpenGL.y();"
				+ " a.OpenGL.z(); String c = \"\"\"\nOpenGL.w\n\"\"\";";
		assertEquals(2, FacadeRatchetTest.count(FacadeRatchetTest.use("OpenGL"), FacadeRatchetTest.code(source)), "OpenGL.lock and a.OpenGL.z only");
	}

	@Test
	void methodReferencesCountAndImportsDoNot() {
		final String source = "import org.atriasoft.gale.backend3d.OpenGL;\nimport org.atriasoft.gale.backend3d.OpenGL.Flag;\n"
				+ "class A { void f() { run(OpenGL::lock); OpenGL.lock(); Supplier<Object> s = GlInterop::capacityFor; } }";
		final String body = FacadeRatchetTest.IMPORT.matcher(FacadeRatchetTest.code(source)).replaceAll(" ");
		assertEquals(2, FacadeRatchetTest.count(FacadeRatchetTest.use("OpenGL"), body), "OpenGL::lock and OpenGL.lock, not the imports");
		assertEquals(1, FacadeRatchetTest.count(FacadeRatchetTest.use("GlInterop"), body), "GlInterop::capacityFor");
	}

	@Test
	void aStaticImportOfTheFacadeIsFound() {
		for (final String statement : List.of("import static org.atriasoft.gale.backend3d.OpenGL.*;", "import static org.atriasoft.gale.backend3d.OpenGL.clear;",
				"import static org.atriasoft.gale.backend3d.OpenGL.Flag.flag_blend;", "import static org.atriasoft.gale.render.gl.GlInterop.glName;",
				"import  static  org.atriasoft.gale.render.gl.GlInterop.*;")) {
			assertTrue(FacadeRatchetTest.STATIC_IMPORT.matcher(FacadeRatchetTest.code(statement)).find(), statement);
		}
		for (final String statement : List.of("import org.atriasoft.gale.backend3d.OpenGL;", "import static org.atriasoft.etk.Color.BLACK;",
				"import static org.atriasoft.gale.backend3d.MyOpenGL.x;")) {
			assertFalse(FacadeRatchetTest.STATIC_IMPORT.matcher(FacadeRatchetTest.code(statement)).find(), statement);
		}
	}
}
