package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * One attribute of a layout. INT and UINT formats are read as integers.
 * @param location shader input location
 * @param binding slot the data comes from
 * @param format format of the data
 * @param offset byte offset in the vertex
 */
public record VertexAttribute(int location, int binding, VertexFormat format, int offset) {
	public VertexAttribute {
		Objects.requireNonNull(format, "format");
		if (location < 0 || binding < 0 || offset < 0) {
			throw new IllegalArgumentException("vertex attribute " + location + ": negative location, binding or offset");
		}
	}
}
