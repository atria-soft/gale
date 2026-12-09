package org.atriasoft.gale.render;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector4f;

/**
 * CPU copy of one block or of the push constants, written by {@link UniformRef} with the strides of its block (std140 for
 * the blocks of a set, std430 for the push constants of a Vulkan shader; matrices column-major). A write that changes nothing leaves {@link #version()} alone, so
 * a block bound twice without change reuses the same ring slice. Any thread, one writer at a time.
 */
public final class UniformData {
	private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT_UNALIGNED;

	private final int setIndex;
	private final int bindingIndex;
	private final BlockLayout layout;
	private final MemorySegment memory;
	private long version;

	private UniformData(final int setIndex, final int bindingIndex, final BlockLayout layout) {
		this.setIndex = setIndex;
		this.bindingIndex = bindingIndex;
		this.layout = Objects.requireNonNull(layout, "layout");
		this.memory = Arena.ofAuto().allocate(Math.max(layout.size(), 4), 16);
	}

	/**
	 * The values of a block binding of a set.
	 * @param set set index
	 * @param binding a RING_BLOCK or BUFFER_BLOCK binding of that set
	 * @return zeroed data of the size of the block
	 */
	public static UniformData forBinding(final int set, final BindingLayout binding) {
		if (binding.block() == null) {
			throw new IllegalArgumentException("binding " + binding.name() + " is not a block");
		}
		return new UniformData(set, binding.binding(), binding.block());
	}

	/**
	 * The values of a block that is not in a program (hand-made layouts, tests).
	 * @param set set index
	 * @param binding binding number
	 * @param layout the block
	 * @return zeroed data of the size of the block
	 */
	public static UniformData forBlock(final int set, final int binding, final BlockLayout layout) {
		return new UniformData(set, binding, layout);
	}

	/**
	 * The values of the push constants of a program.
	 * @param layout the push constants block (the program has some: not null)
	 * @return zeroed data of the size of the block
	 */
	public static UniformData forPushConstants(final BlockLayout layout) {
		if (layout == null) {
			throw new IllegalArgumentException("the program has no push constants");
		}
		return new UniformData(UniformRef.PUSH_CONSTANTS, -1, layout);
	}

	/**
	 * The set of the block this data was made for.
	 * @return set index, -1 for push constants
	 */
	public int setIndex() {
		return this.setIndex;
	}

	/**
	 * The binding of the block in its set.
	 * @return binding number, -1 for push constants
	 */
	public int bindingIndex() {
		return this.bindingIndex;
	}

	/**
	 * The layout of the block.
	 * @return the block layout
	 */
	public BlockLayout layout() {
		return this.layout;
	}

	/**
	 * The bytes of the block, as the GPU will read them. Read only: writes go through set(), which counts them in
	 * {@link #version()}.
	 * @return a read-only segment of the size of the block
	 */
	public MemorySegment data() {
		return this.memory.asSlice(0, this.layout.size()).asReadOnly();
	}

	/**
	 * Counter of the changes: unchanged means the same bytes.
	 * @return the version
	 */
	public long version() {
		return this.version;
	}

	/** Set every byte to 0. */
	public void clear() {
		this.memory.fill((byte) 0);
		this.version++;
	}

	/**
	 * Write floats: one value, a vector, a matrix (column-major, 16 floats) or an array of them (packed).
	 * @param ref where to write, ignored when absent
	 * @param values the values, as many as the type holds (a multiple of it for an array reference)
	 */
	public void set(final UniformRef ref, final float... values) {
		if (ref.isAbsent()) {
			return;
		}
		check(ref);
		if (!ref.type().isFloat()) {
			throw new IllegalArgumentException("a float write needs a float type, " + ref.type() + " is not one");
		}
		final int scalars = ref.type().scalars();
		final int elements = elementCount(ref, values.length, scalars);
		final int stride = ref.arrayStride();
		boolean changed = false;
		for (int e = 0; e < elements; e++) {
			for (int s = 0; s < scalars; s++) {
				final int rows = ref.type().rows();
				final long at = (long) ref.offset() + (long) e * stride + (long) (s / rows) * ref.matrixStride() + (long) (s % rows) * 4;
				changed |= putBits(at, Float.floatToRawIntBits(values[e * scalars + s]));
			}
		}
		touch(changed);
	}

	/**
	 * Write integers (int, ivecN, uint, or bool as 0 / 1) or an array of them.
	 * @param ref where to write, ignored when absent
	 * @param values the values, as many as the type holds (a multiple of it for an array reference)
	 */
	public void set(final UniformRef ref, final int... values) {
		if (ref.isAbsent()) {
			return;
		}
		check(ref);
		if (!ref.type().isInteger() && !ref.type().isBool()) {
			throw new IllegalArgumentException("an int write needs an integer or bool type, " + ref.type() + " is not one");
		}
		final int scalars = ref.type().scalars();
		final int elements = elementCount(ref, values.length, scalars);
		final int stride = ref.arrayStride();
		boolean changed = false;
		for (int e = 0; e < elements; e++) {
			for (int s = 0; s < scalars; s++) {
				final int value = values[e * scalars + s];
				changed |= putBits((long) ref.offset() + (long) e * stride + (long) s * 4,
						ref.type().isBool() ? (value != 0 ? 1 : 0) : value);
			}
		}
		touch(changed);
	}

	/**
	 * Write a bool.
	 * @param ref where to write, ignored when absent
	 * @param value the value
	 */
	public void set(final UniformRef ref, final boolean value) {
		if (!ref.isAbsent() && !ref.type().isBool()) {
			throw new IllegalArgumentException("a bool write needs a bool type, " + ref.type() + " is not one");
		}
		set(ref, value ? 1 : 0);
	}

	/**
	 * Write a vec2.
	 * @param ref where to write, ignored when absent
	 * @param value the value
	 */
	public void set(final UniformRef ref, final Vector2f value) {
		set(ref, value.x(), value.y());
	}

	/**
	 * Write a vec3.
	 * @param ref where to write, ignored when absent
	 * @param value the value
	 */
	public void set(final UniformRef ref, final Vector3f value) {
		set(ref, value.x(), value.y(), value.z());
	}

	/**
	 * Write a vec4.
	 * @param ref where to write, ignored when absent
	 * @param value the value
	 */
	public void set(final UniformRef ref, final Vector4f value) {
		set(ref, value.x(), value.y(), value.z(), value.w());
	}

	/**
	 * Write a colour as a vec4 (r, g, b, a), or as a vec3 (r, g, b).
	 * @param ref where to write, ignored when absent
	 * @param value the colour
	 */
	public void set(final UniformRef ref, final Color value) {
		if (!ref.isAbsent() && ref.type() == UniformType.VEC3) {
			set(ref, value.r(), value.g(), value.b());
		} else {
			set(ref, value.r(), value.g(), value.b(), value.a());
		}
	}

	/**
	 * Write a mat4: etk matrices are rows, the block wants columns (what transpose = true did).
	 * @param ref where to write, ignored when absent
	 * @param value the matrix
	 */
	public void set(final UniformRef ref, final Matrix4f value) {
		if (ref.isAbsent()) {
			return;
		}
		if (ref.type() != UniformType.MAT4) {
			throw new IllegalArgumentException("a matrix write needs a mat4, got " + ref.type());
		}
		set(ref, value.asArrayTransposed());
	}

	/**
	 * Write an array of mat4 (in_lightSpaceMatrix[12]): the first values.length elements.
	 * @param ref reference to the whole array, ignored when absent
	 * @param values the matrices
	 */
	public void setMatrices(final UniformRef ref, final Matrix4f[] values) {
		if (ref.isAbsent()) {
			return;
		}
		if (ref.type() != UniformType.MAT4) {
			throw new IllegalArgumentException("a matrix write needs a mat4, got " + ref.type());
		}
		final float[] flat = new float[values.length * 16];
		for (int i = 0; i < values.length; i++) {
			System.arraycopy(values[i].asArrayTransposed(), 0, flat, i * 16, 16);
		}
		set(ref, flat);
	}

	private void check(final UniformRef ref) {
		if (ref.set() != this.setIndex || ref.binding() != this.bindingIndex) {
			throw new IllegalArgumentException("the uniform lives in set " + ref.set() + " binding " + ref.binding()
					+ ", this data is the block of set " + this.setIndex + " binding " + this.bindingIndex + " ("
					+ this.layout.name() + ")");
		}
		if (ref.type().isStruct()) {
			throw new IllegalArgumentException("a struct is written member by member");
		}
	}

	private int elementCount(final UniformRef ref, final int valueCount, final int scalars) {
		final int elements;
		if (ref.arrayLength() == 0) {
			if (valueCount != scalars) {
				throw new IllegalArgumentException(ref.type() + " takes " + scalars + " values, got " + valueCount);
			}
			elements = 1;
		} else {
			if (valueCount == 0 || valueCount % scalars != 0 || valueCount / scalars > ref.arrayLength()) {
				throw new IllegalArgumentException("an array of " + ref.arrayLength() + " " + ref.type() + " takes a multiple of "
						+ scalars + " values, at most " + ref.arrayLength() * scalars + ", got " + valueCount);
			}
			elements = valueCount / scalars;
		}
		final long end = (long) ref.offset() + (long) (elements - 1) * ref.arrayStride() + ref.type().size();
		if (end > this.layout.size()) {
			throw new IllegalArgumentException("the write ends at byte " + end + ", past the block (" + this.layout.size() + ")");
		}
		return elements;
	}

	private boolean putBits(final long at, final int bits) {
		if (this.memory.get(INT, at) == bits) {
			return false;
		}
		this.memory.set(INT, at, bits);
		return true;
	}

	private void touch(final boolean changed) {
		if (changed) {
			this.version++;
		}
	}
}
