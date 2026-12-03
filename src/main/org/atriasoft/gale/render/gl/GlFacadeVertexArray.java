package org.atriasoft.gale.render.gl;

import java.util.Arrays;

import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexLayout;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL45C;

/**
 * A vertex array the facade binds by its name ({@link GlInterop#vertexArray}): the attribute formats of a vertex layout,
 * set once in direct state access, and buffers of the device bound into it. Its attributes are enabled at creation, or
 * left to the facade (glEnableVertexAttribArray on the bound vertex array) as ResourceVirtualArrayObject does. Render
 * thread only.
 */
final class GlFacadeVertexArray extends GlObject implements GlInterop.FacadeVertexArray {
	private final VertexLayout layout;
	private final int name;
	private final int[] buffers;

	GlFacadeVertexArray(final GlDevice owner, final String label, final VertexLayout layout, final boolean enableAttributes) {
		super(owner, label);
		this.layout = layout;
		this.name = GL45C.glCreateVertexArrays();
		int slots = 0;
		for (final VertexBinding binding : layout.bindings()) {
			slots = Math.max(slots, binding.binding() + 1);
		}
		this.buffers = new int[slots];
		Arrays.fill(this.buffers, 0);
		for (final VertexBinding binding : layout.bindings()) {
			GL45C.glVertexArrayBindingDivisor(this.name, binding.binding(), binding.perInstance() ? 1 : 0);
		}
		for (final VertexAttribute attribute : layout.attributes()) {
			final GlFormats.AttributeFormat format = GlFormats.attribute(attribute.format());
			if (format.integer()) {
				GL45C.glVertexArrayAttribIFormat(this.name, attribute.location(), format.size(), format.type(), attribute.offset());
			} else {
				GL45C.glVertexArrayAttribFormat(this.name, attribute.location(), format.size(), format.type(), format.normalized(),
						attribute.offset());
			}
			GL45C.glVertexArrayAttribBinding(this.name, attribute.location(), attribute.binding());
			if (enableAttributes) {
				GL45C.glEnableVertexArrayAttrib(this.name, attribute.location());
			}
		}
	}

	@Override
	public VertexLayout layout() {
		return this.layout;
	}

	@Override
	public int glName() {
		owner().guard().require("FacadeVertexArray.glName");
		RenderRules.requireAlive(this, "FacadeVertexArray.glName");
		return this.name;
	}

	@Override
	public void vertexBuffer(final int binding, final GpuBuffer buffer) {
		owner().guard().require("FacadeVertexArray.vertexBuffer");
		RenderRules.requireAlive(this, "FacadeVertexArray.vertexBuffer");
		final VertexBinding slot = this.layout.binding(binding);
		if (slot == null) {
			throw new IllegalArgumentException("FacadeVertexArray.vertexBuffer: the layout of '" + label() + "' has no binding " + binding);
		}
		final int bufferName = bufferName(buffer, "FacadeVertexArray.vertexBuffer");
		GL45C.glVertexArrayVertexBuffer(this.name, binding, bufferName, 0L, slot.stride());
		this.buffers[binding] = bufferName;
	}

	@Override
	public void indexBuffer(final GpuBuffer buffer) {
		owner().guard().require("FacadeVertexArray.indexBuffer");
		RenderRules.requireAlive(this, "FacadeVertexArray.indexBuffer");
		GL45C.glVertexArrayElementBuffer(this.name, bufferName(buffer, "FacadeVertexArray.indexBuffer"));
	}

	/**
	 * The OpenGL name of a buffer of this device, read from the buffer itself: the backend does not go through
	 * {@link GlInterop#glName(GpuBuffer)}, which follows the mode of the facade.
	 * @param buffer the buffer, null for none
	 * @param entry the entry that uses it, for the messages
	 * @return its name, 0 for none
	 */
	private int bufferName(final GpuBuffer buffer, final String entry) {
		if (buffer == null) {
			return 0;
		}
		owner().owned(buffer, entry);
		if (buffer.isDestroyed()) {
			throw new IllegalStateException(entry + ": '" + buffer.label() + "' is destroyed");
		}
		return ((GlBuffer) buffer).name();
	}

	@Override
	void release() {
		owner().cache().vertexArrayDeleted(this.name);
		GL30C.glDeleteVertexArrays(this.name);
	}
}
