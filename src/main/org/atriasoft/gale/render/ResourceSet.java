package org.atriasoft.gale.render;

import java.util.List;

/** The resources bound to one set; made once (material) or when a target is resized. */
public interface ResourceSet extends GpuObject {
	/**
	 * The layout of the set this one was made for.
	 * @return the set layout
	 */
	SetLayout layout();

	/**
	 * The bindings given at creation (the validation reads them to refuse a sampled attachment).
	 * @return the bindings, one per binding of the layout
	 */
	List<ResourceBinding> bindings();
}
