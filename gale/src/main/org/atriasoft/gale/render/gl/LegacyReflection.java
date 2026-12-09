package org.atriasoft.gale.render.gl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.shader.GlSlots;

/**
 * The reflection of a legacy program (GLSL 400 with loose uniforms), built from what OpenGL says of the linked program
 * (RENDER_API.md section 5.4): the loose uniforms are the members of one block {@code Draw} in set 2 (laid out with
 * the std140 rules, as a description: they are sent with {@code glProgramUniform}, not through a buffer), the samplers
 * are the textures of set 1 in the order OpenGL lists them, and the attributes are the vertex inputs. Pure: the
 * program is given as plain {@link Active} records.
 */
final class LegacyReflection {
	/**
	 * A uniform or an attribute OpenGL lists.
	 * @param name its name ({@code in_lights[3].color}, {@code in_weights[0]})
	 * @param glType the GL type constant
	 * @param size number of array elements OpenGL reports (1 for a plain value)
	 * @param location its location in the program
	 */
	record Active(String name, int glType, int size, int location) {
	}

	/**
	 * What the introspection found.
	 * @param reflection the reflection of the program
	 * @param samplers the sampler uniforms with the texture units of their slots, in the order of the textures binding
	 * @param skipped the names of the uniforms the API has no type for (doubles, 3D samplers...) or without location (members of a
	 *        uniform block), never written
	 */
	record Result(ProgramReflection reflection, List<SamplerSlot> samplers, List<String> skipped) {
	}

	/**
	 * A sampler of the program and where to point it.
	 * @param location location of the sampler uniform
	 * @param firstUnit first texture unit (16 times the set plus the binding)
	 * @param count number of units (a sampler array)
	 */
	record SamplerSlot(int location, int firstUnit, int count) {
	}

	/** One root name of the uniforms: a value, an array, a struct or an array of structs. */
	private static final class Node {
		UniformType type;
		int length;
		boolean indexed;
		final Map<String, Node> members = new LinkedHashMap<>();
		boolean struct;
		int maxIndex = -1;
	}

	private LegacyReflection() {
	}

	/**
	 * Build the reflection.
	 * @param uniforms the active uniforms of the program
	 * @param attributes the active attributes of the program (the built-in {@code gl_*} ones left out)
	 * @return the reflection and the sampler slots
	 */
	static Result build(final List<Active> uniforms, final List<Active> attributes) {
		final Map<String, Node> roots = new LinkedHashMap<>();
		final List<BindingLayout> textures = new ArrayList<>();
		final List<SamplerSlot> samplers = new ArrayList<>();
		final List<String> skipped = new ArrayList<>();
		int nextBinding = 0;
		for (final Active uniform : uniforms) {
			if (uniform.name().startsWith("gl_")) {
				continue;
			}
			final TextureKind kind = GlFormats.samplerKind(uniform.glType());
			if (kind != null) {
				final String name = stripIndex(uniform.name());
				if (nextBinding + uniform.size() > GlSlots.UNITS_PER_SET) {
					throw new IllegalArgumentException("the program has more than " + GlSlots.UNITS_PER_SET + " texture units in its samplers");
				}
				textures.add(BindingLayout.textures(nextBinding, name, uniform.size(), kind, GlFormats.isShadowSampler(uniform.glType()),
						GlSlots.texture(1, nextBinding, uniform.size())));
				samplers.add(new SamplerSlot(uniform.location(), GlSlots.UNITS_PER_SET + nextBinding, uniform.size()));
				nextBinding += uniform.size();
				continue;
			}
			if (uniform.location() < 0) {
				// a member of a uniform block (a std140 block of a legacy shader): it has no location, glProgramUniform cannot write it
				skipped.add(uniform.name());
				continue;
			}
			final UniformType type = GlFormats.uniformType(uniform.glType());
			if (type == null) {
				skipped.add(uniform.name());
				continue;
			}
			insert(roots, uniform.name(), type, uniform.size());
		}
		final BlockLayout.Builder draw = BlockLayout.builder("Draw");
		for (final Map.Entry<String, Node> entry : roots.entrySet()) {
			add(draw, entry.getKey(), entry.getValue());
		}
		final BlockLayout block = draw.build();
		final List<SetLayout> sets = new ArrayList<>();
		if (!textures.isEmpty()) {
			sets.add(new SetLayout(1, textures));
		}
		if (!block.members().isEmpty()) {
			sets.add(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, block, GlSlots.block(2, 0)))));
		}
		final List<VertexInput> inputs = new ArrayList<>();
		for (final Active attribute : attributes) {
			final UniformType type = GlFormats.uniformType(attribute.glType());
			if (!attribute.name().startsWith("gl_") && attribute.location() >= 0 && type != null && !type.isMatrix() && !type.isBool()
					&& attribute.size() == 1) {
				inputs.add(new VertexInput(attribute.name(), attribute.location(), type));
			}
		}
		inputs.sort((a, b) -> Integer.compare(a.location(), b.location()));
		return new Result(new ProgramReflection(ShaderDialect.LEGACY, inputs, sets, null), samplers, skipped);
	}

	private static String stripIndex(final String name) {
		return name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name;
	}

	/** Put one active uniform in the tree of its root: {@code a}, {@code a[0]}, {@code a.b}, {@code a[2].b}, {@code a[2].b[0]}. */
	private static void insert(final Map<String, Node> roots, final String name, final UniformType type, final int size) {
		final int dot = name.indexOf('.');
		final String head = dot < 0 ? name : name.substring(0, dot);
		final int open = head.indexOf('[');
		final String rootName = open < 0 ? head : head.substring(0, open);
		final Node root = roots.computeIfAbsent(rootName, key -> new Node());
		if (dot < 0) {
			root.type = type;
			root.length = open < 0 ? 0 : size;
			return;
		}
		root.struct = true;
		if (open >= 0) {
			root.indexed = true;
			final int index = Integer.parseInt(head.substring(open + 1, head.length() - 1));
			root.maxIndex = Math.max(root.maxIndex, index);
		}
		final String rest = name.substring(dot + 1);
		final int restOpen = rest.indexOf('[');
		final String memberName = restOpen < 0 ? rest : rest.substring(0, restOpen);
		if (rest.indexOf('.') >= 0) {
			throw new IllegalArgumentException("a struct inside a struct is not supported: " + name);
		}
		final Node member = root.members.computeIfAbsent(memberName, key -> new Node());
		member.type = type;
		member.length = restOpen < 0 ? 0 : size;
	}

	private static void add(final BlockLayout.Builder builder, final String name, final Node node) {
		if (node.struct) {
			final BlockLayout.Builder inner = BlockLayout.builder(name);
			for (final Map.Entry<String, Node> member : node.members.entrySet()) {
				inner.addArray(member.getKey(), member.getValue().type, member.getValue().length);
			}
			builder.addStruct(name, inner.buildStruct(), node.indexed ? node.maxIndex + 1 : 0);
		} else {
			builder.addArray(name, node.type, node.length);
		}
	}
}
