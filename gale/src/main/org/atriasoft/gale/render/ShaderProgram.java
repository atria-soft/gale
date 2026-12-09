package org.atriasoft.gale.render;

/** Two stages linked, with what the build-time reflection says about them. */
public interface ShaderProgram extends GpuObject {
	/**
	 * What the build says about the program.
	 * @return the reflection model
	 */
	ProgramReflection reflection();

	/**
	 * Where a uniform lives, by its GLSL name ("in_lights[3].color"); ABSENT if the program has none.
	 * @param name GLSL name
	 * @return the reference
	 */
	default UniformRef uniform(final String name) {
		return reflection().uniform(name);
	}
}
