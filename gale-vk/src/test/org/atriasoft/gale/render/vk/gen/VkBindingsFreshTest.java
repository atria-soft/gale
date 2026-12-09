package org.atriasoft.gale.render.vk.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/**
 * The committed Vulkan bindings are those the subset and the generator give (RENDER_VULKAN.md section 1.3, V2). Without
 * vk.xml: the fingerprint of tools/vk-subset.txt, of VkBindgen.VERSION and of the sources of the generator (VkBindgen,
 * VkRegistry) written in Vk, and the hash of the content of the committed files (Vk excepted its own hash line) written in
 * Vk too: a hand edit of a generated file, or a change of the generator, fails. With the vk.xml of the same version, every
 * file regenerated in memory and compared to the byte. A newer vk.xml on the system (vulkan-headers moves with the system)
 * skips the last test: the bindings change only when regenerated on purpose.
 */
class VkBindingsFreshTest {
	/** The list of the bindings, in the tools of the repository (the module is one folder down, doc/RENDER_R5.md). */
	private static final Path SUBSET = Path.of("../tools/vk-subset.txt");
	private static final Path BINDINGS = Path.of("src/main/org/atriasoft/gale/render/vk/ffi");
	private static final Path REGISTRY = Path.of(System.getProperty("gale.vk.registry", "/usr/share/vulkan/registry/vk.xml"));
	private static final String REGENERATE = "run tools/vk-bindings.sh and commit the output";

	/** The value of a string constant of the committed Vk.java, read from the text (not the inlined constant of a stale class). */
	private static String committedConstant(final String name) throws IOException {
		final Matcher matcher = Pattern.compile("String " + name + " = \"([0-9a-f]+)\";").matcher(Files.readString(VkBindingsFreshTest.BINDINGS.resolve("Vk.java")));
		assertTrue(matcher.find(), "Vk.java has no " + name);
		return matcher.group(1);
	}

	@Test
	void theSubsetAndTheGeneratorAreThoseOfTheCommittedBindings() throws IOException {
		assertEquals(VkBindingsFreshTest.committedConstant("BINDINGS_FINGERPRINT"), VkBindgen.fingerprint(Files.readAllBytes(VkBindingsFreshTest.SUBSET)),
				"tools/vk-subset.txt, VkBindgen.java, VkRegistry.java or VkBindgen.VERSION changed since the bindings were generated: "
						+ VkBindingsFreshTest.REGENERATE);
	}

	@Test
	void theCommittedFilesAreThoseTheGeneratorWrote() throws IOException {
		final Map<String, String> files = new TreeMap<>();
		try (Stream<Path> list = Files.list(VkBindingsFreshTest.BINDINGS)) {
			for (final Path path : list.filter(file -> file.toString().endsWith(".java")).toList()) {
				files.put(path.getFileName().toString(), Files.readString(path));
			}
		}
		assertEquals(VkBindingsFreshTest.committedConstant(VkBindgen.HASH_NAME), VkBindgen.contentHash(files),
				"a file of render.vk.ffi was edited, added or removed by hand (the hash is written in Vk.java): " + VkBindingsFreshTest.REGENERATE);
	}

	@Test
	void theCoreVersionsAreComparedAsNumbersNotText() {
		for (final String core : List.of("1.0", "1.1", "1.2", "1.3")) {
			assertTrue(VkBindgen.isCoreUpTo13(core), core);
		}
		for (final String other : List.of("1.4", "1.10", "1.13", "2.0", "VK_KHR_swapchain", "1.", "1.x")) {
			assertTrue(!VkBindgen.isCoreUpTo13(other), other);
		}
	}

	@Test
	void theContentHashSeesAnyChangeButItsOwnLine() {
		final Map<String, String> files = new TreeMap<>(Map.of("Vk.java", "a\n\tpublic static final String BINDINGS_CONTENT_HASH = \"0123\";\nb\n", "VkA.java", "x\n"));
		final String hash = VkBindgen.contentHash(files);
		files.put("Vk.java", "a\n\tpublic static final String BINDINGS_CONTENT_HASH = \"4567\";\nb\n");
		assertEquals(hash, VkBindgen.contentHash(files), "the line of the hash is not hashed");
		files.put("VkA.java", "y\n");
		assertNotEquals(hash, VkBindgen.contentHash(files), "a line of a structure changed");
		files.put("VkA.java", "x\n");
		files.put("Vk.java", "a2\n\tpublic static final String BINDINGS_CONTENT_HASH = \"0123\";\nb\n");
		assertNotEquals(hash, VkBindgen.contentHash(files), "a line of Vk changed");
		files.put("Vk.java", "a\n\tpublic static final String BINDINGS_CONTENT_HASH = \"0123\";\nb\n");
		files.put("VkB.java", "");
		assertNotEquals(hash, VkBindgen.contentHash(files), "a file was added");
	}

	@Test
	void theRegistryRegeneratesTheCommittedBindings() throws IOException {
		assumeTrue(Files.isRegularFile(VkBindingsFreshTest.REGISTRY), VkBindingsFreshTest.REGISTRY + " is missing (package vulkan-headers): not regenerated");
		final VkRegistry registry = VkRegistry.read(VkBindingsFreshTest.REGISTRY);
		assumeTrue(registry.headerVersion == Vk.HEADER_VERSION, "vk.xml is " + registry.version + "." + registry.headerVersion + ", the bindings come from "
				+ Vk.REGISTRY_VERSION + ": not compared (regenerate to move to it)");
		final Map<String, String> files = VkBindgen.generate(registry, Files.readAllBytes(VkBindingsFreshTest.SUBSET)).files();
		final List<String> committed;
		try (Stream<Path> list = Files.list(VkBindingsFreshTest.BINDINGS)) {
			committed = list.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".java")).sorted().toList();
		}
		assertEquals(List.copyOf(new TreeSet<>(files.keySet())), committed, "the generated files differ from the committed ones: " + VkBindingsFreshTest.REGENERATE);
		for (final Map.Entry<String, String> file : files.entrySet()) {
			final List<String> expected = file.getValue().lines().toList();
			final List<String> actual = Files.readString(VkBindingsFreshTest.BINDINGS.resolve(file.getKey())).lines().toList();
			for (int i = 0; i < Math.max(expected.size(), actual.size()); i++) {
				final String wanted = i < expected.size() ? expected.get(i) : "(end of file)";
				final String found = i < actual.size() ? actual.get(i) : "(end of file)";
				if (!wanted.equals(found)) {
					fail(file.getKey() + ":" + (i + 1) + " is '" + found + "', the generator gives '" + wanted + "': " + VkBindingsFreshTest.REGENERATE);
				}
			}
			assertEquals(file.getValue(), Files.readString(VkBindingsFreshTest.BINDINGS.resolve(file.getKey())), file.getKey() + " (line ends)");
		}
	}
}
