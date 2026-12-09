package org.atriasoft.gale.render.gl;

import java.util.List;

import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;

/** A resource set of the OpenGL device: its layout and what was given; bound by unit and block point at the draws (lot R2.4). */
final class GlResourceSet extends GlObject implements ResourceSet {
	private final SetLayout layout;
	private final List<ResourceBinding> bindings;

	GlResourceSet(final GlDevice owner, final String label, final SetLayout layout, final List<ResourceBinding> bindings) {
		super(owner, label);
		this.layout = layout;
		this.bindings = List.copyOf(bindings);
	}

	@Override
	public SetLayout layout() {
		return this.layout;
	}

	@Override
	public List<ResourceBinding> bindings() {
		return this.bindings;
	}

	@Override
	void release() {
		// nothing on the GPU: the textures and buffers it holds are not owned by the set
	}
}
