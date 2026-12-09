package org.atriasoft.gale.render.shader;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockLayout.Packing;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads the output of {@code spirv-cross --reflect} (one stage) into the render API's model.
 * <p>
 * What it decides, where the JSON of spirv-cross is silent or unusable as is:
 * <ul>
 * <li>a struct's size: spirv-cross gives the members of a struct but not its size (and a block's
 * {@code block_size} stops at the end of the last member, unrounded: {@code Light} is 72 there). The size is made
 * the one the packing gives, so that a reflected layout equals the one {@link BlockLayout#builder} computes: a
 * std140 struct is rounded to 16 bytes ({@code Light} = 80), a std430 struct to its largest alignment. The packing is
 * std140 for the uniform blocks and std430 for the push constants (what glslc gives them); a struct array whose
 * {@code array_stride} differs from that size is refused (another packing was declared);</li>
 * <li>a block's size: the end of its last member (as {@link BlockLayout.Builder#build()}), at least its {@code block_size};</li>
 * <li>the binding kind: a uniform block at binding 0 of set 0 or 2 is a RING_BLOCK, any other a BUFFER_BLOCK;</li>
 * <li>the GL slots: {@link GlSlots}.</li>
 * </ul>
 * Everything the render API cannot bind is refused with a message naming it: storage buffers and images, separate
 * images and samplers, integer samplers, row-major matrices, arrays of arrays or of uniform blocks, unsupported types.
 */
public final class SpirvCrossReflection {
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final List<String> UNSUPPORTED = List.of("ssbos", "images", "separate_images", "separate_samplers", "subpass_inputs",
			"atomic_counters", "acceleration_structures");

	private final JsonNode root;
	private final JsonNode types;

	private SpirvCrossReflection(final JsonNode root) {
		this.root = root;
		this.types = root.path("types");
	}

	/**
	 * Read the reflection of one stage.
	 *
	 * @param json the output of {@code spirv-cross --reflect}
	 * @param stage the stage the module was compiled for
	 * @param source the resource path of the source, written in the result
	 * @param sourceHash the hash of the assembled source, written in the result
	 * @return the reflection of the stage
	 * @throws IllegalArgumentException when the JSON is not a reflection, or the shader declares something the API cannot bind
	 */
	public static StageReflection read(final String json, final ShaderStage stage, final String source, final String sourceHash) {
		final JsonNode root;
		try {
			root = MAPPER.readTree(json);
		} catch (final JsonProcessingException e) {
			throw new IllegalArgumentException("spirv-cross reflection of " + source + " is not JSON: " + e.getOriginalMessage(), e);
		}
		if (root == null || !root.isObject()) {
			throw new IllegalArgumentException("spirv-cross reflection of " + source + " is not a JSON object");
		}
		try {
			return new SpirvCrossReflection(root).read(stage, source, sourceHash);
		} catch (final IllegalArgumentException e) {
			throw new IllegalArgumentException(source + ": " + e.getMessage(), e);
		}
	}

	private StageReflection read(final ShaderStage stage, final String source, final String sourceHash) {
		for (final String key : UNSUPPORTED) {
			if (this.root.has(key) && this.root.get(key).size() > 0) {
				throw new IllegalArgumentException("'" + key + "' is not supported by the render API ("
						+ this.root.get(key).get(0).path("name").asText("?") + "): "
						+ (key.startsWith("separate") ? "use a combined sampler (sampler2D)" : "storage and subpass resources have no binding model"));
			}
		}
		final List<VertexInput> inputs = readInterface("inputs");
		final List<VertexInput> outputs = readInterface("outputs");
		// set -> binding -> layout, ordered
		final Map<Integer, Map<Integer, BindingLayout>> bySet = new TreeMap<>();
		for (final JsonNode ubo : this.root.path("ubos")) {
			final String name = ubo.path("name").asText();
			if (ubo.has("array")) {
				throw new IllegalArgumentException("uniform block " + name + " is an array: not supported");
			}
			final int set = intOf(ubo, "set", name);
			final int binding = intOf(ubo, "binding", name);
			final BlockLayout block = readBlock(ubo.path("type").asText(), name, Packing.STD140, ubo.path("block_size").asInt(0));
			final boolean ring = binding == 0 && (set == 0 || set == 2);
			final BindingLayout layout = BindingLayout.block(binding, ring ? BindingKind.RING_BLOCK : BindingKind.BUFFER_BLOCK, block,
					GlSlots.block(set, binding));
			put(bySet, set, binding, layout);
		}
		for (final JsonNode texture : this.root.path("textures")) {
			final String name = texture.path("name").asText();
			final int set = intOf(texture, "set", name);
			final int binding = intOf(texture, "binding", name);
			final int count = arrayLength(texture, name);
			final String type = texture.path("type").asText();
			final boolean shadow = type.endsWith("Shadow");
			final TextureKind kind = switch (shadow ? type.substring(0, type.length() - "Shadow".length()) : type) {
				case "sampler2D" -> TextureKind.TEXTURE_2D;
				case "sampler2DArray" -> TextureKind.TEXTURE_2D_ARRAY;
				case "samplerCube" -> TextureKind.CUBE;
				default -> throw new IllegalArgumentException("sampler " + name + " has the type " + type
						+ ": only sampler2D, sampler2DArray and samplerCube (and their Shadow forms) are supported");
			};
			put(bySet, set, binding,
					BindingLayout.textures(binding, name, count == 0 ? 1 : count, kind, shadow, GlSlots.texture(set, binding, count == 0 ? 1 : count)));
		}
		final List<SetLayout> sets = new ArrayList<>();
		for (final Map.Entry<Integer, Map<Integer, BindingLayout>> entry : bySet.entrySet()) {
			if (entry.getKey() < 0 || entry.getKey() >= SetLayout.SET_COUNT) {
				throw new IllegalArgumentException("set " + entry.getKey() + " is not in [0, " + (SetLayout.SET_COUNT - 1) + "]");
			}
			sets.add(new SetLayout(entry.getKey(), new ArrayList<>(entry.getValue().values())));
		}
		return new StageReflection(stage, ShaderDialect.NATIVE, source, sourceHash, inputs, outputs, sets, readPush());
	}

	private static void put(final Map<Integer, Map<Integer, BindingLayout>> bySet, final int set, final int binding,
			final BindingLayout layout) {
		if (bySet.computeIfAbsent(set, key -> new TreeMap<>()).put(binding, layout) != null) {
			throw new IllegalArgumentException("set " + set + " binding " + binding + " is declared twice (" + layout.name() + ")");
		}
	}

	private static int intOf(final JsonNode node, final String key, final String name) {
		if (!node.has(key)) {
			throw new IllegalArgumentException(name + " has no " + key + ": declare layout(set = N, binding = N)");
		}
		return node.get(key).asInt();
	}

	private List<VertexInput> readInterface(final String key) {
		final List<VertexInput> out = new ArrayList<>();
		for (final JsonNode variable : this.root.path(key)) {
			final String name = variable.path("name").asText();
			if (!variable.has("location")) {
				throw new IllegalArgumentException(key.substring(0, key.length() - 1) + " " + name + " has no layout(location)");
			}
			if (variable.has("array")) {
				throw new IllegalArgumentException(key.substring(0, key.length() - 1) + " " + name + " is an array: not supported");
			}
			out.add(new VertexInput(name, variable.get("location").asInt(), basicType(variable.path("type").asText(), name)));
		}
		out.sort(Comparator.comparingInt(VertexInput::location));
		return out;
	}

	private BlockLayout readPush() {
		final JsonNode push = this.root.path("push_constants");
		if (push.size() == 0) {
			return null;
		}
		if (push.size() > 1) {
			throw new IllegalArgumentException("more than one push constant block");
		}
		final String typeId = push.get(0).path("type").asText();
		return readBlock(typeId, this.types.path(typeId).path("name").asText(typeId), Packing.STD430, 0);
	}

	private BlockLayout readBlock(final String typeId, final String name, final Packing packing, final int declaredSize) {
		final JsonNode type = this.types.get(typeId);
		if (type == null) {
			throw new IllegalArgumentException("type " + typeId + " of " + name + " is not described");
		}
		final List<BlockMember> members = readMembers(type, name, packing);
		final int end = end(members);
		return new BlockLayout(name, Math.max(end, declaredSize), members);
	}

	private List<BlockMember> readMembers(final JsonNode type, final String owner, final Packing packing) {
		final List<BlockMember> members = new ArrayList<>();
		for (final JsonNode member : type.path("members")) {
			final String name = member.path("name").asText();
			if (member.path("row_major").asBoolean(false)) {
				throw new IllegalArgumentException(owner + "." + name + " is row_major: only column-major matrices are supported");
			}
			if (!member.has("offset")) {
				throw new IllegalArgumentException(owner + "." + name + " has no offset (not a block member)");
			}
			final int offset = member.get("offset").asInt();
			final int length = arrayLength(member, owner + "." + name);
			final int stride = length > 0 ? member.path("array_stride").asInt(0) : 0;
			if (length > 0 && stride == 0) {
				throw new IllegalArgumentException(owner + "." + name + " is an array without a stride");
			}
			final String typeName = member.path("type").asText();
			if (this.types.has(typeName)) {
				final BlockLayout struct = readStruct(typeName, packing);
				if (length > 0 && stride != struct.size()) {
					throw new IllegalArgumentException(owner + "." + name + ": the array stride " + stride + " of struct " + struct.name()
							+ " is not its " + packing + " size " + struct.size() + " (another packing was declared)");
				}
				members.add(new BlockMember(name, UniformType.STRUCT, offset, length, length > 0 ? stride : 0, 0, struct));
			} else {
				final UniformType uniformType = basicType(typeName, owner + "." + name);
				final int matrixStride = uniformType.isMatrix() ? member.path("matrix_stride").asInt(0) : 0;
				if (uniformType.isMatrix() && matrixStride != 16) {
					throw new IllegalArgumentException(owner + "." + name + ": a matrix column stride of " + matrixStride
							+ " is not supported (16 expected)");
				}
				members.add(new BlockMember(name, uniformType, offset, length, stride, matrixStride, null));
			}
		}
		return members;
	}

	/** A struct, its size normalized to what the packing gives (see the class comment). */
	private BlockLayout readStruct(final String typeId, final Packing packing) {
		final JsonNode type = this.types.get(typeId);
		final String name = type.path("name").asText(typeId);
		final List<BlockMember> members = readMembers(type, name, packing);
		final int end = end(members);
		final int rounding = packing == Packing.STD140 ? 16 : alignment(members);
		return new BlockLayout(name, (end + rounding - 1) / rounding * rounding, members);
	}

	private static int end(final List<BlockMember> members) {
		int end = 0;
		for (final BlockMember member : members) {
			final int extent = member.arrayLength() > 0 ? member.arrayLength() * member.arrayStride()
					: (member.type().isStruct() ? member.struct().size() : member.type().size());
			end = Math.max(end, member.offset() + extent);
		}
		return end;
	}

	/** The std430 alignment of a struct: its largest member alignment (a nested struct's own), 4 at least. */
	private static int alignment(final List<BlockMember> members) {
		int alignment = 4;
		for (final BlockMember member : members) {
			alignment = Math.max(alignment, member.type().isStruct() ? alignment(member.struct().members()) : member.type().alignment());
		}
		return alignment;
	}

	private static int arrayLength(final JsonNode node, final String name) {
		final JsonNode array = node.get("array");
		if (array == null) {
			return 0;
		}
		if (array.size() != 1) {
			throw new IllegalArgumentException(name + " is an array of arrays: not supported");
		}
		final JsonNode literal = node.path("array_size_is_literal");
		if (literal.size() > 0 && !literal.get(0).asBoolean(true)) {
			throw new IllegalArgumentException(name + " has an array size that is not a literal (specialization constant): not supported");
		}
		final int length = array.get(0).asInt();
		if (length < 1) {
			throw new IllegalArgumentException(name + " is an unsized array: not supported");
		}
		return length;
	}

	private static UniformType basicType(final String type, final String name) {
		return switch (type) {
			case "float" -> UniformType.FLOAT;
			case "vec2" -> UniformType.VEC2;
			case "vec3" -> UniformType.VEC3;
			case "vec4" -> UniformType.VEC4;
			case "int" -> UniformType.INT;
			case "ivec2" -> UniformType.IVEC2;
			case "ivec3" -> UniformType.IVEC3;
			case "ivec4" -> UniformType.IVEC4;
			case "uint" -> UniformType.UINT;
			case "bool" -> UniformType.BOOL;
			case "mat3" -> UniformType.MAT3;
			case "mat4" -> UniformType.MAT4;
			default -> throw new IllegalArgumentException(name + " has the type " + type + ": not supported (float, vecN, int, ivecN, uint, bool, mat3, mat4)");
		};
	}
}
