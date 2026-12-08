package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * LWJGL stays in the OpenGL backend (lot R4.6h of gale/doc/RENDER_R4_EDITORS.md): no class of gale outside render.gl mentions
 * org.lwjgl, source or compiled (the render API, the windows, the context, the resources: the AWT window asks the render backend
 * for its canvas). Only render.gl may. (The sources of the tests are not scanned: the check application of the OpenGL device opens an AWT
 * canvas of LWJGL itself.)
 */
class RenderApiLwjglRatchetTest {
	private static final Path MAIN = Path.of("src/main/org/atriasoft/gale");
	private static final List<Path> ROOTS = List.of(RenderApiLwjglRatchetTest.MAIN);
	private static final Path GL_BACKEND = Path.of("src/main/org/atriasoft/gale/render/gl");
	private static final Pattern LWJGL = Pattern.compile("org\\.lwjgl");

	@Test
	void noClassOutsideTheOpenGlBackendMentionsLwjgl() throws IOException {
		final List<String> offenders = new ArrayList<>();
		int files = 0;
		for (final Path root : RenderApiLwjglRatchetTest.ROOTS) {
			try (Stream<Path> walk = Files.walk(root)) {
				for (final Path file : walk.filter(path -> path.toString().endsWith(".java") && !path.startsWith(GL_BACKEND)).toList()) {
					files++;
					final List<String> lines = Files.readAllLines(file);
					for (int i = 0; i < lines.size(); i++) {
						if (LWJGL.matcher(lines.get(i)).find()) {
							offenders.add(MAIN.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
						}
					}
				}
			}
		}
		assertTrue(files > 250, "the scan must see the whole of gale, saw " + files + " files");
		assertEquals(List.of(), offenders, "LWJGL leaked out of the OpenGL backend");
	}

	@Test
	void compiledClassesDoNotReferenceLwjglEither() throws IOException {
		final Path classes = Path.of("target/classes/org/atriasoft/gale");
		if (!Files.isDirectory(classes)) {
			return;
		}
		final byte[] needle = "org/lwjgl".getBytes(StandardCharsets.US_ASCII);
		final List<String> offenders = new ArrayList<>();
		{
			try (Stream<Path> walk = Files.walk(classes)) {
				for (final Path file : walk.filter(path -> path.toString().endsWith(".class") && !path.startsWith(classes.resolve("render/gl")))
						.toList()) {
					if (contains(Files.readAllBytes(file), needle)) {
						offenders.add(classes.relativize(file).toString());
					}
				}
			}
		}
		assertEquals(List.of(), offenders);
	}

	private static boolean contains(final byte[] haystack, final byte[] needle) {
		for (int i = 0; i + needle.length <= haystack.length; i++) {
			int j = 0;
			while (j < needle.length && haystack[i + j] == needle[j]) {
				j++;
			}
			if (j == needle.length) {
				return true;
			}
		}
		return false;
	}
}
