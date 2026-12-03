package org.atriasoft.gale.render;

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
 * {@code GlInterop.} in the code of the module (comments and strings left out) can only go down, so that new code goes to the
 * render API. A count above its ceiling fails (draw through {@code RenderDevice}); a count below it fails too, until the
 * ceiling is lowered to it. The facade and GlInterop themselves are not counted.
 */
class FacadeRatchetTest {
	private static final String SOURCE_FOLDER = "src/main";
	/** The facade and the bridge themselves. */
	private static final List<String> EXCLUDED = List.of("org/atriasoft/gale/backend3d/OpenGL.java", "org/atriasoft/gale/render/gl/GlInterop.java");
	/** Uses of {@code OpenGL.} allowed: debt to remove by lot R4 of gale/doc/RENDER_BACKENDS.md. */
	private static final int OPENGL_CEILING = 200;
	/** Uses of {@code GlInterop.} allowed. */
	private static final int GL_INTEROP_CEILING = 23;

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
		final Pattern openGl = Pattern.compile("(?<![\\w$])OpenGL\\.");
		final Pattern glInterop = Pattern.compile("(?<![\\w$])GlInterop\\.");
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
				final Matcher openGlMatcher = openGl.matcher(code);
				while (openGlMatcher.find()) {
					openGlUses.merge(relative, 1, Integer::sum);
				}
				final Matcher glInteropMatcher = glInterop.matcher(code);
				while (glInteropMatcher.find()) {
					glInteropUses.merge(relative, 1, Integer::sum);
				}
			}
		}
		assertTrue(files > 100, "the scan must see the whole module, saw " + files + " files");
		final List<String> errors = new ArrayList<>();
		FacadeRatchetTest.check("OpenGL.", FacadeRatchetTest.OPENGL_CEILING, openGlUses, errors);
		FacadeRatchetTest.check("GlInterop.", FacadeRatchetTest.GL_INTEROP_CEILING, glInteropUses, errors);
		assertTrue(errors.isEmpty(), String.join("\n", errors));
	}

	@Test
	void commentsAndStringsAreNotCounted() {
		final String source = "// OpenGL.clear\n/* OpenGL.flush */ String a = \"OpenGL.x\"; char b = '\\''; OpenGL.lock(); MyOpenGL.y();"
				+ " a.OpenGL.z(); String c = \"\"\"\nOpenGL.w\n\"\"\";";
		final Matcher matcher = Pattern.compile("(?<![\\w$])OpenGL\\.").matcher(FacadeRatchetTest.code(source));
		int count = 0;
		while (matcher.find()) {
			count++;
		}
		assertTrue(count == 2, "OpenGL.lock and a.OpenGL.z only, found " + count);
	}
}
