package org.atriasoft.gale.render.shader;

/** A stage of a program: the two the render API links. */
public enum ShaderStage {
	/** Vertex stage, file extension {@code .vert}. */
	VERTEX("vert", "vertex"),
	/** Fragment stage, file extension {@code .frag}. */
	FRAGMENT("frag", "fragment");

	private final String extension;
	private final String jsonName;

	ShaderStage(final String extension, final String jsonName) {
		this.extension = extension;
		this.jsonName = jsonName;
	}

	/**
	 * The file extension of the source, which is also the stage name of glslc.
	 * @return {@code vert} or {@code frag}
	 */
	public String extension() {
		return this.extension;
	}

	/**
	 * The name in the reflection file.
	 * @return {@code vertex} or {@code fragment}
	 */
	public String jsonName() {
		return this.jsonName;
	}

	/**
	 * The stage of a source file name.
	 * @param fileName a name such as {@code sky.vert}
	 * @return the stage, null when the extension is neither .vert nor .frag
	 */
	public static ShaderStage ofFile(final String fileName) {
		for (final ShaderStage stage : values()) {
			if (fileName.endsWith("." + stage.extension)) {
				return stage;
			}
		}
		return null;
	}

	/**
	 * The stage written in a reflection file.
	 * @param jsonName {@code vertex} or {@code fragment}
	 * @return the stage
	 * @throws IllegalArgumentException for another name
	 */
	public static ShaderStage ofJson(final String jsonName) {
		for (final ShaderStage stage : values()) {
			if (stage.jsonName.equals(jsonName)) {
				return stage;
			}
		}
		throw new IllegalArgumentException("unknown shader stage: " + jsonName);
	}
}
