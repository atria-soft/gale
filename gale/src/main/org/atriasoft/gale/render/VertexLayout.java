package org.atriasoft.gale.render;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Vertex input of a pipeline: buffers (bindings) and attributes (locations).
 * @param bindings the vertex buffer slots
 * @param attributes the attributes
 */
public record VertexLayout(List<VertexBinding> bindings, List<VertexAttribute> attributes) {
	/** The four separate streams of ResourceVirtualArrayObject: 0 position, 1 uv, 2 normal, 3 colour. */
	public static final VertexLayout SEPARATE_STREAMS = new VertexLayout(
			List.of(new VertexBinding(0, 12, false), new VertexBinding(1, 8, false), new VertexBinding(2, 12, false),
					new VertexBinding(3, 16, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 1, VertexFormat.FLOAT2, 0),
					new VertexAttribute(2, 2, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 3, VertexFormat.FLOAT4, 0)));
	/** No vertex input at all (a full screen triangle made from gl_VertexIndex). */
	public static final VertexLayout NONE = new VertexLayout(List.of(), List.of());

	public VertexLayout {
		bindings = List.copyOf(bindings);
		attributes = List.copyOf(attributes);
		final Map<Integer, VertexBinding> slots = new HashMap<>();
		for (final VertexBinding binding : bindings) {
			if (slots.put(binding.binding(), binding) != null) {
				throw new IllegalArgumentException("vertex binding " + binding.binding() + " declared twice");
			}
		}
		final Set<Integer> locations = new HashSet<>();
		for (final VertexAttribute attribute : attributes) {
			final VertexBinding slot = slots.get(attribute.binding());
			if (slot == null) {
				throw new IllegalArgumentException("attribute " + attribute.location() + " reads the undeclared binding "
						+ attribute.binding());
			}
			if (!locations.add(attribute.location())) {
				throw new IllegalArgumentException("attribute location " + attribute.location() + " declared twice");
			}
			if (attribute.offset() + attribute.format().size() > slot.stride()) {
				throw new IllegalArgumentException("attribute " + attribute.location() + " goes past the stride of binding "
						+ attribute.binding());
			}
		}
	}

	/**
	 * The attribute at a shader location.
	 * @param location shader input location
	 * @return the attribute, null when none
	 */
	public VertexAttribute attribute(final int location) {
		for (final VertexAttribute attribute : this.attributes) {
			if (attribute.location() == location) {
				return attribute;
			}
		}
		return null;
	}

	/**
	 * The slot of a binding number.
	 * @param binding slot number
	 * @return the slot, null when none
	 */
	public VertexBinding binding(final int binding) {
		for (final VertexBinding slot : this.bindings) {
			if (slot.binding() == binding) {
				return slot;
			}
		}
		return null;
	}
}
