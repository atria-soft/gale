package org.atriasoft.gale.render;

/** What a pass does with the content of an attachment at its end. */
public enum StoreOp {
	/** Keep the content. */
	STORE,
	/** The content becomes undefined. */
	DONT_CARE
}
