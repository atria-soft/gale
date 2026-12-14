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
 * No LWJGL anywhere in gale (lot S5.8, doc/SDL_S5.md section 4): OpenGL is called through FFM (the bindings of render.gl.ffi, the functions
 * of the SDL3 window's context) and the windows through SDL3, so no source of the four modules (gale, gale-null, gale-vk, gale-gl; main
 * and tests), no pom and no compiled class of them mentions {@code org.lwjgl} or the jars of LWJGL. The class paths are checked by the
 * boundary test of each module (org.atriasoft.gale.modules). The three files that name LWJGL to forbid it (this one, the class path boundary and the seam ratchet) are the only ones allowed to.
 */
class RenderApiLwjglRatchetTest {
	/** The modules of gale, folders of the parent of this module. */
	private static final List<String> MODULES = List.of("gale", "gale-null", "gale-vk", "gale-gl");
	private static final Pattern LWJGL = Pattern.compile("org\\.lwjgl|lwjgl-|lwjgl\\.");
	/** What names LWJGL in a pom: its group, its artifacts, its properties. */
	private static final Pattern LWJGL_POM = Pattern.compile("org\\.lwjgl|<artifactId>lwjgl|\\$\\{lwjgl|<lwjgl\\.");
	/** The sources that name LWJGL to say it must be absent. */
	private static final List<String> ALLOWED = List.of("RenderApiLwjglRatchetTest.java", "ModuleBoundary.java", "BackendSeamRatchetTest.java");

	private static List<String> scan(final String folder, final String suffix, final int[] files) throws IOException {
		final List<String> offenders = new ArrayList<>();
		for (final String module : RenderApiLwjglRatchetTest.MODULES) {
			final Path root = Path.of("..", module, folder);
			if (!Files.isDirectory(root)) {
				continue;
			}
			try (Stream<Path> walk = Files.walk(root)) {
				for (final Path file : walk.filter(path -> path.toString().endsWith(suffix)).toList()) {
					if (RenderApiLwjglRatchetTest.ALLOWED.contains(file.getFileName().toString())) {
						continue;
					}
					files[0]++;
					final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
					for (int i = 0; i < lines.size(); i++) {
						if (RenderApiLwjglRatchetTest.LWJGL.matcher(lines.get(i)).find()) {
							offenders.add(module + "/" + folder + "/" + root.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
						}
					}
				}
			}
		}
		return offenders;
	}

	@Test
	void noMainSourceOfGaleMentionsLwjgl() throws IOException {
		final int[] files = { 0 };
		final List<String> offenders = RenderApiLwjglRatchetTest.scan("src/main", ".java", files);
		assertTrue(files[0] > 400, "the scan must see the four modules, saw " + files[0] + " files");
		assertEquals(List.of(), offenders, "LWJGL is back in a main source of gale");
	}

	@Test
	void noTestSourceOfGaleMentionsLwjgl() throws IOException {
		final int[] files = { 0 };
		final List<String> offenders = RenderApiLwjglRatchetTest.scan("src/test", ".java", files);
		assertTrue(files[0] > 100, "the scan must see the tests of the four modules, saw " + files[0] + " files");
		assertEquals(List.of(), offenders, "LWJGL is back in a test source of gale");
	}

	@Test
	void noPomOfGaleNamesLwjgl() throws IOException {
		final List<String> offenders = new ArrayList<>();
		final List<Path> poms = new ArrayList<>(List.of(Path.of("..", "pom.xml")));
		for (final String module : RenderApiLwjglRatchetTest.MODULES) {
			poms.add(Path.of("..", module, "pom.xml"));
		}
		int files = 0;
		for (final Path pom : poms) {
			if (!Files.isRegularFile(pom)) {
				continue;
			}
			files++;
			final List<String> lines = Files.readAllLines(pom, StandardCharsets.UTF_8);
			for (int i = 0; i < lines.size(); i++) {
				if (RenderApiLwjglRatchetTest.LWJGL_POM.matcher(lines.get(i)).find()) {
					offenders.add(pom + ":" + (i + 1) + ": " + lines.get(i).trim());
				}
			}
		}
		assertTrue(files == 5, "the scan must see the parent pom and the four modules, saw " + files);
		assertEquals(List.of(), offenders, "a pom of gale names LWJGL again");
	}

	@Test
	void compiledClassesDoNotReferenceLwjglEither() throws IOException {
		final byte[] needle = "org/lwjgl".getBytes(StandardCharsets.US_ASCII);
		final List<String> offenders = new ArrayList<>();
		int classes = 0;
		for (final String module : RenderApiLwjglRatchetTest.MODULES) {
			final Path root = Path.of("..", module, "target/classes");
			if (!Files.isDirectory(root)) {
				continue;
			}
			try (Stream<Path> walk = Files.walk(root)) {
				for (final Path file : walk.filter(path -> path.toString().endsWith(".class")).toList()) {
					classes++;
					if (contains(Files.readAllBytes(file), needle)) {
						offenders.add(module + "/" + root.relativize(file));
					}
				}
			}
		}
		assertTrue(classes > 0, "the scan must see compiled classes");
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
