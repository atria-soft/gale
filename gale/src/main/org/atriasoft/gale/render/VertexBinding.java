package org.atriasoft.gale.render;

/**
 * One vertex buffer slot of a layout.
 * @param binding slot number
 * @param stride bytes between two vertices (or two instances), above 0
 * @param perInstance true when the data advances per instance
 */
public record VertexBinding(int binding, int stride, boolean perInstance) {
	public VertexBinding {
		if (binding < 0 || stride <= 0) {
			throw new IllegalArgumentException("vertex binding " + binding + ": stride must be above 0");
		}
	}
}
