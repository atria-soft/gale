package org.atriasoft.gale.render.vk.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/**
 * The committed Vulkan bindings are those the subset and the generator give (RENDER_VULKAN.md section 1.3, V2): without
 * vk.xml, the fingerprint of tools/vk-subset.txt and of VkBindgen.VERSION written in Vk; with the vk.xml of the same
 * version, every file regenerated in memory and compared to the byte. A newer vk.xml on the system (vulkan-headers moves
 * with the system) skips the second test: the bindings change only when regenerated on purpose.
 */
class VkBindingsFreshTest {
	private static final Path SUBSET = Path.of("tools/vk-subset.txt");
	private static final Path BINDINGS = Path.of("src/main/org/atriasoft/gale/render/vk/ffi");
	private static final Path REGISTRY = Path.of(System.getProperty("gale.vk.registry", "/usr/share/vulkan/registry/vk.xml"));
	private static final String REGENERATE = "run tools/vk-bindings.sh and commit the output";

	@Test
	void theSubsetAndTheGeneratorAreThoseOfTheCommittedBindings() throws IOException {
		assertEquals(Vk.BINDINGS_FINGERPRINT, VkBindgen.fingerprint(Files.readAllBytes(VkBindingsFreshTest.SUBSET)),
				"tools/vk-subset.txt or VkBindgen.VERSION changed since the bindings were generated: " + VkBindingsFreshTest.REGENERATE);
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
