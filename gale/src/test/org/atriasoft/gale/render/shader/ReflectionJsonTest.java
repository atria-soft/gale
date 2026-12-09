package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.render.ShaderDialect;
import org.junit.jupiter.api.Test;

/** The reflection file: what the build writes is what the backends read. */
class ReflectionJsonTest {
	@Test
	void readingTheRawOutputAndWritingItGivesTheCommittedFile() {
		for (final ShaderStage stage : ShaderStage.values()) {
			final String committed = SampleFixtures.text("litShadow." + stage.extension() + ".refl.json");
			assertEquals(committed, ReflectionJson.write(SampleFixtures.raw(stage)), stage + ": the writer drifted from the committed file");
		}
	}

	@Test
	void aWrittenFileIsReadBackEqual() {
		for (final ShaderStage stage : ShaderStage.values()) {
			final StageReflection original = SampleFixtures.raw(stage);
			assertEquals(original, ReflectionJson.read(ReflectionJson.write(original)));
		}
	}

	@Test
	void theFileFollowsTheDocumentedShape() {
		final StageReflection fragment = SampleFixtures.built(ShaderStage.FRAGMENT);
		assertEquals(ShaderStage.FRAGMENT, fragment.stage());
		assertEquals(ShaderDialect.NATIVE, fragment.dialect());
		assertEquals("gale/data/sample/litShadow.frag", fragment.source());
		assertTrue(fragment.sourceHash().startsWith("sha256:"));
		final String text = SampleFixtures.text("litShadow.frag.refl.json");
		assertTrue(text.contains("\"kind\" : \"ring\""));
		assertTrue(text.contains("\"kind\" : \"buffer\""));
		assertTrue(text.contains("\"kind\" : \"texture\""));
		assertTrue(text.contains("\"dim\" : \"cube\""));
		assertTrue(text.contains("\"shadow\" : true"));
		assertTrue(text.contains("\"pushConstants\""));
	}

	@Test
	void aBrokenFileIsRefusedWithAMessage() {
		assertThrows(IllegalArgumentException.class, () -> ReflectionJson.read("not json"));
		assertThrows(IllegalArgumentException.class, () -> ReflectionJson.read("[]"));
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ReflectionJson.read("{ \"dialect\": \"native\" }"));
		assertTrue(error.getMessage().contains("stage") || error.getMessage().contains("sets") || error.getMessage().contains("missing"), error.getMessage());
	}
}
