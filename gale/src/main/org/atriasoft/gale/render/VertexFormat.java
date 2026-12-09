package org.atriasoft.gale.render;

/**
 * INT and UINT formats are read as integers (int and ivecN for the INT formats, uint for UINT: the signedness must match the
 * input of the shader, {@link RenderRules#checkPipeline}), as VertexArray does since 3c96bf0.
 */
public enum VertexFormat {
	/** One float. */
	FLOAT(4, 1, false),
	/** Two floats. */
	FLOAT2(8, 2, false),
	/** Three floats. */
	FLOAT3(12, 3, false),
	/** Four floats. */
	FLOAT4(16, 4, false),
	/** Four unsigned bytes, normalised to [0, 1] (read as a vec4). */
	UNORM8X4(4, 4, false),
	/** One signed integer. */
	INT(4, 1, true),
	/** Two signed integers. */
	INT2(8, 2, true),
	/** Three signed integers. */
	INT3(12, 3, true),
	/** Four signed integers. */
	INT4(16, 4, true),
	/** One unsigned integer. */
	UINT(4, 1, true);

	private final int size;
	private final int components;
	private final boolean integer;

	VertexFormat(final int size, final int components, final boolean integer) {
		this.size = size;
		this.components = components;
		this.integer = integer;
	}

	/**
	 * Size of one attribute in the vertex buffer.
	 * @return bytes
	 */
	public int size() {
		return this.size;
	}

	/**
	 * Number of components the shader sees.
	 * @return 1 to 4
	 */
	public int components() {
		return this.components;
	}

	/**
	 * Tell if the shader reads the attribute as an integer.
	 * @return true for INT and UINT formats
	 */
	public boolean isInteger() {
		return this.integer;
	}

	/**
	 * Tell if the shader reads the attribute as an unsigned integer ({@code uint}); the other integer formats are signed.
	 * @return true for UINT
	 */
	public boolean isUnsigned() {
		return this == UINT;
	}
}
