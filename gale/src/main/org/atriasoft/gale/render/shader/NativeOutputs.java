package org.atriasoft.gale.render.shader;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderException;

/**
 * The build outputs of a native program next to its two sources (RENDER_API.md section 5.2), as every backend reads
 * them: {@code X.spv} says a stage is native, {@code X.refl.json} gives its reflection (checked against the source of
 * today: stale outputs are refused), {@code X.gl} its GLSL for the OpenGL backend. The OpenGL device loads its programs
 * through it, the null device reads the reflection of a native program from it.
 */
public final class NativeOutputs {
	private NativeOutputs() {
	}

	/**
	 * A build output of a stage: the source's Uri with a suffix ({@code .spv}, {@code .refl.json}, {@code .gl}).
	 * @param stage the source of the stage
	 * @param suffix the suffix of the output
	 * @return the Uri of the output, next to the source
	 */
	public static Uri output(final Uri stage, final String suffix) {
		return stage.withPath(stage.getPath() + suffix);
	}

	/**
	 * Whether a program is native: both stages have build outputs ({@code X.spv}), or neither (legacy).
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return true when both stages are native, false when neither is
	 * @throws RenderException when only one stage is native
	 */
	public static boolean isNative(final Uri vertex, final Uri fragment) {
		final boolean nativeVertex = NativeOutputs.output(vertex, ".spv").exist();
		final boolean nativeFragment = NativeOutputs.output(fragment, ".spv").exist();
		if (nativeVertex != nativeFragment) {
			throw new RenderException(vertex + " + " + fragment, "one stage is native (has " + (nativeVertex ? vertex : fragment)
					+ ".spv) and the other is not: both stages of a program are in the same dialect", "");
		}
		return nativeVertex;
	}

	/**
	 * Refuse a program that is not native by its outputs but is by its sources: a {@code #version 450} stage with no
	 * {@code X.spv} next to it is a native shader whose build did not run, and no backend takes it for a legacy one.
	 * The OpenGL and the null device both go through here, with the same message.
	 * @param label the program, for the message
	 * @param vertexSource the text of the vertex stage, null when it cannot be read
	 * @param fragmentSource the text of the fragment stage, null when it cannot be read
	 * @throws RenderException when one of the stages is native
	 */
	public static void rejectUnbuilt(final String label, final String vertexSource, final String fragmentSource) {
		if (vertexSource != null && ShaderSources.isNative(vertexSource) || fragmentSource != null && ShaderSources.isNative(fragmentSource)) {
			throw new RenderException(label, "a native (#version 450) shader has no build outputs (X.spv, X.refl.json, X.gl) next to it: run the"
					+ " shader build (mvn compile)", "");
		}
	}

	/**
	 * The text of a build output.
	 * @param stage the source of the stage
	 * @param suffix the suffix of the output
	 * @param what what the output is, for the message
	 * @return its content
	 * @throws RenderException when it is not there
	 */
	public static String read(final Uri stage, final String suffix, final String what) {
		final Uri uri = NativeOutputs.output(stage, suffix);
		if (!uri.exist()) {
			throw new RenderException(uri.toString(), what + " not found", "");
		}
		return Uri.getAllDataString(uri);
	}

	/**
	 * The reflection of a native stage, read from its {@code X.refl.json}.
	 * @param source the source of the stage
	 * @param expected the stage it must be
	 * @return the reflection
	 * @throws RenderException when the file is missing or unreadable, is another stage, or is stale (the source or an
	 *         include changed since the shader build ran)
	 */
	public static StageReflection stage(final Uri source, final ShaderStage expected) {
		final String label = source.toString();
		final StageReflection reflection;
		try {
			reflection = ReflectionJson.read(NativeOutputs.read(source, ".refl.json", "the reflection file"));
		} catch (final IllegalArgumentException e) {
			throw new RenderException(label, "the reflection file is unreadable: " + e.getMessage(), "");
		}
		if (reflection.stage() != expected) {
			throw new RenderException(label, "its reflection says " + reflection.stage() + ", expected " + expected, "");
		}
		// The outputs of the build are written at the compile phase: an edited shader or include on a stale target/classes
		// would run the old code without a word. The hash of the source the outputs were made from says it.
		final String current = ShaderBuild.sourceHash(ShaderIncludes.assemble(source));
		if (!current.equals(reflection.sourceHash())) {
			throw new RenderException(label, "the build outputs of this shader are stale (the source or an include changed since the shader"
					+ " build ran): run the shader build again (mvn compile, or org.atriasoft.gale.render.shader.ShaderBuild)", "");
		}
		return reflection;
	}

	/**
	 * The reflection of a native program: its two stages read and linked.
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return the program's reflection
	 * @throws RenderException when a reflection is missing, unreadable or stale, or when the stages do not link
	 */
	public static ProgramReflection program(final Uri vertex, final Uri fragment) {
		final StageReflection vertexReflection = NativeOutputs.stage(vertex, ShaderStage.VERTEX);
		final StageReflection fragmentReflection = NativeOutputs.stage(fragment, ShaderStage.FRAGMENT);
		try {
			return ProgramLinker.link(vertexReflection, fragmentReflection);
		} catch (final IllegalArgumentException e) {
			throw new RenderException(vertex + " + " + fragment, e.getMessage(), "");
		}
	}
}
