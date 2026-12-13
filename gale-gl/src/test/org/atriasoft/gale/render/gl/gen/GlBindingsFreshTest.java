package org.atriasoft.gale.render.gl.gen;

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

import org.junit.jupiter.api.Test;

/**
 * The committed OpenGL bindings are those the subset and the generator give (SDL_S5.md section 3.2, S5.7). Without the header:
 * the fingerprint of tools/gl-subset.txt and of the sources of the generator (GlBindgen, GlHeader), written in Gl, and the hash
 * of the content of the committed files (Gl excepted its own hash line), written in Gl too: a hand edit of a generated file, or a
 * change of the generator, fails. With a glcorearb.h of the same digest as the one the bindings come from, every file
 * regenerated in memory and compared to the byte. Another header on the system (libglvnd moves with the system) skips the last
 * test: the bindings change only when regenerated on purpose. No OpenGL library is loaded here.
 */
class GlBindingsFreshTest {
	/** The list of the bindings, in the tools of the repository (the module is one folder down, doc/RENDER_R5.md). */
	private static final Path SUBSET = Path.of("../tools/gl-subset.txt");
	private static final Path BINDINGS = Path.of("src/main/org/atriasoft/gale/render/gl/ffi");
	private static final Path HEADER = Path.of(System.getProperty("gale.gl.include", "/usr/include"), GlBindgen.HEADER);
	private static final String REGENERATE = "run tools/gl-bindings.sh and commit the output";

	/** The value of a string constant of the committed Gl.java, read from the text (not the inlined constant of a stale class). */
	private static String committedConstant(final String name) throws IOException {
		final Matcher matcher = Pattern.compile("String " + name + " = \"([0-9a-f]+)\";").matcher(Files.readString(GlBindingsFreshTest.BINDINGS.resolve("Gl.java")));
		assertTrue(matcher.find(), "Gl.java has no " + name);
		return matcher.group(1);
	}

	@Test
	void theSubsetAndTheGeneratorAreThoseOfTheCommittedBindings() throws IOException {
		assertEquals(GlBindingsFreshTest.committedConstant("BINDINGS_FINGERPRINT"), GlBindgen.fingerprint(Files.readAllBytes(GlBindingsFreshTest.SUBSET)),
				"tools/gl-subset.txt, GlBindgen.java, GlHeader.java or GlBindgen.VERSION changed since the bindings were generated: " + GlBindingsFreshTest.REGENERATE);
	}

	@Test
	void theCommittedFilesAreThoseTheGeneratorWrote() throws IOException {
		final Map<String, String> files = new TreeMap<>();
		try (Stream<Path> list = Files.list(GlBindingsFreshTest.BINDINGS)) {
			for (final Path path : list.filter(file -> file.toString().endsWith(".java")).toList()) {
				files.put(path.getFileName().toString(), Files.readString(path));
			}
		}
		assertEquals(GlBindingsFreshTest.committedConstant(GlBindgen.HASH_NAME), GlBindgen.contentHash(files),
				"a file of render.gl.ffi was edited, added or removed by hand (the hash is written in Gl.java): " + GlBindingsFreshTest.REGENERATE);
	}

	@Test
	void theContentHashSeesAnyChangeButItsOwnLine() {
		final Map<String, String> files = new TreeMap<>(Map.of("Gl.java", "a\n\tpublic static final String BINDINGS_CONTENT_HASH = \"0123\";\nb\n", "GlA.java", "x\n"));
		final String hash = GlBindgen.contentHash(files);
		files.put("Gl.java", "a\n\tpublic static final String BINDINGS_CONTENT_HASH = \"4567\";\nb\n");
		assertEquals(hash, GlBindgen.contentHash(files), "the line of the hash is not hashed");
		files.put("GlA.java", "y\n");
		assertNotEquals(hash, GlBindgen.contentHash(files), "a line of a class changed");
		files.put("GlA.java", "x\n");
		files.put("Gl.java", "a2\n\tpublic static final String BINDINGS_CONTENT_HASH = \"0123\";\nb\n");
		assertNotEquals(hash, GlBindgen.contentHash(files), "a line of Gl changed");
		files.put("Gl.java", "a\n\tpublic static final String BINDINGS_CONTENT_HASH = \"0123\";\nb\n");
		files.put("GlB.java", "");
		assertNotEquals(hash, GlBindgen.contentHash(files), "a file was added");
	}

	@Test
	void theHeaderRegeneratesTheCommittedBindings() throws IOException {
		assumeTrue(Files.isRegularFile(GlBindingsFreshTest.HEADER), GlBindingsFreshTest.HEADER + " is missing (package libglvnd): not regenerated");
		final GlHeader header = GlHeader.read(GlBindingsFreshTest.HEADER);
		assumeTrue(header.digest.equals(GlBindingsFreshTest.committedConstant("HEADER_DIGEST")), "glcorearb.h is " + header.digest + ", the bindings come from "
				+ GlBindingsFreshTest.committedConstant("HEADER_DIGEST") + ": not compared (regenerate to move to it)");
		final Map<String, String> files = GlBindgen.generate(header, Files.readAllBytes(GlBindingsFreshTest.SUBSET)).files();
		final List<String> committed;
		try (Stream<Path> list = Files.list(GlBindingsFreshTest.BINDINGS)) {
			committed = list.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".java")).sorted().toList();
		}
		assertEquals(List.copyOf(new TreeSet<>(files.keySet())), committed, "the generated files differ from the committed ones: " + GlBindingsFreshTest.REGENERATE);
		for (final Map.Entry<String, String> file : files.entrySet()) {
			final List<String> expected = file.getValue().lines().toList();
			final List<String> actual = Files.readString(GlBindingsFreshTest.BINDINGS.resolve(file.getKey())).lines().toList();
			for (int i = 0; i < Math.max(expected.size(), actual.size()); i++) {
				final String wanted = i < expected.size() ? expected.get(i) : "(end of file)";
				final String found = i < actual.size() ? actual.get(i) : "(end of file)";
				if (!wanted.equals(found)) {
					fail(file.getKey() + ":" + (i + 1) + " is '" + found + "', the generator gives '" + wanted + "': " + GlBindingsFreshTest.REGENERATE);
				}
			}
			assertEquals(file.getValue(), Files.readString(GlBindingsFreshTest.BINDINGS.resolve(file.getKey())), file.getKey() + " (line ends)");
		}
	}
}
