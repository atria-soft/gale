package org.atriasoft.gale.render;

/** RING_BLOCK: filled per bind from the frame ring (dynamic offset); BUFFER_BLOCK: a UNIFORM GpuBuffer. */
public enum BindingKind {
	/** A block taken from the frame ring at each bindSet (View, Draw). */
	RING_BLOCK,
	/** A static block held in a UNIFORM buffer (material). */
	BUFFER_BLOCK,
	/** Textures sampled through one sampler (an array when count is above 1). */
	TEXTURE
}
