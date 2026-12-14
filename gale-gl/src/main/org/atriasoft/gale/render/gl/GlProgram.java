package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.gl.BlockLeaves.Leaf;
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.shader.NativeOutputs;
import org.atriasoft.gale.render.shader.ShaderIncludes;

/**
 * A linked program of the OpenGL device. <b>Native</b>: the GLSL 4.50 made by the shader build ({@code X.vert.gl}),
 * the reflection read from {@code X.vert.refl.json}; the push constants are the members of the uniform instance
 * {@code gale_push}. <b>Legacy</b>: the GLSL source compiled as {@code ResourceProgram} does, the reflection built from
 * the introspection of the linked program (RENDER_API.md section 5.4). Made on the render thread.
 */
final class GlProgram extends GlObject implements ShaderProgram {
	/** The name of the uniform instance that holds the push constants in a native program (set by the build tool). */
	static final String PUSH_INSTANCE = "gale_push.";
	/** The names of the built-in attributes a legacy program binds before linking, as ResourceProgram does (the 4 separate streams). */
	private static final String[] LEGACY_ATTRIBUTES = { "in_position", "in_extureCoords", "in_normal", "in_colors" };

	private final int name;
	private final ProgramReflection reflection;
	private final Map<String, UniformRef> resolved = new ConcurrentHashMap<>();
	private final UniformBlockWriter pushWriter;
	private final UniformBlockWriter drawWriter;
	private final UniformBlockWriter.Sink sink = new UniformBlockWriter.Sink() {
		@Override
		public void floats(final int location, final UniformType type, final int count, final float[] values) {
			GlProgram.uploadFloats(GlProgram.this.owner().api(), GlProgram.this.name, location, type, count, values);
		}

		@Override
		public void ints(final int location, final UniformType type, final int count, final int[] values) {
			GlProgram.uploadInts(GlProgram.this.owner().api(), GlProgram.this.name, location, type, count, values);
		}
	};

	/**
	 * Write float uniforms of a program: through the scratch memory, or through a confined arena when the values do not fit in what is
	 * left of it (a default-block array may be larger than the 64 KB).
	 * @param api the functions
	 * @param program the program
	 * @param location the location of the first element
	 * @param type the type of the uniform
	 * @param count the number of elements
	 * @param values the values
	 */
	static void uploadFloats(final GlApi api, final int program, final int location, final UniformType type, final int count, final float[] values) {
		final long bytes = 4L * values.length;
		if (bytes + 4L > api.scratch.remaining()) {
			try (Arena arena = Arena.ofConfined()) {
				final MemorySegment data = arena.allocate(Math.max(1L, bytes), 4L);
				MemorySegment.copy(values, 0, data, ValueLayout.JAVA_FLOAT, 0L, values.length);
				sendFloats(api, program, location, type, count, data);
			}
			return;
		}
		try (GlScratch.Mark mark = api.scratch.mark()) {
			final MemorySegment data = api.scratch.allocate(bytes, 4L);
			MemorySegment.copy(values, 0, data, ValueLayout.JAVA_FLOAT, 0L, values.length);
			sendFloats(api, program, location, type, count, data);
		}
	}

	/**
	 * Write integer uniforms of a program, as {@link #uploadFloats} does.
	 * @param api the functions
	 * @param program the program
	 * @param location the location of the first element
	 * @param type the type of the uniform
	 * @param count the number of elements
	 * @param values the values
	 */
	static void uploadInts(final GlApi api, final int program, final int location, final UniformType type, final int count, final int[] values) {
		final long bytes = 4L * values.length;
		if (bytes + 4L > api.scratch.remaining()) {
			try (Arena arena = Arena.ofConfined()) {
				final MemorySegment data = arena.allocate(Math.max(1L, bytes), 4L);
				MemorySegment.copy(values, 0, data, ValueLayout.JAVA_INT, 0L, values.length);
				sendInts(api, program, location, type, count, data);
			}
			return;
		}
		try (GlScratch.Mark mark = api.scratch.mark()) {
			final MemorySegment data = api.scratch.allocate(bytes, 4L);
			MemorySegment.copy(values, 0, data, ValueLayout.JAVA_INT, 0L, values.length);
			sendInts(api, program, location, type, count, data);
		}
	}

	private static void sendFloats(final GlApi api, final int program, final int location, final UniformType type, final int count, final MemorySegment data) {
		switch (type) {
		case FLOAT -> api.gl.glProgramUniform1fv(program, location, count, data);
		case VEC2 -> api.gl.glProgramUniform2fv(program, location, count, data);
		case VEC3 -> api.gl.glProgramUniform3fv(program, location, count, data);
		case VEC4 -> api.gl.glProgramUniform4fv(program, location, count, data);
		case MAT3 -> api.gl.glProgramUniformMatrix3fv(program, location, count, (byte) Gl.GL_FALSE, data);
		case MAT4 -> api.gl.glProgramUniformMatrix4fv(program, location, count, (byte) Gl.GL_FALSE, data);
		default -> throw new IllegalStateException("not a float uniform: " + type);
		}
	}

	private static void sendInts(final GlApi api, final int program, final int location, final UniformType type, final int count, final MemorySegment data) {
		switch (type) {
		case INT, BOOL -> api.gl.glProgramUniform1iv(program, location, count, data);
		case IVEC2 -> api.gl.glProgramUniform2iv(program, location, count, data);
		case IVEC3 -> api.gl.glProgramUniform3iv(program, location, count, data);
		case IVEC4 -> api.gl.glProgramUniform4iv(program, location, count, data);
		case UINT -> api.gl.glProgramUniform1uiv(program, location, count, data);
		default -> throw new IllegalStateException("not an integer uniform: " + type);
		}
	}

	private GlProgram(final GlDevice owner, final String label, final int name, final ProgramReflection reflection,
			final UniformBlockWriter pushWriter, final UniformBlockWriter drawWriter) {
		super(owner, label);
		this.name = name;
		this.reflection = reflection;
		this.pushWriter = pushWriter;
		this.drawWriter = drawWriter;
	}

	/**
	 * The OpenGL program name.
	 * @return the name
	 */
	int name() {
		return this.name;
	}

	@Override
	public ProgramReflection reflection() {
		return this.reflection;
	}

	@Override
	public UniformRef uniform(final String uniformName) {
		return this.resolved.computeIfAbsent(uniformName, this.reflection::uniform);
	}

	/**
	 * Send the push constants to this program, the uniforms that changed since this program last got them. GL keeps
	 * the values per program, so a program used again after another one gets what it missed (the push constants of
	 * Vulkan survive a pipeline switch, these do not follow it).
	 * @param values the push constants, laid out as the reflection says
	 * @return the number of uniforms written
	 */
	int writePushConstants(final UniformData values) {
		if (this.pushWriter == null) {
			return 0;
		}
		return this.pushWriter.write(values, values.version(), values.data(), this.sink);
	}

	/**
	 * Send the Draw block (the loose uniforms) of a legacy program, only the ones that changed.
	 * @param values the block, laid out as the reflection says
	 * @return the number of uniforms written
	 */
	int writeDrawUniforms(final UniformData values) {
		if (this.drawWriter == null) {
			return 0;
		}
		return this.drawWriter.write(values, values.version(), values.data(), this.sink);
	}

	@Override
	void release() {
		owner().programReleased(this);
		owner().api().gl.glDeleteProgram(this.name);
	}

	// ---- loading ----

	/**
	 * Load the program of two stages: native when the build outputs of both are there, legacy when neither is.
	 * @param owner the device
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return the program
	 * @throws RenderException when the stages do not link, the build outputs are stale or only one stage is native
	 */
	static GlProgram load(final GlDevice owner, final Uri vertex, final Uri fragment) {
		return NativeOutputs.isNative(vertex, fragment) ? loadNative(owner, vertex, fragment) : loadLegacy(owner, vertex, fragment);
	}

	private static GlProgram loadNative(final GlDevice owner, final Uri vertex, final Uri fragment) {
		final String label = vertex + " + " + fragment;
		final ProgramReflection reflection = NativeOutputs.program(vertex, fragment);
		// the build outputs are checked before the first OpenGL call
		final GlApi api = owner.api();
		final int vertexShader = compile(api, label + " (vertex)", Gl.GL_VERTEX_SHADER, NativeOutputs.read(vertex, ".gl", "the GL source"));
		final int fragmentShader;
		try {
			fragmentShader = compile(api, label + " (fragment)", Gl.GL_FRAGMENT_SHADER, NativeOutputs.read(fragment, ".gl", "the GL source"));
		} catch (final RuntimeException e) {
			api.gl.glDeleteShader(vertexShader);
			throw e;
		}
		final int program = link(api, label, vertexShader, fragmentShader, false);
		UniformBlockWriter push = null;
		final BlockLayout pushLayout = reflection.pushConstants();
		if (pushLayout != null) {
			final List<Leaf> leaves = BlockLeaves.flatten(pushLayout, PUSH_INSTANCE);
			push = new UniformBlockWriter(leaves, locations(api, program, leaves), pushLayout.size());
		}
		return new GlProgram(owner, label, program, reflection, push, null);
	}

	private static GlProgram loadLegacy(final GlDevice owner, final Uri vertex, final Uri fragment) {
		final String label = vertex + " + " + fragment;
		final String vertexSource = ShaderIncludes.assemble(vertex);
		final String fragmentSource = ShaderIncludes.assemble(fragment);
		NativeOutputs.rejectUnbuilt(label, vertexSource, fragmentSource);
		final GlApi api = owner.api();
		final int vertexShader = compile(api, label + " (vertex)", Gl.GL_VERTEX_SHADER, vertexSource);
		final int fragmentShader;
		try {
			fragmentShader = compile(api, label + " (fragment)", Gl.GL_FRAGMENT_SHADER, fragmentSource);
		} catch (final RuntimeException e) {
			api.gl.glDeleteShader(vertexShader);
			throw e;
		}
		final int program = link(api, label, vertexShader, fragmentShader, true);
		final LegacyReflection.Result result;
		try {
			result = introspect(api, program);
		} catch (final IllegalArgumentException e) {
			api.gl.glDeleteProgram(program);
			throw new RenderException(label, "the program cannot be described: " + e.getMessage(), "");
		}
		// the samplers get the texture units of their slots once and for all: the set 1 convention of the native programs
		for (final LegacyReflection.SamplerSlot slot : result.samplers()) {
			if (slot.location() < 0) {
				continue;
			}
			try (GlScratch.Mark mark = api.scratch.mark()) {
				final MemorySegment units = api.scratch.allocate(4L * slot.count(), 4L);
				for (int i = 0; i < slot.count(); i++) {
					units.setAtIndex(ValueLayout.JAVA_INT, i, slot.firstUnit() + i);
				}
				api.gl.glProgramUniform1iv(program, slot.location(), slot.count(), units);
			}
		}
		UniformBlockWriter draw = null;
		if (result.reflection().set(2) != null) {
			final BlockLayout block = result.reflection().set(2).binding(0).block();
			final List<Leaf> leaves = BlockLeaves.flatten(block, "");
			draw = new UniformBlockWriter(leaves, locations(api, program, leaves), block.size());
		}
		return new GlProgram(owner, label, program, result.reflection(), null, draw);
	}

	private static int[] locations(final GlApi api, final int program, final List<Leaf> leaves) {
		final int[] locations = new int[leaves.size()];
		for (int i = 0; i < locations.length; i++) {
			locations[i] = api.uniformLocation(program, leaves.get(i).name());
		}
		return locations;
	}

	private static int compile(final GlApi api, final String label, final int type, final CharSequence source) {
		final int shader = api.gl.glCreateShader(type);
		api.shaderSource(shader, source);
		api.gl.glCompileShader(shader);
		if (api.shaderi(shader, Gl.GL_COMPILE_STATUS) == Gl.GL_FALSE) {
			final String log = api.shaderInfoLog(shader);
			api.gl.glDeleteShader(shader);
			throw new RenderException(label, "the shader does not compile", log);
		}
		return shader;
	}

	private static int link(final GlApi api, final String label, final int vertexShader, final int fragmentShader, final boolean legacyAttributes) {
		final int program = api.gl.glCreateProgram();
		api.gl.glAttachShader(program, vertexShader);
		api.gl.glAttachShader(program, fragmentShader);
		if (legacyAttributes) {
			for (int location = 0; location < LEGACY_ATTRIBUTES.length; location++) {
				api.bindAttribLocation(program, location, LEGACY_ATTRIBUTES[location]);
			}
		}
		api.gl.glLinkProgram(program);
		final boolean linked = api.programi(program, Gl.GL_LINK_STATUS) != Gl.GL_FALSE;
		final String log = api.programInfoLog(program);
		api.gl.glDetachShader(program, vertexShader);
		api.gl.glDetachShader(program, fragmentShader);
		api.gl.glDeleteShader(vertexShader);
		api.gl.glDeleteShader(fragmentShader);
		if (!linked) {
			api.gl.glDeleteProgram(program);
			throw new RenderException(label, "the program does not link", log);
		}
		if (legacyAttributes) {
			api.gl.glValidateProgram(program);
		}
		return program;
	}

	/**
	 * The reflection of a linked program, from its active uniforms and attributes.
	 * @throws IllegalArgumentException when the reflection cannot describe it
	 */
	private static LegacyReflection.Result introspect(final GlApi api, final int program) {
		final List<LegacyReflection.Active> uniforms = new ArrayList<>();
		final List<LegacyReflection.Active> attributes = new ArrayList<>();
		final int uniformCount = api.programi(program, Gl.GL_ACTIVE_UNIFORMS);
		final int uniformLength = Math.max(api.programi(program, Gl.GL_ACTIVE_UNIFORM_MAX_LENGTH), 2);
		for (int i = 0; i < uniformCount; i++) {
			try (GlScratch.Mark mark = api.scratch.mark()) {
				final MemorySegment length = api.scratch.allocate(4L, 4L);
				final MemorySegment size = api.scratch.allocate(4L, 4L);
				final MemorySegment type = api.scratch.allocate(4L, 4L);
				final MemorySegment text = api.scratch.allocate(uniformLength, 1L);
				api.gl.glGetActiveUniform(program, i, uniformLength, length, size, type, text);
				final String name = text.getString(0L, StandardCharsets.UTF_8);
				uniforms.add(new LegacyReflection.Active(name, type.get(ValueLayout.JAVA_INT, 0L), size.get(ValueLayout.JAVA_INT, 0L),
						api.uniformLocation(program, name)));
			}
		}
		final int attributeCount = api.programi(program, Gl.GL_ACTIVE_ATTRIBUTES);
		final int attributeLength = Math.max(api.programi(program, Gl.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH), 2);
		for (int i = 0; i < attributeCount; i++) {
			try (GlScratch.Mark mark = api.scratch.mark()) {
				final MemorySegment length = api.scratch.allocate(4L, 4L);
				final MemorySegment size = api.scratch.allocate(4L, 4L);
				final MemorySegment type = api.scratch.allocate(4L, 4L);
				final MemorySegment text = api.scratch.allocate(attributeLength, 1L);
				api.gl.glGetActiveAttrib(program, i, attributeLength, length, size, type, text);
				final String name = text.getString(0L, StandardCharsets.UTF_8);
				attributes.add(new LegacyReflection.Active(name, type.get(ValueLayout.JAVA_INT, 0L), size.get(ValueLayout.JAVA_INT, 0L),
						api.attribLocation(program, name)));
			}
		}
		return LegacyReflection.build(uniforms, attributes);
	}

	/**
	 * The dialect of the program.
	 * @return NATIVE or LEGACY
	 */
	ShaderDialect dialect() {
		return this.reflection.dialect();
	}
}
