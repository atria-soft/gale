package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.junit.jupiter.api.Test;

/** The sample pair of gale as the runtime assembles it from its library includes. */
class SampleShaderAssemblyTest {
	@Test
	void theSampleShaderIsAssembledFromTheLibraryIncludes() {
		Gale.init();
		ShaderIncludes.invalidate();
		final String text = ShaderIncludes.assemble(new Uri("DATA", "sample/litShadow.frag", "gale"));
		assertTrue(text.startsWith("#version 450\n"), "the #version line stays first");
		assertFalse(text.lines().anyMatch(line -> line.strip().startsWith("#include")), "no directive is left");
		assertEquals(1, text.split("uniform View \\{", -1).length - 1);
		assertEquals(1, text.split("layout\\(push_constant", -1).length - 1);
		assertTrue(text.contains("sampler2DShadow in_shadowMap[12]"));
	}
}
