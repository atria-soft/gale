package org.atriasoft.gale.render.shader;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The reflection file of a stage, {@code X.vert.refl.json}: written by {@link ShaderBuild}, read by the backends
 * when a program is loaded. The format is the one of RENDER_API.md section 2.5, with what the first outputs showed to
 * be missing: {@code outputs} (the varyings, to check a vertex stage against its fragment stage), {@code matrixStride}
 * and nested {@code struct} layouts. A field equal to its default (array length 0, matrix stride 0) is not written.
 */
public final class ReflectionJson {
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private ReflectionJson() {
	}

	/**
	 * The JSON text of a stage reflection (indented, a final newline).
	 * @param reflection the reflection
	 * @return the text
	 */
	public static String write(final StageReflection reflection) {
		final ObjectNode root = MAPPER.createObjectNode();
		root.put("stage", reflection.stage().jsonName());
		root.put("dialect", reflection.dialect().name().toLowerCase(Locale.ROOT));
		root.put("source", reflection.source());
		root.put("sourceHash", reflection.sourceHash());
		root.set("inputs", interfaceNode(reflection.inputs()));
		root.set("outputs", interfaceNode(reflection.outputs()));
		final ArrayNode sets = root.putArray("sets");
		for (final SetLayout set : reflection.sets()) {
			final ObjectNode setNode = sets.addObject();
			setNode.put("set", set.set());
			final ArrayNode bindings = setNode.putArray("bindings");
			for (final BindingLayout binding : set.bindings()) {
				final ObjectNode node = bindings.addObject();
				node.put("binding", binding.binding());
				node.put("kind", kindName(binding.kind()));
				node.put("name", binding.name());
				if (binding.kind() == BindingKind.TEXTURE) {
					node.put("count", binding.count());
					node.put("dim", dimensionName(binding.dimension()));
					node.put("shadow", binding.shadow());
					node.put("glSlot", binding.glSlot());
				} else {
					node.put("glSlot", binding.glSlot());
					node.set("block", blockNode(binding.block()));
				}
			}
		}
		if (reflection.pushConstants() != null) {
			root.set("pushConstants", blockNode(reflection.pushConstants()));
		}
		try {
			return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n";
		} catch (final JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Read a reflection file.
	 * @param json the text of the file
	 * @return the reflection
	 * @throws IllegalArgumentException when the text is not a reflection file
	 */
	public static StageReflection read(final String json) {
		final JsonNode root;
		try {
			root = MAPPER.readTree(json);
		} catch (final JsonProcessingException e) {
			throw new IllegalArgumentException("reflection file is not JSON: " + e.getOriginalMessage(), e);
		}
		if (root == null || !root.isObject()) {
			throw new IllegalArgumentException("reflection file is not a JSON object");
		}
		final String dialect = text(root, "dialect");
		final List<SetLayout> sets = new ArrayList<>();
		for (final JsonNode setNode : array(root, "sets")) {
			final List<BindingLayout> bindings = new ArrayList<>();
			for (final JsonNode node : array(setNode, "bindings")) {
				bindings.add(readBinding(node));
			}
			sets.add(new SetLayout(setNode.path("set").asInt(-1), bindings));
		}
		return new StageReflection(ShaderStage.ofJson(text(root, "stage")), ShaderDialect.valueOf(dialect.toUpperCase(Locale.ROOT)),
				text(root, "source"), text(root, "sourceHash"), readInterface(array(root, "inputs")),
				readInterface(array(root, "outputs")), sets, root.has("pushConstants") ? readBlock(root.get("pushConstants")) : null);
	}

	private static BindingLayout readBinding(final JsonNode node) {
		final String kind = text(node, "kind");
		final int binding = node.path("binding").asInt(-1);
		final String name = text(node, "name");
		final int glSlot = node.path("glSlot").asInt(-1);
		return switch (kind) {
			case "texture" -> BindingLayout.textures(binding, name, node.path("count").asInt(1), dimension(text(node, "dim")),
					node.path("shadow").asBoolean(false), glSlot);
			case "ring" -> BindingLayout.block(binding, BindingKind.RING_BLOCK, readBlock(node.get("block")), glSlot);
			case "buffer" -> BindingLayout.block(binding, BindingKind.BUFFER_BLOCK, readBlock(node.get("block")), glSlot);
			default -> throw new IllegalArgumentException("unknown binding kind " + kind + " for " + name);
		};
	}

	private static BlockLayout readBlock(final JsonNode node) {
		if (node == null || !node.isObject()) {
			throw new IllegalArgumentException("a block layout is missing");
		}
		final List<BlockMember> members = new ArrayList<>();
		for (final JsonNode member : array(node, "members")) {
			final UniformType type = UniformType.valueOf(text(member, "type").toUpperCase(Locale.ROOT));
			members.add(new BlockMember(text(member, "name"), type, member.path("offset").asInt(), member.path("arrayLength").asInt(0),
					member.path("arrayStride").asInt(0), member.path("matrixStride").asInt(0),
					type.isStruct() ? readBlock(member.get("struct")) : null));
		}
		return new BlockLayout(text(node, "name"), node.path("size").asInt(), members);
	}

	private static List<VertexInput> readInterface(final JsonNode array) {
		final List<VertexInput> out = new ArrayList<>();
		for (final JsonNode node : array) {
			out.add(new VertexInput(text(node, "name"), node.path("location").asInt(-1),
					UniformType.valueOf(text(node, "type").toUpperCase(Locale.ROOT))));
		}
		return out;
	}

	private static ArrayNode interfaceNode(final List<VertexInput> variables) {
		final ArrayNode array = MAPPER.createArrayNode();
		for (final VertexInput variable : variables) {
			final ObjectNode node = array.addObject();
			node.put("name", variable.name());
			node.put("location", variable.location());
			node.put("type", typeName(variable.type()));
		}
		return array;
	}

	private static ObjectNode blockNode(final BlockLayout block) {
		final ObjectNode node = MAPPER.createObjectNode();
		node.put("name", block.name());
		node.put("size", block.size());
		final ArrayNode members = node.putArray("members");
		for (final BlockMember member : block.members()) {
			final ObjectNode memberNode = members.addObject();
			memberNode.put("name", member.name());
			memberNode.put("type", typeName(member.type()));
			memberNode.put("offset", member.offset());
			if (member.arrayLength() > 0) {
				memberNode.put("arrayLength", member.arrayLength());
				memberNode.put("arrayStride", member.arrayStride());
			}
			if (member.matrixStride() > 0) {
				memberNode.put("matrixStride", member.matrixStride());
			}
			if (member.type().isStruct()) {
				memberNode.set("struct", blockNode(member.struct()));
			}
		}
		return node;
	}

	private static String typeName(final UniformType type) {
		return type.name().toLowerCase(Locale.ROOT);
	}

	private static String kindName(final BindingKind kind) {
		return switch (kind) {
			case RING_BLOCK -> "ring";
			case BUFFER_BLOCK -> "buffer";
			case TEXTURE -> "texture";
		};
	}

	private static String dimensionName(final TextureKind kind) {
		return switch (kind) {
			case TEXTURE_2D -> "2D";
			case TEXTURE_2D_ARRAY -> "2DArray";
			case CUBE -> "cube";
		};
	}

	private static TextureKind dimension(final String name) {
		return switch (name) {
			case "2D" -> TextureKind.TEXTURE_2D;
			case "2DArray" -> TextureKind.TEXTURE_2D_ARRAY;
			case "cube" -> TextureKind.CUBE;
			default -> throw new IllegalArgumentException("unknown texture dimension " + name);
		};
	}

	private static String text(final JsonNode node, final String key) {
		final JsonNode value = node.get(key);
		if (value == null || !value.isTextual()) {
			throw new IllegalArgumentException("reflection file: '" + key + "' is missing");
		}
		return value.asText();
	}

	private static JsonNode array(final JsonNode node, final String key) {
		final JsonNode value = node.get(key);
		if (value == null || !value.isArray()) {
			throw new IllegalArgumentException("reflection file: '" + key + "' is missing");
		}
		return value;
	}
}
