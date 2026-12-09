package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * The seam between the backends stays clean, so that R5 cuts gale-gl and gale-vk mechanically (RENDER_VULKAN.md section
 * 1.7): render.vk (and its generated bindings) and window.sdl name neither render.gl nor org.lwjgl; render.gl does not
 * name render.vk. Ratchet at 0.
 */
class BackendSeamRatchetTest {
	private static final Path MAIN = Path.of("src/main/org/atriasoft/gale");
	/** The sources of the Vulkan backend, in the module gale-vk beside this one (doc/RENDER_R5.md). */
	private static final Path VK_MAIN = Path.of("../gale-vk/src/main/org/atriasoft/gale");
	/** The sources of the OpenGL backend, in the module gale-gl beside this one (doc/RENDER_R5.md). */
	private static final Path GL_MAIN = Path.of("../gale-gl/src/main/org/atriasoft/gale");
	private static final Pattern GL_OR_LWJGL = Pattern.compile("org\\.atriasoft\\.gale\\.render\\.gl\\b|org\\.lwjgl");
	private static final Pattern VULKAN = Pattern.compile("org\\.atriasoft\\.gale\\.render\\.vk\\b");

	private static List<String> offenders(final Path root, final Pattern pattern, final int[] files) throws IOException {
		final List<String> offenders = new ArrayList<>();
		if (!Files.isDirectory(root)) {
			return offenders;
		}
		try (Stream<Path> walk = Files.walk(root)) {
			for (final Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
				files[0]++;
				final List<String> lines = Files.readAllLines(file);
				for (int i = 0; i < lines.size(); i++) {
					if (pattern.matcher(lines.get(i)).find()) {
						offenders.add(BackendSeamRatchetTest.MAIN.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
					}
				}
			}
		}
		return offenders;
	}

	@Test
	void theVulkanBackendAndTheSdlWindowNameNeitherTheGlBackendNorLwjgl() throws IOException {
		final int[] files = { 0 };
		final List<String> offenders = new ArrayList<>();
		offenders.addAll(BackendSeamRatchetTest.offenders(BackendSeamRatchetTest.VK_MAIN.resolve("render/vk"), BackendSeamRatchetTest.GL_OR_LWJGL, files));
		offenders.addAll(BackendSeamRatchetTest.offenders(BackendSeamRatchetTest.MAIN.resolve("window/sdl"), BackendSeamRatchetTest.GL_OR_LWJGL, files));
		assertTrue(files[0] > 100, "the scan must see render.vk and its bindings, saw " + files[0] + " files");
		assertEquals(List.of(), offenders, "render.vk or window.sdl names render.gl or LWJGL");
	}

	@Test
	void theGlBackendDoesNotNameTheVulkanBackend() throws IOException {
		final int[] files = { 0 };
		final List<String> offenders = BackendSeamRatchetTest.offenders(BackendSeamRatchetTest.GL_MAIN.resolve("render/gl"), BackendSeamRatchetTest.VULKAN, files);
		assertTrue(files[0] > 20, "the scan must see render.gl, saw " + files[0] + " files");
		assertEquals(List.of(), offenders, "render.gl names render.vk");
	}
}
