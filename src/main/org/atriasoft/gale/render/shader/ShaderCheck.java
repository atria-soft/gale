package org.atriasoft.gale.render.shader;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The early check of the shader build: {@code --sources DIR} (repeatable, as {@link ShaderBuild}). It does nothing when
 * the folders hold no native shader ({@code #version 450}), and throws an {@link IllegalStateException} naming the
 * missing tool and the way out ({@link ShaderTools#require}) when they do and {@code glslc} or {@code spirv-cross} is
 * missing. A pom runs it with {@code exec:java} before the compilation of the module, so that the message ends the
 * Maven output in the {@code Failed to execute goal} line, instead of being buried in the output of a forked
 * {@link ShaderBuild}. It never calls {@code System.exit}: it runs inside the JVM of Maven.
 */
public final class ShaderCheck {
	private ShaderCheck() {
	}

	/**
	 * Run the check.
	 * @param args {@code --sources DIR}, repeatable
	 * @throws IllegalStateException when native shaders exist and a tool is missing, or the arguments are wrong
	 */
	public static void main(final String[] args) {
		final List<Path> sources = new ArrayList<>();
		for (int i = 0; i < args.length; i++) {
			if ("--sources".equals(args[i]) && i + 1 < args.length) {
				sources.add(Path.of(args[++i]));
			} else {
				throw new IllegalStateException("usage: ShaderCheck --sources DIR [--sources DIR] (got " + String.join(" ", args) + ")");
			}
		}
		ShaderBuild.requireToolsForNativeShaders(sources);
	}
}
