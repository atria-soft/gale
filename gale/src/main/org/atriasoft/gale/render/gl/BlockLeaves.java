package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.UniformType;

/**
 * A block (the push constants, or the free uniforms of a legacy program) cut in the pieces OpenGL knows as uniforms:
 * one per scalar, vector or matrix, one per array of them (named {@code x[0]}), one per member of each struct element
 * ({@code in_lights[3].color}). Used to send a {@link org.atriasoft.gale.render.UniformData} to a program member by
 * member (RENDER_API.md section 5.2: the values are std430 or std140 in memory, GL wants them packed). Pure.
 */
final class BlockLeaves {
	/**
	 * One uniform of OpenGL.
	 * @param name its GLSL name as OpenGL reports it, prefix included ({@code gale_push.in_weights[0]})
	 * @param type scalar, vector or matrix type of one element
	 * @param offset byte offset of the first element in the block
	 * @param count number of elements, 1 unless an array
	 * @param stride bytes between two elements of an array
	 * @param matrixStride bytes between two columns of a matrix, 0 for a non-matrix
	 */
	record Leaf(String name, UniformType type, int offset, int count, int stride, int matrixStride) {
		/**
		 * Number of values OpenGL receives for the whole uniform.
		 * @return elements times scalars of one element
		 */
		int valueCount() {
			return this.count * this.type.scalars();
		}

		/**
		 * Number of bytes the uniform occupies in the block, padding of the last element excluded.
		 * @return the extent
		 */
		int extent() {
			if (this.type.isMatrix()) {
				return (this.count - 1) * this.stride + (this.type.columns() - 1) * this.matrixStride + this.type.rows() * Float.BYTES;
			}
			return (this.count - 1) * this.stride + this.type.scalars() * Float.BYTES;
		}
	}

	private BlockLeaves() {
	}

	/**
	 * The uniforms of a block.
	 * @param block the layout
	 * @param prefix put before every name: {@code "gale_push."} for the push constants, empty for loose uniforms
	 * @return the leaves in the order of the members
	 */
	static List<Leaf> flatten(final BlockLayout block, final String prefix) {
		final List<Leaf> leaves = new ArrayList<>();
		flatten(block, prefix, 0, leaves);
		return leaves;
	}

	private static void flatten(final BlockLayout block, final String prefix, final int base, final List<Leaf> out) {
		for (final BlockMember member : block.members()) {
			if (member.type().isStruct()) {
				if (member.arrayLength() > 0) {
					for (int index = 0; index < member.arrayLength(); index++) {
						flatten(member.struct(), prefix + member.name() + "[" + index + "].", base + member.offset() + index * member.arrayStride(), out);
					}
				} else {
					flatten(member.struct(), prefix + member.name() + ".", base + member.offset(), out);
				}
			} else if (member.arrayLength() > 0) {
				out.add(new Leaf(prefix + member.name() + "[0]", member.type(), base + member.offset(), member.arrayLength(), member.arrayStride(),
						member.matrixStride()));
			} else {
				out.add(new Leaf(prefix + member.name(), member.type(), base + member.offset(), 1, 0, member.matrixStride()));
			}
		}
	}

	/**
	 * The float values of a leaf, packed as OpenGL wants them (vector components then the next element, matrices
	 * column by column without padding).
	 * @param leaf a float leaf
	 * @param data the block
	 * @return {@code count * scalars} floats
	 */
	static float[] floats(final Leaf leaf, final MemorySegment data) {
		final float[] out = new float[leaf.valueCount()];
		int cursor = 0;
		for (int element = 0; element < leaf.count(); element++) {
			final long base = leaf.offset() + (long) element * leaf.stride();
			if (leaf.type().isMatrix()) {
				for (int column = 0; column < leaf.type().columns(); column++) {
					for (int row = 0; row < leaf.type().rows(); row++) {
						out[cursor++] = data.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + (long) column * leaf.matrixStride() + (long) row * Float.BYTES);
					}
				}
			} else {
				for (int component = 0; component < leaf.type().scalars(); component++) {
					out[cursor++] = data.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + (long) component * Float.BYTES);
				}
			}
		}
		return out;
	}

	/**
	 * The integer values of a leaf (int, ivec, uint, bool), packed.
	 * @param leaf an integer or bool leaf
	 * @param data the block
	 * @return {@code count * scalars} ints
	 */
	static int[] ints(final Leaf leaf, final MemorySegment data) {
		final int[] out = new int[leaf.valueCount()];
		int cursor = 0;
		for (int element = 0; element < leaf.count(); element++) {
			final long base = leaf.offset() + (long) element * leaf.stride();
			for (int component = 0; component < leaf.type().scalars(); component++) {
				out[cursor++] = data.get(ValueLayout.JAVA_INT_UNALIGNED, base + (long) component * Integer.BYTES);
			}
		}
		return out;
	}
}
