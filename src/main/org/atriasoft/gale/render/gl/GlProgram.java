package org.atriasoft.gale.render.gl;

import java.nio.IntBuffer;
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
import org.atriasoft.gale.render.shader.ProgramLinker;
import org.atriasoft.gale.render.shader.ReflectionJson;
import org.atriasoft.gale.render.shader.ShaderBuild;
import org.atriasoft.gale.render.shader.ShaderIncludes;
import org.atriasoft.gale.render.shader.ShaderSources;
import org.atriasoft.gale.render.shader.ShaderStage;
import org.atriasoft.gale.render.shader.StageReflection;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL41C;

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
	/** A program the facade linked ({@link #adopt}): its samplers keep the facade's units, no pipeline of the API takes it. */
	private final boolean facadeOnly;
	private final UniformBlockWriter.Sink sink = new UniformBlockWriter.Sink() {
		@Override
		public void floats(final int location, final UniformType type, final int count, final float[] values) {
			switch (type) {
			case FLOAT -> GL41C.glProgramUniform1fv(GlProgram.this.name, location, values);
			case VEC2 -> GL41C.glProgramUniform2fv(GlProgram.this.name, location, values);
			case VEC3 -> GL41C.glProgramUniform3fv(GlProgram.this.name, location, values);
			case VEC4 -> GL41C.glProgramUniform4fv(GlProgram.this.name, location, values);
			case MAT3 -> GL41C.glProgramUniformMatrix3fv(GlProgram.this.name, location, false, values);
			case MAT4 -> GL41C.glProgramUniformMatrix4fv(GlProgram.this.name, location, false, values);
			default -> throw new IllegalStateException("not a float uniform: " + type);
			}
		}

		@Override
		public void ints(final int location, final UniformType type, final int count, final int[] values) {
			switch (type) {
			case INT, BOOL -> GL41C.glProgramUniform1iv(GlProgram.this.name, location, values);
			case IVEC2 -> GL41C.glProgramUniform2iv(GlProgram.this.name, location, values);
			case IVEC3 -> GL41C.glProgramUniform3iv(GlProgram.this.name, location, values);
			case IVEC4 -> GL41C.glProgramUniform4iv(GlProgram.this.name, location, values);
			case UINT -> GL41C.glProgramUniform1uiv(GlProgram.this.name, location, values);
			default -> throw new IllegalStateException("not an integer uniform: " + type);
			}
		}
	};

	private GlProgram(final GlDevice owner, final String label, final int name, final ProgramReflection reflection,
			final UniformBlockWriter pushWriter, final UniformBlockWriter drawWriter) {
		this(owner, label, name, reflection, pushWriter, drawWriter, false);
	}

	private GlProgram(final GlDevice owner, final String label, final int name, final ProgramReflection reflection,
			final UniformBlockWriter pushWriter, final UniformBlockWriter drawWriter, final boolean facadeOnly) {
		super(owner, label);
		this.name = name;
		this.reflection = reflection;
		this.pushWriter = pushWriter;
		this.drawWriter = drawWriter;
		this.facadeOnly = facadeOnly;
	}

	/**
	 * Tell if the program is one the facade linked ({@link GlInterop#adoptProgram}): a pipeline of the API refuses it.
	 * @return true for an adopted program
	 */
	boolean isFacadeOnly() {
		return this.facadeOnly;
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
		GL20C.glDeleteProgram(this.name);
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
		final boolean nativeVertex = sibling(vertex, ".spv").exist();
		final boolean nativeFragment = sibling(fragment, ".spv").exist();
		if (nativeVertex != nativeFragment) {
			throw new RenderException(vertex + " + " + fragment, "one stage is native (has " + (nativeVertex ? vertex : fragment)
					+ ".spv) and the other is not: both stages of a program are in the same dialect", "");
		}
		return nativeVertex ? loadNative(owner, vertex, fragment) : loadLegacy(owner, vertex, fragment);
	}

	private static Uri sibling(final Uri uri, final String suffix) {
		return uri.withPath(uri.getPath() + suffix);
	}

	private static String read(final Uri uri, final String what) {
		if (!uri.exist()) {
			throw new RenderException(uri.toString(), what + " not found", "");
		}
		return Uri.getAllDataString(uri);
	}

	private static StageReflection stage(final Uri source, final ShaderStage expected) {
		final String label = source.toString();
		final StageReflection reflection;
		try {
			reflection = ReflectionJson.read(read(sibling(source, ".refl.json"), "the reflection file"));
		} catch (final IllegalArgumentException e) {
			throw new RenderException(label, "the reflection file is unreadable: " + e.getMessage(), "");
		}
		if (reflection.stage() != expected) {
			throw new RenderException(label, "its reflection says " + reflection.stage() + ", expected " + expected, "");
		}
		// The outputs of the build are written at the compile phase: an edited shader or include on a stale target/classes
		// would run the old GLSL without a word. The hash of the source the outputs were made from says it.
		final String current = ShaderBuild.sourceHash(ShaderIncludes.assemble(source));
		if (!current.equals(reflection.sourceHash())) {
			throw new RenderException(label, "the build outputs of this shader are stale (the source or an include changed since the shader"
					+ " build ran): run the shader build again (mvn compile, or org.atriasoft.gale.render.shader.ShaderBuild)", "");
		}
		return reflection;
	}

	private static GlProgram loadNative(final GlDevice owner, final Uri vertex, final Uri fragment) {
		final String label = vertex + " + " + fragment;
		final StageReflection vertexReflection = stage(vertex, ShaderStage.VERTEX);
		final StageReflection fragmentReflection = stage(fragment, ShaderStage.FRAGMENT);
		final ProgramReflection reflection;
		try {
			reflection = ProgramLinker.link(vertexReflection, fragmentReflection);
		} catch (final IllegalArgumentException e) {
			throw new RenderException(label, e.getMessage(), "");
		}
		final int vertexShader = compile(label + " (vertex)", GL20C.GL_VERTEX_SHADER, read(sibling(vertex, ".gl"), "the GL source"));
		final int fragmentShader;
		try {
			fragmentShader = compile(label + " (fragment)", GL20C.GL_FRAGMENT_SHADER, read(sibling(fragment, ".gl"), "the GL source"));
		} catch (final RuntimeException e) {
			GL20C.glDeleteShader(vertexShader);
			throw e;
		}
		final int program = link(label, vertexShader, fragmentShader, false);
		UniformBlockWriter push = null;
		final BlockLayout pushLayout = reflection.pushConstants();
		if (pushLayout != null) {
			final List<Leaf> leaves = BlockLeaves.flatten(pushLayout, PUSH_INSTANCE);
			push = new UniformBlockWriter(leaves, locations(program, leaves), pushLayout.size());
		}
		return new GlProgram(owner, label, program, reflection, push, null);
	}

	/**
	 * A program the facade linked (ResourceProgram), as an object of the device: its reflection comes from the
	 * introspection of the program, as for a legacy program, but nothing of the program is changed (its samplers keep the
	 * units the facade gives them). A program the reflection cannot describe (a struct in a struct, more samplers than a
	 * set has units) gets an empty reflection: the facade binds it by name and locations, nothing reads it.
	 * @param owner the device
	 * @param program the linked OpenGL program, deleted by the device from now on
	 * @param label name for the debug tools
	 * @return the program
	 */
	static GlProgram adopt(final GlDevice owner, final int program, final String label) {
		ProgramReflection reflection;
		try {
			reflection = introspect(program).reflection();
		} catch (final IllegalArgumentException e) {
			reflection = new ProgramReflection(ShaderDialect.LEGACY, List.of(), List.of(), null);
		}
		return new GlProgram(owner, label, program, reflection, null, null, true);
	}

	private static GlProgram loadLegacy(final GlDevice owner, final Uri vertex, final Uri fragment) {
		final String label = vertex + " + " + fragment;
		final String vertexSource = ShaderIncludes.assemble(vertex);
		final String fragmentSource = ShaderIncludes.assemble(fragment);
		if (ShaderSources.isNative(vertexSource) || ShaderSources.isNative(fragmentSource)) {
			throw new RenderException(label, "a native (#version 450) shader has no build outputs (X.spv, X.refl.json, X.gl) next to it: run the"
					+ " shader build (mvn compile)", "");
		}
		final int vertexShader = compile(label + " (vertex)", GL20C.GL_VERTEX_SHADER, vertexSource);
		final int fragmentShader;
		try {
			fragmentShader = compile(label + " (fragment)", GL20C.GL_FRAGMENT_SHADER, fragmentSource);
		} catch (final RuntimeException e) {
			GL20C.glDeleteShader(vertexShader);
			throw e;
		}
		final int program = link(label, vertexShader, fragmentShader, true);
		final LegacyReflection.Result result;
		try {
			result = introspect(program);
		} catch (final IllegalArgumentException e) {
			GL20C.glDeleteProgram(program);
			throw new RenderException(label, "the program cannot be described: " + e.getMessage(), "");
		}
		// the samplers get the texture units of their slots once and for all: the set 1 convention of the native programs
		for (final LegacyReflection.SamplerSlot slot : result.samplers()) {
			if (slot.location() < 0) {
				continue;
			}
			final int[] units = new int[slot.count()];
			for (int i = 0; i < units.length; i++) {
				units[i] = slot.firstUnit() + i;
			}
			GL41C.glProgramUniform1iv(program, slot.location(), units);
		}
		UniformBlockWriter draw = null;
		if (result.reflection().set(2) != null) {
			final BlockLayout block = result.reflection().set(2).binding(0).block();
			final List<Leaf> leaves = BlockLeaves.flatten(block, "");
			draw = new UniformBlockWriter(leaves, locations(program, leaves), block.size());
		}
		return new GlProgram(owner, label, program, result.reflection(), null, draw);
	}

	private static int[] locations(final int program, final List<Leaf> leaves) {
		final int[] locations = new int[leaves.size()];
		for (int i = 0; i < locations.length; i++) {
			locations[i] = GL20C.glGetUniformLocation(program, leaves.get(i).name());
		}
		return locations;
	}

	private static int compile(final String label, final int type, final CharSequence source) {
		final int shader = GL20C.glCreateShader(type);
		GL20C.glShaderSource(shader, source);
		GL20C.glCompileShader(shader);
		if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == GL11C.GL_FALSE) {
			final String log = GL20C.glGetShaderInfoLog(shader);
			GL20C.glDeleteShader(shader);
			throw new RenderException(label, "the shader does not compile", log);
		}
		return shader;
	}

	private static int link(final String label, final int vertexShader, final int fragmentShader, final boolean legacyAttributes) {
		final int program = GL20C.glCreateProgram();
		GL20C.glAttachShader(program, vertexShader);
		GL20C.glAttachShader(program, fragmentShader);
		if (legacyAttributes) {
			for (int location = 0; location < LEGACY_ATTRIBUTES.length; location++) {
				GL20C.glBindAttribLocation(program, location, LEGACY_ATTRIBUTES[location]);
			}
		}
		GL20C.glLinkProgram(program);
		final boolean linked = GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) != GL11C.GL_FALSE;
		final String log = GL20C.glGetProgramInfoLog(program);
		GL20C.glDetachShader(program, vertexShader);
		GL20C.glDetachShader(program, fragmentShader);
		GL20C.glDeleteShader(vertexShader);
		GL20C.glDeleteShader(fragmentShader);
		if (!linked) {
			GL20C.glDeleteProgram(program);
			throw new RenderException(label, "the program does not link", log);
		}
		if (legacyAttributes) {
			GL20C.glValidateProgram(program);
		}
		return program;
	}

	/**
	 * The reflection of a linked program, from its active uniforms and attributes.
	 * @throws IllegalArgumentException when the reflection cannot describe it
	 */
	private static LegacyReflection.Result introspect(final int program) {
		final List<LegacyReflection.Active> uniforms = new ArrayList<>();
		final List<LegacyReflection.Active> attributes = new ArrayList<>();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			final IntBuffer size = stack.mallocInt(1);
			final IntBuffer type = stack.mallocInt(1);
			final int uniformCount = GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_UNIFORMS);
			final int uniformLength = Math.max(GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_UNIFORM_MAX_LENGTH), 2);
			for (int i = 0; i < uniformCount; i++) {
				final String name = GL20C.glGetActiveUniform(program, i, uniformLength, size, type);
				uniforms.add(new LegacyReflection.Active(name, type.get(0), size.get(0), GL20C.glGetUniformLocation(program, name)));
			}
			final int attributeCount = GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_ATTRIBUTES);
			final int attributeLength = Math.max(GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH), 2);
			for (int i = 0; i < attributeCount; i++) {
				final String name = GL20C.glGetActiveAttrib(program, i, attributeLength, size, type);
				attributes.add(new LegacyReflection.Active(name, type.get(0), size.get(0), GL20C.glGetAttribLocation(program, name)));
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
