package org.atriasoft.gale.render;

/** STATIC: content given at creation, never changed. DYNAMIC: replaced by upload(), at most once per frame. */
public enum BufferUpdate {
	/** Content given at creation. */
	STATIC,
	/** Content replaced by RenderDevice.upload, at most once per frame. */
	DYNAMIC
}
