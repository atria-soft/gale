package org.atriasoft.gale.render;

/** Width of the indices of an index buffer (8 bit indices are converted at load). */
public enum IndexType {
	/** 16 bit unsigned. */
	UINT16(2),
	/** 32 bit unsigned. */
	UINT32(4);

	private final int size;

	IndexType(final int size) {
		this.size = size;
	}

	/**
	 * Size of one index.
	 * @return bytes
	 */
	public int size() {
		return this.size;
	}
}
