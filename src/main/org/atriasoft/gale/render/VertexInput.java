package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * A vertex shader input.
 * @param name GLSL name
 * @param location layout location
 * @param type float or integer scalar or vector
 */
public record VertexInput(String name, int location, UniformType type) {
	public VertexInput {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(type, "type");
		if (location < 0 || type.isStruct() || type.columns() > 1) {
			throw new IllegalArgumentException("vertex input " + name + ": bad location or type");
		}
	}
}
