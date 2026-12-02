package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * std140 layout of a block, nested for structs and arrays of structs.
 * @param name name of the block or of the struct
 * @param size size in bytes (a struct's size is a multiple of 16)
 * @param members the members, in declaration order
 */
public record BlockLayout(String name, int size, List<BlockMember> members) {
	public BlockLayout {
		Objects.requireNonNull(name, "name");
		if (size < 0) {
			throw new IllegalArgumentException("negative size for block " + name);
		}
		members = List.copyOf(members);
		for (final BlockMember member : members) {
			final long extent = member.arrayLength() > 0
					? (long) member.arrayLength() * member.arrayStride()
					: (member.type().isStruct() ? member.struct().size() : member.type().size());
			if (member.offset() + extent > size) {
				throw new IllegalArgumentException("member " + member.name() + " goes past the end of block " + name);
			}
		}
	}

	/**
	 * A member by name.
	 * @param memberName GLSL name
	 * @return the member, null when absent
	 */
	public BlockMember member(final String memberName) {
		for (final BlockMember member : this.members) {
			if (member.name().equals(memberName)) {
				return member;
			}
		}
		return null;
	}

	/**
	 * Start a layout computed with the std140 rules.
	 * @param name name of the block or of the struct
	 * @return a builder
	 */
	public static Builder builder(final String name) {
		return new Builder(name);
	}

	/** Computes the offsets of a block with the std140 rules (for tests, legacy programs and hand-made blocks). */
	public static final class Builder {
		private final String name;
		private final ArrayList<BlockMember> members = new ArrayList<>();
		private int cursor;

		private Builder(final String name) {
			this.name = name;
		}

		private static int roundUp(final int value, final int alignment) {
			return (value + alignment - 1) / alignment * alignment;
		}

		/**
		 * Add a scalar, vector or matrix.
		 * @param memberName GLSL name
		 * @param type its type, not STRUCT
		 * @return this
		 */
		public Builder add(final String memberName, final UniformType type) {
			return addArray(memberName, type, 0);
		}

		/**
		 * Add an array of scalars, vectors or matrices (stride rounded to 16 bytes).
		 * @param memberName GLSL name
		 * @param type element type, not STRUCT
		 * @param length number of elements, 0 for a plain value
		 * @return this
		 */
		public Builder addArray(final String memberName, final UniformType type, final int length) {
			if (type.isStruct()) {
				throw new IllegalArgumentException("use addStruct for " + memberName);
			}
			final int alignment = length > 0 ? 16 : type.alignment();
			this.cursor = roundUp(this.cursor, alignment);
			final int stride = length > 0 ? type.arrayStride() : 0;
			this.members.add(new BlockMember(memberName, type, this.cursor, length, stride, null));
			this.cursor += length > 0 ? length * stride : type.size();
			return this;
		}

		/**
		 * Add a struct, or an array of structs.
		 * @param memberName GLSL name
		 * @param struct its layout (size a multiple of 16)
		 * @param length number of elements, 0 for a plain struct
		 * @return this
		 */
		public Builder addStruct(final String memberName, final BlockLayout struct, final int length) {
			this.cursor = roundUp(this.cursor, 16);
			final int stride = length > 0 ? struct.size() : 0;
			this.members.add(new BlockMember(memberName, UniformType.STRUCT, this.cursor, length, stride, struct));
			this.cursor += length > 0 ? length * stride : struct.size();
			return this;
		}

		/**
		 * End a struct: its size is rounded up to 16 bytes (std140 rule 9).
		 * @return the struct layout
		 */
		public BlockLayout buildStruct() {
			return new BlockLayout(this.name, roundUp(this.cursor, 16), this.members);
		}

		/**
		 * End a block: its size is the end of its last member.
		 * @return the block layout
		 */
		public BlockLayout build() {
			return new BlockLayout(this.name, this.cursor, this.members);
		}
	}
}
