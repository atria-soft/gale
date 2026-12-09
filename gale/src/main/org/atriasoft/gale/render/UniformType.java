package org.atriasoft.gale.render;

/** A GLSL type of a uniform or a vertex input, with its std140 base alignment and size. */
public enum UniformType {
	/** float. */
	FLOAT(4, 4, 1, 1, Kind.FLOAT),
	/** vec2. */
	VEC2(8, 8, 2, 1, Kind.FLOAT),
	/** vec3: aligned like a vec4, but a scalar may follow in its last 4 bytes. */
	VEC3(16, 12, 3, 1, Kind.FLOAT),
	/** vec4. */
	VEC4(16, 16, 4, 1, Kind.FLOAT),
	/** int. */
	INT(4, 4, 1, 1, Kind.INT),
	/** ivec2. */
	IVEC2(8, 8, 2, 1, Kind.INT),
	/** ivec3. */
	IVEC3(16, 12, 3, 1, Kind.INT),
	/** ivec4. */
	IVEC4(16, 16, 4, 1, Kind.INT),
	/** uint. */
	UINT(4, 4, 1, 1, Kind.INT),
	/** bool, stored as a 32 bit integer. */
	BOOL(4, 4, 1, 1, Kind.BOOL),
	/** mat3: three columns, each padded to a vec4. */
	MAT3(16, 48, 3, 3, Kind.FLOAT),
	/** mat4: four columns. */
	MAT4(16, 64, 4, 4, Kind.FLOAT),
	/** A struct: its layout is in BlockMember.struct. */
	STRUCT(16, 0, 0, 1, Kind.STRUCT);

	/** The scalar family of a type. */
	private enum Kind {
		FLOAT, INT, BOOL, STRUCT
	}

	private final int alignment;
	private final int size;
	private final int rows;
	private final int columns;
	private final Kind kind;

	UniformType(final int alignment, final int size, final int rows, final int columns, final Kind kind) {
		this.alignment = alignment;
		this.size = size;
		this.rows = rows;
		this.columns = columns;
		this.kind = kind;
	}

	/**
	 * std140 base alignment.
	 * @return bytes
	 */
	public int alignment() {
		return this.alignment;
	}

	/**
	 * std140 size of one value (0 for a struct, whose size is its layout's).
	 * @return bytes
	 */
	public int size() {
		return this.size;
	}

	/**
	 * Number of scalars of one column (one for a scalar, 2 to 4 for a vector, 3 or 4 for a matrix column).
	 * @return the scalar count of a column
	 */
	public int rows() {
		return this.rows;
	}

	/**
	 * Number of columns (1 unless a matrix).
	 * @return 1, 3 or 4
	 */
	public int columns() {
		return this.columns;
	}

	/**
	 * Number of scalars of one value, without padding.
	 * @return scalar count (0 for a struct)
	 */
	public int scalars() {
		return this.kind == Kind.STRUCT ? 0 : this.rows * this.columns;
	}

	/**
	 * Tell if the type is made of floats (vectors and matrices included).
	 * @return true for float, vecN, matN
	 */
	public boolean isFloat() {
		return this.kind == Kind.FLOAT;
	}

	/**
	 * Tell if the type is a matrix.
	 * @return true for matN
	 */
	public boolean isMatrix() {
		return this.columns > 1;
	}

	/**
	 * Tell if the type is made of signed or unsigned integers.
	 * @return true for int, ivecN, uint
	 */
	public boolean isInteger() {
		return this.kind == Kind.INT;
	}

	/**
	 * Tell if the type is an unsigned integer.
	 * @return true for uint
	 */
	public boolean isUnsigned() {
		return this == UINT;
	}

	/**
	 * Tell if the type is a bool.
	 * @return true for bool
	 */
	public boolean isBool() {
		return this.kind == Kind.BOOL;
	}

	/**
	 * Tell if the type is a struct.
	 * @return true for STRUCT
	 */
	public boolean isStruct() {
		return this.kind == Kind.STRUCT;
	}

	/**
	 * std430 stride of an array of this type: the size rounded to the alignment (4 for a float, 8 for a vec2, 16 for a vec3).
	 * @return bytes
	 */
	public int arrayStride430() {
		return (this.size + this.alignment - 1) / this.alignment * this.alignment;
	}

	/**
	 * std140 stride of an array of this type (not a struct: its stride is its layout's size).
	 * @return bytes, a multiple of 16
	 */
	public int arrayStride() {
		return (this.size + 15) / 16 * 16;
	}
}
