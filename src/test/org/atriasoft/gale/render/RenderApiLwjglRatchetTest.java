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
 * The backend-neutral API must stay free of LWJGL: no class of render, render.nil or render.shader mentions org.lwjgl (ratchet
 * at 0), nor any of the windows (window, window.awt, window.headless: the AWT window asks the render backend for its canvas)
 * or of the context. Only the OpenGL backend, render.gl, may.
 */
class RenderApiLwjglRatchetTest {
	private static final Path MAIN = Path.of("src/main/org/atriasoft/gale");
	private static final Path SOURCES = Path.of("src/main/org/atriasoft/gale/render");
	private static final List<Path> ROOTS = List.of(RenderApiLwjglRatchetTest.SOURCES, Path.of("src/main/org/atriasoft/gale/window"),
			Path.of("src/main/org/atriasoft/gale/context"));
	private static final Path GL_BACKEND = Path.of("src/main/org/atriasoft/gale/render/gl");
	private static final Pattern LWJGL = Pattern.compile("org\\.lwjgl");

	@Test
	void noClassOfTheRenderApiMentionsLwjgl() throws IOException {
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
		assertTrue(files > 80, "the scan must see the whole API, the windows and the context, saw " + files + " files");
		assertEquals(List.of(), offenders, "LWJGL leaked into the backend-neutral API, a window or the context");
	}

	@Test
	void compiledClassesDoNotReferenceLwjglEither() throws IOException {
		final Path classes = Path.of("target/classes/org/atriasoft/gale");
		if (!Files.isDirectory(classes)) {
			return;
		}
		final byte[] needle = "org/lwjgl".getBytes(StandardCharsets.US_ASCII);
		final List<String> offenders = new ArrayList<>();
		for (final String root : List.of("render", "window", "context")) {
			if (!Files.isDirectory(classes.resolve(root))) {
				continue;
			}
			try (Stream<Path> walk = Files.walk(classes.resolve(root))) {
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
