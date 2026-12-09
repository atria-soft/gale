package org.atriasoft.gale.render;

/** Opaque buffer; no GL name, no VkBuffer in sight. */
public interface GpuBuffer extends GpuObject {
	/**
	 * What the buffer was created with.
	 * @return the description
	 */
	BufferDesc desc();
}
