package org.atriasoft.gale.render.nil;

import java.util.List;

import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;

/** A resource set of the null device: its layout and what was given. */
final class NullResourceSet extends NullObject implements ResourceSet {
	private final SetLayout layout;
	private final List<ResourceBinding> bindings;

	NullResourceSet(final NullDevice owner, final String label, final SetLayout layout, final List<ResourceBinding> bindings) {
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
}
