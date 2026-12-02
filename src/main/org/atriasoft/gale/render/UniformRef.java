package org.atriasoft.gale.render;

/**
 * Where a uniform lives: a set (-1 = push constants), a binding, a byte offset in the block and its type.
 * ABSENT: every write to it is ignored, as getUniform() == -1 is today.
 * @param set set index, -1 for the push constants
 * @param binding binding of the block in the set, -1 for the push constants
 * @param offset byte offset of the first element in the block
 * @param type type of one element
 * @param arrayLength number of elements of an array reference, 0 for one value
 */
public record UniformRef(int set, int binding, int offset, UniformType type, int arrayLength) {
	/** Set index of the push constants. */
	public static final int PUSH_CONSTANTS = -1;
	/** A uniform the program does not have: writes to it do nothing. */
	public static final UniformRef ABSENT = new UniformRef(-2, -1, 0, UniformType.FLOAT, 0);

	/**
	 * Tell if this is {@link #ABSENT}.
	 * @return true when the program has no such uniform
	 */
	public boolean isAbsent() {
		return this.set == -2;
	}
}
