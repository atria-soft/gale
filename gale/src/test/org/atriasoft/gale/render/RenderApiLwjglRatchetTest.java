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
 * LWJGL stays in the OpenGL backend, the module gale-gl (doc/RENDER_R5.md; lot R4.6h of gale/doc/RENDER_R4_EDITORS.md before): no
 * source of the other modules of gale (gale, gale-vk, gale-null) mentions org.lwjgl, and no class of this module does once compiled
 * (the render API, the windows, the context, the resources: the AWT window asks the render backend for its canvas). (The sources
 * of the tests are not scanned: the check application of the OpenGL device, in gale-gl, opens an AWT canvas of LWJGL itself.)
 * The class paths are checked by the boundary test of each module (org.atriasoft.gale.modules): no LWJGL on the one of gale,
 * gale-vk or gale-null, LWJGL and its natives on the one of gale-gl.
 */
class RenderApiLwjglRatchetTest {
	/** The modules of gale without LWJGL, folders of the parent of this module. */
	private static final List<String> MODULES = List.of("gale", "gale-vk", "gale-null");
	private static final Path MAIN = Path.of("src/main/org/atriasoft/gale");
	private static final Pattern LWJGL = Pattern.compile("org\\.lwjgl");

	@Test
	void noClassOutsideTheOpenGlBackendMentionsLwjgl() throws IOException {
		final List<String> offenders = new ArrayList<>();
		int files = 0;
		for (final String module : RenderApiLwjglRatchetTest.MODULES) {
			final Path root = Path.of("..", module).resolve(RenderApiLwjglRatchetTest.MAIN);
			if (!Files.isDirectory(root)) {
				continue;
			}
			try (Stream<Path> walk = Files.walk(root)) {
				for (final Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
					files++;
					final List<String> lines = Files.readAllLines(file);
					for (int i = 0; i < lines.size(); i++) {
						if (LWJGL.matcher(lines.get(i)).find()) {
							offenders.add(module + "/" + root.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
						}
					}
				}
			}
		}
		assertTrue(files > 300, "the scan must see gale, gale-vk and gale-null, saw " + files + " files");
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
				for (final Path file : walk.filter(path -> path.toString().endsWith(".class")).toList()) {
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
