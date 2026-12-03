package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.shader.ShaderIncludes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A native program whose build outputs do not match its source is refused before any OpenGL call. */
class GlProgramStaleTest {
	private static final String REFLECTION = "{\"stage\":\"%s\",\"dialect\":\"native\",\"source\":\"x\",\"sourceHash\":\"%s\","
			+ "\"inputs\":[],\"outputs\":[],\"sets\":[]}";

	@TempDir
	Path folder;

	@Test
	void staleOutputsAreRefusedWithTheWayToRebuild() throws IOException {
		Files.writeString(this.folder.resolve("x.vert"), "#version 450\nvoid main() { gl_Position = vec4(0.0); }\n");
		Files.writeString(this.folder.resolve("x.frag"), "#version 450\nvoid main() { }\n");
		Files.writeString(this.folder.resolve("x.vert.spv"), "spirv");
		Files.writeString(this.folder.resolve("x.frag.spv"), "spirv");
		Files.writeString(this.folder.resolve("x.vert.refl.json"), REFLECTION.formatted("vertex", "sha256:old"));
		Files.writeString(this.folder.resolve("x.frag.refl.json"), REFLECTION.formatted("fragment", "sha256:old"));
		ShaderIncludes.invalidate();
		final RenderException error = assertThrows(RenderException.class, () -> GlProgram.load(null, new Uri("FILE", this.folder.resolve("x.vert").toString()),
				new Uri("FILE", this.folder.resolve("x.frag").toString())));
		assertTrue(error.getMessage().contains("stale"), error.getMessage());
		assertTrue(error.getMessage().contains("shader build"), error.getMessage());
	}

	@Test
	void aProgramWithOneNativeStageIsRefused() throws IOException {
		Files.writeString(this.folder.resolve("y.vert"), "#version 450\nvoid main() { }\n");
		Files.writeString(this.folder.resolve("y.frag"), "#version 400 core\nvoid main() { }\n");
		Files.writeString(this.folder.resolve("y.vert.spv"), "spirv");
		final RenderException error = assertThrows(RenderException.class, () -> GlProgram.load(null, new Uri("FILE", this.folder.resolve("y.vert").toString()),
				new Uri("FILE", this.folder.resolve("y.frag").toString())));
		assertTrue(error.getMessage().contains("same dialect"), error.getMessage());
	}
}
