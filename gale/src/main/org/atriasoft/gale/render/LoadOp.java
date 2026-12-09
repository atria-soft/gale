package org.atriasoft.gale.render;

/** What a pass does with the content of an attachment at its start. */
public enum LoadOp {
	/** Keep the content. */
	LOAD,
	/** Clear to the given value. */
	CLEAR,
	/** The content is undefined. */
	DONT_CARE
}
