package org.atriasoft.gale.render.shader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The two command-line tools of the shader build: {@code glslc} (GLSL to SPIR-V) and {@code spirv-cross} (reflection
 * and GLSL for the GL backend). Found on the PATH, or by the system properties {@code gale.glslc} and
 * {@code gale.spirvcross}.
 */
public final class ShaderTools {
	private static final long TIMEOUT_SECONDS = 120;

	private final String glslc;
	private final String spirvCross;

	private ShaderTools(final String glslc, final String spirvCross) {
		this.glslc = glslc;
		this.spirvCross = spirvCross;
	}

	/**
	 * Tell if both tools can be started.
	 * @return true when glslc and spirv-cross are installed
	 */
	public static boolean available() {
		return missing().isEmpty();
	}

	/**
	 * The tools, or a clear failure.
	 *
	 * @return the tools
	 * @throws IllegalStateException naming each missing tool with the way to install it
	 */
	public static ShaderTools require() {
		final List<String> missing = missing();
		if (!missing.isEmpty()) {
			throw new IllegalStateException("The native shaders need the shader tools of the build, missing: " + String.join("; ", missing)
					+ ". Install them (Arch: pacman -S shaderc spirv-cross; Debian/Ubuntu: apt install glslc spirv-cross) or point the system properties"
					+ " gale.glslc and gale.spirvcross at them. Only a module that has native (#version 450) shaders needs them.");
		}
		return new ShaderTools(command("gale.glslc", "glslc"), command("gale.spirvcross", "spirv-cross"));
	}

	private static String command(final String property, final String fallback) {
		final String value = System.getProperty(property);
		return value == null || value.isBlank() ? fallback : value;
	}

	private static List<String> missing() {
		final List<String> missing = new ArrayList<>();
		if (!startable(command("gale.glslc", "glslc"), "--version")) {
			missing.add("glslc (package shaderc)");
		}
		if (!startable(command("gale.spirvcross", "spirv-cross"), "--version")) {
			missing.add("spirv-cross (package spirv-cross)");
		}
		return missing;
	}

	private static boolean startable(final String executable, final String argument) {
		try {
			final Process process = new ProcessBuilder(executable, argument).redirectErrorStream(true).start();
			process.getInputStream().readAllBytes();
			process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			return true;
		} catch (final IOException e) {
			return false;
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/**
	 * Compile one GLSL 450 stage to SPIR-V for Vulkan 1.3, not optimized (-O0: the arithmetic of the source).
	 *
	 * @param source the GLSL file; its name ends with .vert or .frag
	 * @param stage the stage
	 * @param output the SPIR-V file to write
	 * @throws IllegalStateException with the messages of glslc when it refuses the shader
	 */
	public void compile(final Path source, final ShaderStage stage, final Path output) {
		run(List.of(this.glslc, "-fshader-stage=" + stage.extension(), "--target-env=vulkan1.3", "-O0", source.toString(), "-o",
				output.toString()), "glslc");
	}

	/**
	 * The JSON reflection of a SPIR-V module.
	 *
	 * @param module the SPIR-V file
	 * @param output the JSON file to write
	 * @return the JSON text
	 */
	public String reflect(final Path module, final Path output) {
		run(List.of(this.spirvCross, module.toString(), "--reflect", "--output", output.toString()), "spirv-cross");
		return read(output);
	}

	/**
	 * The GLSL of the GL backend for a SPIR-V module: version 450, desktop.
	 *
	 * @param module the SPIR-V file (bindings already replaced by the GL slots)
	 * @param output the GLSL file to write
	 * @return the GLSL text
	 */
	public String toGlsl(final Path module, final Path output) {
		run(List.of(this.spirvCross, module.toString(), "--version", "450", "--no-es", "--output", output.toString()), "spirv-cross");
		return read(output);
	}

	private static String read(final Path file) {
		try {
			return Files.readString(file, StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new IllegalStateException("cannot read " + file + ": " + e.getMessage(), e);
		}
	}

	private static void run(final List<String> command, final String tool) {
		final String output;
		final int exit;
		try {
			final Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
			output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				throw new IllegalStateException(tool + " did not finish in " + TIMEOUT_SECONDS + " s: " + String.join(" ", command));
			}
			exit = process.exitValue();
		} catch (final IOException e) {
			throw new IllegalStateException("cannot run " + tool + ": " + e.getMessage(), e);
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(tool + " was interrupted", e);
		}
		if (exit != 0) {
			throw new IllegalStateException(tool + " failed (exit " + exit + "): " + String.join(" ", command) + "\n" + output.strip());
		}
	}
}
