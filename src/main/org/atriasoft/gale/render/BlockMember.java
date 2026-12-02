package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * A member of a block. arrayLength 0 = not an array; arrayStride is then 0.
 * @param name GLSL name of the member
 * @param type its type, STRUCT for a struct (or an array of structs)
 * @param offset byte offset in the block (or in its struct)
 * @param arrayLength number of elements, 0 when not an array
 * @param arrayStride bytes between two elements, 0 when not an array
 * @param matrixStride bytes between two columns of a matrix member, 0 when it is not a matrix
 * @param struct the layout of the struct when type is STRUCT, null otherwise
 */
public record BlockMember(String name, UniformType type, int offset, int arrayLength, int arrayStride, int matrixStride,
		BlockLayout struct) {
	public BlockMember {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(type, "type");
		if (offset < 0 || arrayLength < 0 || arrayStride < 0 || matrixStride < 0) {
			throw new IllegalArgumentException("negative offset, length or stride in member " + name);
		}
		if (type.isMatrix() && matrixStride == 0) {
			throw new IllegalArgumentException("member " + name + ": a matrix needs a column stride");
		}
		if (type.isStruct() != (struct != null)) {
			throw new IllegalArgumentException("member " + name + ": a struct layout goes with the STRUCT type only");
		}
		if (arrayLength > 0 && arrayStride == 0) {
			throw new IllegalArgumentException("member " + name + ": an array needs a stride");
		}
	}

	/**
	 * A member with the column stride of its type (16 for a matrix, the same in std140 and std430 for mat3 and mat4).
	 * @param name GLSL name of the member
	 * @param type its type
	 * @param offset byte offset in the block
	 * @param arrayLength number of elements, 0 when not an array
	 * @param arrayStride bytes between two elements, 0 when not an array
	 * @param struct the layout of the struct when type is STRUCT, null otherwise
	 */
	public BlockMember(final String name, final UniformType type, final int offset, final int arrayLength, final int arrayStride,
			final BlockLayout struct) {
		this(name, type, offset, arrayLength, arrayStride, type.isMatrix() ? 16 : 0, struct);
	}

	/**
	 * A member that is not an array.
	 * @param name GLSL name
	 * @param type type
	 * @param offset byte offset
	 * @return the member
	 */
	public static BlockMember of(final String name, final UniformType type, final int offset) {
		return new BlockMember(name, type, offset, 0, 0, null);
	}
}
