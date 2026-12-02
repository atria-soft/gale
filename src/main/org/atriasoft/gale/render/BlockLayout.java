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

	/** The packing rules of a block. */
	public enum Packing {
		/** std140: uniform blocks; arrays of scalars and vectors have a stride of 16, structs are rounded to 16. */
		STD140,
		/** std430: the packing of a Vulkan push_constant block; arrays keep the stride of their element, structs are rounded to their alignment. */
		STD430
	}

	/**
	 * Start a layout computed with the std140 rules.
	 * @param name name of the block or of the struct
	 * @return a builder
	 */
	public static Builder builder(final String name) {
		return new Builder(name, Packing.STD140);
	}

	/**
	 * Start a layout computed with the rules of a packing (std430 for push constants of a Vulkan GLSL shader).
	 * @param name name of the block or of the struct
	 * @param packing std140 or std430
	 * @return a builder
	 */
	public static Builder builder(final String name, final Packing packing) {
		return new Builder(name, packing);
	}

	/** Computes the offsets of a block with the std140 or std430 rules (for tests, legacy programs and hand-made blocks). */
	public static final class Builder {
		private final String name;
		private final Packing packing;
		private final ArrayList<BlockMember> members = new ArrayList<>();
		private int cursor;
		private int structAlignment = 4;

		private Builder(final String name, final Packing packing) {
			this.name = name;
			this.packing = Objects.requireNonNull(packing, "packing");
		}

		private static int roundUp(final int value, final int alignment) {
			return (value + alignment - 1) / alignment * alignment;
		}

		private static int alignmentOf(final BlockLayout struct) {
			int alignment = 4;
			for (final BlockMember member : struct.members()) {
				alignment = Math.max(alignment, member.type().isStruct() ? alignmentOf(member.struct()) : member.type().alignment());
			}
			return alignment;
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
		 * Add an array of scalars, vectors or matrices (stride rounded to 16 bytes in std140, to the element alignment in std430).
		 * @param memberName GLSL name
		 * @param type element type, not STRUCT
		 * @param length number of elements, 0 for a plain value
		 * @return this
		 */
		public Builder addArray(final String memberName, final UniformType type, final int length) {
			if (type.isStruct()) {
				throw new IllegalArgumentException("use addStruct for " + memberName);
			}
			final int alignment = length > 0 && this.packing == Packing.STD140 ? 16 : type.alignment();
			this.cursor = roundUp(this.cursor, alignment);
			this.structAlignment = Math.max(this.structAlignment, alignment);
			final int stride = length > 0 ? (this.packing == Packing.STD140 ? type.arrayStride() : type.arrayStride430()) : 0;
			this.members.add(new BlockMember(memberName, type, this.cursor, length, stride, null));
			this.cursor += length > 0 ? length * stride : type.size();
			return this;
		}

		/**
		 * Add a struct, or an array of structs.
		 * @param memberName GLSL name
		 * @param struct its layout (size a multiple of 16 in std140, of its alignment in std430)
		 * @param length number of elements, 0 for a plain struct
		 * @return this
		 */
		public Builder addStruct(final String memberName, final BlockLayout struct, final int length) {
			final int alignment = this.packing == Packing.STD140 ? 16 : alignmentOf(struct);
			this.cursor = roundUp(this.cursor, alignment);
			this.structAlignment = Math.max(this.structAlignment, alignment);
			final int stride = length > 0 ? struct.size() : 0;
			this.members.add(new BlockMember(memberName, UniformType.STRUCT, this.cursor, length, stride, struct));
			this.cursor += length > 0 ? length * stride : struct.size();
			return this;
		}

		/**
		 * End a struct: its size is rounded up to 16 bytes in std140 (rule 9), to its largest alignment in std430.
		 * @return the struct layout
		 */
		public BlockLayout buildStruct() {
			return new BlockLayout(this.name, roundUp(this.cursor, this.packing == Packing.STD140 ? 16 : this.structAlignment), this.members);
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
