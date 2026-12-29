package org.atriasoft.gale.render.vk.gen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.atriasoft.gale.render.vk.gen.VkRegistry.Command;
import org.atriasoft.gale.render.vk.gen.VkRegistry.Constant;
import org.atriasoft.gale.render.vk.gen.VkRegistry.EnumGroup;
import org.atriasoft.gale.render.vk.gen.VkRegistry.Field;
import org.atriasoft.gale.render.vk.gen.VkRegistry.Struct;

/**
 * The generator of the Vulkan bindings of {@code render.vk.ffi} (RENDER_VULKAN.md section 1): reads {@code vk.xml} and the
 * committed list {@code tools/vk-subset.txt}, computes the layout of every structure by the natural rules of C, checks it and
 * every constant against the C compiler on the Vulkan headers, and writes {@code Vk} (constants and helpers), the three
 * function tables and one class per structure, in the style of the repository. Test sources only: it is not in gale's jar.
 * Run by {@code tools/vk-bindings.sh}; {@code VkBindingsFreshTest} regenerates in memory and compares.
 * <p>
 * Pure Java on the JDK alone (the script compiles it with javac, without Maven), so that it runs even when the committed
 * bindings do not compile.
 */
public final class VkBindgen {
	/** Version of the generator, part of the fingerprint: bump it when the output changes. */
	public static final int VERSION = 1;
	/** The sources of the generator the fingerprint covers, in {@link #SOURCE_FOLDER}. */
	private static final List<String> GENERATOR_SOURCES = List.of("VkBindgen.java", "VkRegistry.java");
	/** Where the generator sources are, from the module folder (where the script and the tests run). */
	static final Path SOURCE_FOLDER = Path.of("src/test/org/atriasoft/gale/render/vk/gen");
	/** Name of the constant of {@code Vk} that holds the hash of the generated files. */
	static final String HASH_NAME = "BINDINGS_CONTENT_HASH";
	private static final String HASH_PLACEHOLDER = "@CONTENT_HASH@";
	/** Package of the output. */
	static final String PACKAGE = "org.atriasoft.gale.render.vk.ffi";
	/** Functions loaded with a null instance (the loader answers them without an instance). */
	private static final Set<String> GLOBAL = Set.of("vkGetInstanceProcAddr", "vkEnumerateInstanceVersion", "vkEnumerateInstanceExtensionProperties",
			"vkEnumerateInstanceLayerProperties", "vkCreateInstance");
	private static final Set<String> INSTANCE_HANDLES = Set.of("VkInstance", "VkPhysicalDevice");
	private static final Set<String> DEVICE_HANDLES = Set.of("VkDevice", "VkQueue", "VkCommandBuffer");
	private static final Set<String> JAVA_KEYWORDS = Set.of("abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
			"continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if", "implements", "import",
			"instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
			"super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null");
	private static final String STRUCTURE_TYPE = "VkStructureType";

	/** How a value is read and written in Java. */
	enum Kind {
		BYTE("byte", "JAVA_BYTE", 1),
		SHORT("short", "JAVA_SHORT", 2),
		INT("int", "JAVA_INT", 4),
		LONG("long", "JAVA_LONG", 8),
		FLOAT("float", "JAVA_FLOAT", 4),
		DOUBLE("double", "JAVA_DOUBLE", 8),
		ADDRESS("MemorySegment", "ADDRESS", 8),
		STRUCT(null, null, 0);

		final String javaType;
		final String layout;
		final long size;

		Kind(final String javaType, final String layout, final long size) {
			this.javaType = javaType;
			this.layout = layout;
			this.size = size;
		}
	}

	/** What tools/vk-subset.txt asks for. */
	record Subset(List<String> functions, List<String> structs, List<String> enums, List<String> extensions) {
	}

	/** Size and alignment of a structure, and the offset of each member. */
	record Layout(long size, long align, List<Long> offsets) {
	}

	/** One generated file, and the C check of its layouts. */
	record Output(Map<String, String> files, String checkProgram, List<String> expectedCheck) {
	}

	private final VkRegistry registry;
	private final Subset subset;
	private final String fingerprint;
	private final List<Command> functions = new ArrayList<>();
	private final Map<String, Struct> structs = new TreeMap<>();
	private final Map<String, Layout> layouts = new HashMap<>();
	private final Map<String, List<Constant>> enumValues = new TreeMap<>();
	private final List<Constant> apiConstants = new ArrayList<>();
	private final List<Constant> extensionConstants = new ArrayList<>();

	private VkBindgen(final VkRegistry registry, final Subset subset, final String fingerprint) {
		this.registry = registry;
		this.subset = subset;
		this.fingerprint = fingerprint;
	}

	/**
	 * Read the subset file: lines {@code function NAME}, {@code struct NAME}, {@code enum NAME}, {@code extension NAME};
	 * {@code #} starts a comment.
	 * @param lines the lines of the file
	 * @return the subset
	 * @throws IOException on an unknown line
	 */
	static Subset readSubset(final List<String> lines) throws IOException {
		final List<String> functions = new ArrayList<>();
		final List<String> structs = new ArrayList<>();
		final List<String> enums = new ArrayList<>();
		final List<String> extensions = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			final String line = lines.get(i).replaceAll("#.*", "").trim();
			if (line.isEmpty()) {
				continue;
			}
			final String[] words = line.split("\\s+");
			if (words.length != 2) {
				throw new IOException("vk-subset.txt:" + (i + 1) + ": expected 'KIND NAME', found '" + line + "'");
			}
			switch (words[0]) {
				case "function" -> functions.add(words[1]);
				case "struct" -> structs.add(words[1]);
				case "enum" -> enums.add(words[1]);
				case "extension" -> extensions.add(words[1]);
				default -> throw new IOException("vk-subset.txt:" + (i + 1) + ": unknown kind '" + words[0] + "' (function, struct, enum, extension)");
			}
		}
		return new Subset(List.copyOf(functions), List.copyOf(structs), List.copyOf(enums), List.copyOf(extensions));
	}

	/**
	 * Fingerprint of what the bindings come from: the subset file, the version of the generator and the sources of the
	 * generator itself (VkBindgen and VkRegistry, read from the test sources of the module: the working folder is the
	 * module). Written in {@code Vk}; a subset or a generator changed without regenerating shows in VkBindingsFreshTest,
	 * without vk.xml.
	 * @param subsetFile the bytes of tools/vk-subset.txt
	 * @return 16 hexadecimal digits
	 * @throws IOException when a source of the generator cannot be read
	 */
	public static String fingerprint(final byte[] subsetFile) throws IOException {
		try {
			final MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update(subsetFile);
			digest.update(("\nVkBindgen " + VkBindgen.VERSION + "\n").getBytes(StandardCharsets.UTF_8));
			for (final String source : VkBindgen.GENERATOR_SOURCES) {
				digest.update(Files.readAllBytes(VkBindgen.SOURCE_FOLDER.resolve(source)));
				digest.update((byte) 0);
			}
			return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Hash of the content of the generated files (name to content), without the line that holds this very hash in {@code Vk}.
	 * Written in {@code Vk}: a generated file edited by hand shows in VkBindingsFreshTest, without vk.xml.
	 * @param files the generated files, by name
	 * @return 16 hexadecimal digits
	 */
	public static String contentHash(final Map<String, String> files) {
		try {
			final MessageDigest digest = MessageDigest.getInstance("SHA-256");
			for (final Map.Entry<String, String> file : new TreeMap<>(files).entrySet()) {
				digest.update(file.getKey().getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
				digest.update(file.getValue().replaceAll("(?m)^.*" + VkBindgen.HASH_NAME + ".*\\R", "").getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
			}
			return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Generate the bindings in memory.
	 * @param registry the registry
	 * @param subsetFile the bytes of tools/vk-subset.txt
	 * @return the files (name to content) and the C program that checks their layouts with its expected output
	 * @throws IOException when the subset names something the registry does not have, or a layout is not supported
	 */
	static Output generate(final VkRegistry registry, final byte[] subsetFile) throws IOException {
		final String text = new String(subsetFile, StandardCharsets.UTF_8);
		final VkBindgen generator = new VkBindgen(registry, VkBindgen.readSubset(text.lines().toList()), VkBindgen.fingerprint(subsetFile));
		generator.select();
		return generator.emit();
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// Selection: functions, the structures they reach, the enumerations both name.
	// ----------------------------------------------------------------------------------------------------------------------

	private void select() throws IOException {
		for (final String extension : this.subset.extensions()) {
			if (!this.registry.extensions.containsKey(extension)) {
				throw new IOException("vk-subset.txt: no extension " + extension + " for the vulkan API in vk.xml");
			}
		}
		final Deque<String> pending = new ArrayDeque<>();
		final Set<String> enums = new TreeSet<>(this.subset.enums());
		for (final String name : this.subset.functions()) {
			final Command command = this.registry.commands.get(this.registry.resolveCommand(name));
			if (command == null) {
				throw new IOException("vk-subset.txt: no function " + name + " in vk.xml");
			}
			if (!command.name().equals(name)) {
				throw new IOException("vk-subset.txt: " + name + " is an alias of " + command.name() + ": list the latter");
			}
			final String source = this.registry.commandSources.get(name);
			if (source == null) {
				throw new IOException("vk-subset.txt: " + name + " belongs to no API version and no extension of vk.xml");
			}
			if (!source.startsWith("1.") && !this.subset.extensions().contains(source)) {
				throw new IOException("vk-subset.txt: " + name + " comes from " + source + ", which is not listed as an extension");
			}
			this.functions.add(command);
			this.noteType(this.returnTypeName(command), pending, enums);
			for (final Field param : command.params()) {
				this.noteType(param.type(), pending, enums);
			}
		}
		for (final String name : this.subset.structs()) {
			if (!this.registry.structs.containsKey(this.registry.resolveType(name)) || !this.registry.resolveType(name).equals(name)) {
				throw new IOException("vk-subset.txt: no structure " + name + " in vk.xml (or an alias: list what it aliases)");
			}
			pending.add(name);
		}
		while (!pending.isEmpty()) {
			final String name = pending.poll();
			if (this.structs.containsKey(name)) {
				continue;
			}
			final Struct struct = this.registry.structs.get(name);
			this.structs.put(name, struct);
			for (final Field member : struct.members()) {
				this.noteType(member.type(), pending, enums);
			}
		}
		for (final String name : new ArrayList<>(this.structs.keySet())) {
			this.layout(name);
		}
		final Set<String> sTypes = new LinkedHashSet<>();
		for (final Struct struct : this.structs.values()) {
			for (final Field member : struct.members()) {
				if (member.structureType() != null) {
					sTypes.add(member.structureType());
				}
			}
		}
		for (final String name : enums) {
			if (!this.registry.enumGroups.containsKey(name)) {
				throw new IOException("no enumeration " + name + " in vk.xml");
			}
			final List<Constant> values = new ArrayList<>();
			for (final Constant constant : this.registry.constants.values()) {
				if (!name.equals(constant.group()) || constant.alias() != null || !this.wanted(constant.source())) {
					continue;
				}
				if (name.equals(VkBindgen.STRUCTURE_TYPE) && !sTypes.contains(constant.name())) {
					continue;
				}
				values.add(constant);
			}
			if (name.equals(VkBindgen.STRUCTURE_TYPE) && values.size() != sTypes.size()) {
				final Set<String> missing = new TreeSet<>(sTypes);
				values.forEach(value -> missing.remove(value.name()));
				throw new IOException("structure types of no listed version or extension: " + missing);
			}
			if (!values.isEmpty()) {
				this.enumValues.put(name, values);
			}
		}
		for (final Constant constant : this.registry.constants.values()) {
			if (VkRegistry.API_CONSTANTS.equals(constant.group()) && constant.alias() == null
					&& this.registry.constantUsers.getOrDefault(constant.name(), Set.of()).stream().anyMatch(this::wanted)) {
				this.apiConstants.add(constant);
			} else if (constant.group() == null && constant.alias() == null && this.subset.extensions().contains(constant.source())) {
				this.extensionConstants.add(constant);
			}
		}
	}

	private boolean wanted(final String source) {
		return VkRegistry.CORE.equals(source) || this.subset.extensions().contains(source);
	}

	private String returnTypeName(final Command command) {
		return command.returnType().replace("*", "");
	}

	/** Note a type a field or a parameter names: a structure to generate, an enumeration to emit. */
	private void noteType(final String typeName, final Deque<String> pending, final Set<String> enums) {
		final String type = this.registry.resolveType(typeName);
		final String category = this.registry.categories.getOrDefault(type, "");
		switch (category) {
			case "struct", "union" -> pending.add(type);
			case "enum" -> enums.add(type);
			case "bitmask" -> {
				final String bits = this.registry.bitmaskBits.get(type);
				if (bits != null) {
					enums.add(this.registry.resolveType(bits));
				}
			}
			default -> {
			}
		}
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// Layouts: the natural rules of C on a 64-bit platform (LP64 and LLP64 agree on every Vulkan type).
	// ----------------------------------------------------------------------------------------------------------------------

	/**
	 * Kind of a field or parameter that is not an array.
	 * @param typeName its C type
	 * @param pointers its number of {@code *}
	 * @return how Java reads it
	 */
	Kind kind(final String typeName, final int pointers) throws IOException {
		if (pointers > 0) {
			return Kind.ADDRESS;
		}
		final String type = this.registry.resolveType(typeName);
		switch (type) {
			case "char", "int8_t", "uint8_t":
				return Kind.BYTE;
			case "int16_t", "uint16_t":
				return Kind.SHORT;
			case "int32_t", "uint32_t", "int":
				return Kind.INT;
			case "int64_t", "uint64_t", "size_t":
				return Kind.LONG;
			case "float":
				return Kind.FLOAT;
			case "double":
				return Kind.DOUBLE;
			default:
				break;
		}
		final String category = this.registry.categories.getOrDefault(type, "");
		switch (category) {
			case "handle":
				return this.registry.handles.get(type) ? Kind.ADDRESS : Kind.LONG;
			case "funcpointer":
				return Kind.ADDRESS;
			case "enum":
				return Kind.INT;
			case "bitmask":
				return this.kind(this.registry.bitmaskTypes.get(type), 0);
			case "basetype":
				if (this.registry.baseTypes.containsKey(type)) {
					return this.kind(this.registry.baseTypes.get(type), 0);
				}
				break;
			case "struct", "union":
				return Kind.STRUCT;
			default:
				break;
		}
		throw new IOException("type " + typeName + " is not supported by VkBindgen");
	}

	/** Number of elements of a field: the product of its array dimensions (literals or API constants), 1 when none. */
	long count(final Field field) throws IOException {
		long count = 1;
		for (final String dim : field.dims()) {
			final Long literal = VkRegistry.parseInteger(dim);
			if (literal != null) {
				count *= literal;
				continue;
			}
			Constant constant = this.registry.constants.get(dim);
			while (constant != null && constant.alias() != null) {
				constant = this.registry.constants.get(constant.alias());
			}
			if (constant == null || constant.text() != null) {
				throw new IOException("array size " + dim + " of " + field.name() + " is not an integer constant");
			}
			count *= constant.value();
		}
		return count;
	}

	private Layout layout(final String name) throws IOException {
		final Layout known = this.layouts.get(name);
		if (known != null) {
			return known;
		}
		final Struct struct = this.structs.get(name);
		if (struct == null) {
			throw new IOException("structure " + name + " is used but not selected");
		}
		long offset = 0;
		long align = 1;
		long size = 0;
		final List<Long> offsets = new ArrayList<>();
		for (final Field member : struct.members()) {
			if (member.bitfield() != null) {
				throw new IOException(name + "." + member.name() + " is a bitfield: not supported by VkBindgen");
			}
			final Kind kind = this.kind(member.type(), member.pointers());
			final long elementSize;
			final long elementAlign;
			if (kind == Kind.STRUCT) {
				final Layout inner = this.layout(this.registry.resolveType(member.type()));
				elementSize = inner.size();
				elementAlign = inner.align();
			} else {
				elementSize = kind.size;
				elementAlign = kind.size;
			}
			final long memberSize = elementSize * this.count(member);
			align = Math.max(align, elementAlign);
			if (struct.union()) {
				offsets.add(0L);
				size = Math.max(size, memberSize);
			} else {
				offset = VkBindgen.alignUp(offset, elementAlign);
				offsets.add(offset);
				offset += memberSize;
				size = offset;
			}
		}
		final Layout layout = new Layout(VkBindgen.alignUp(size, align), align, List.copyOf(offsets));
		this.layouts.put(name, layout);
		return layout;
	}

	/**
	 * Whether a command comes from the core of Vulkan 1.0 to 1.3 (required), not from a later version or an extension. The
	 * minor version is compared as a number: as text, "1.10" would sort before "1.3".
	 * @param source the version ("1.3") or the extension the registry gives the command
	 * @return true for "1.0" to "1.3"
	 */
	static boolean isCoreUpTo13(final String source) {
		final Matcher matcher = Pattern.compile("1\\.(\\d+)").matcher(source);
		return matcher.matches() && Integer.parseInt(matcher.group(1)) <= 3;
	}

	private static long alignUp(final long value, final long align) {
		return (value + align - 1) / align * align;
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// Emission.
	// ----------------------------------------------------------------------------------------------------------------------

	private String header() {
		return "// Generated by tools/vk-bindings.sh from vk.xml " + this.registry.version + "." + this.registry.headerVersion + " (VkBindgen " + VkBindgen.VERSION
				+ "): do not edit.\npackage " + VkBindgen.PACKAGE + ";\n\n";
	}

	private Output emit() throws IOException {
		for (final String reserved : List.of("Vk", "VkGlobalFunctions", "VkInstanceFunctions", "VkDeviceFunctions")) {
			if (this.structs.containsKey(reserved)) {
				throw new IOException("structure " + reserved + " has the name of a generated class");
			}
		}
		final Map<String, String> files = new TreeMap<>();
		files.put("Vk.java", this.emitConstants());
		files.put("VkGlobalFunctions.java", this.emitTable("VkGlobalFunctions", this.tableFunctions(0)));
		files.put("VkInstanceFunctions.java", this.emitTable("VkInstanceFunctions", this.tableFunctions(1)));
		files.put("VkDeviceFunctions.java", this.emitTable("VkDeviceFunctions", this.tableFunctions(2)));
		for (final Struct struct : this.structs.values()) {
			files.put(struct.name() + ".java", this.emitStruct(struct));
		}
		files.put("Vk.java", files.get("Vk.java").replace(VkBindgen.HASH_PLACEHOLDER, VkBindgen.contentHash(files)));
		final List<String> expected = new ArrayList<>();
		final String program = this.emitCheck(expected);
		return new Output(files, program, expected);
	}

	/** A method that lists the signatures of some functions, each once, in their first order. */
	private void signatures(final StringBuilder out, final String method, final String what, final List<Command> commands) throws IOException {
		final Set<String> each = new LinkedHashSet<>();
		for (final Command command : commands) {
			each.add(this.descriptor(command));
		}
		out.append("\n\t/**\n\t * ").append(what).append(", each once: what {@link Vk#linkAhead} can make before the functions are known.\n\t * @return them\n\t */\n");
		out.append("\tpublic static List<FunctionDescriptor> ").append(method).append("() {\n\t\treturn List.of(\n\t\t\t\t")
				.append(String.join(",\n\t\t\t\t", each)).append(");\n\t}\n");
	}

	/** Functions of a table: 0 global, 1 instance, 2 device. */
	private List<Command> tableFunctions(final int table) throws IOException {
		final List<Command> out = new ArrayList<>();
		for (final Command command : this.functions) {
			final int which;
			if (VkBindgen.GLOBAL.contains(command.name())) {
				which = 0;
			} else if (command.name().equals("vkGetDeviceProcAddr")) {
				which = 1;
			} else if (!command.params().isEmpty() && VkBindgen.INSTANCE_HANDLES.contains(command.params().get(0).type())) {
				which = 1;
			} else if (!command.params().isEmpty() && VkBindgen.DEVICE_HANDLES.contains(command.params().get(0).type())) {
				which = 2;
			} else {
				throw new IOException("cannot tell the level of " + command.name());
			}
			if (which == table) {
				out.add(command);
			}
		}
		// vkGetInstanceProcAddr first: the constructor of the global table loads the others through it.
		out.sort(Comparator.comparing((final Command command) -> !command.name().equals("vkGetInstanceProcAddr")).thenComparing(Command::name));
		return out;
	}

	private String emitConstants() throws IOException {
		final StringBuilder out = new StringBuilder(this.header());
		out.append("import java.lang.foreign.FunctionDescriptor;\n");
		out.append("import java.lang.foreign.Linker;\n");
		out.append("import java.lang.foreign.MemorySegment;\n");
		out.append("import java.lang.foreign.ValueLayout;\n");
		out.append("import java.lang.invoke.MethodHandle;\n\n");
		out.append("import org.atriasoft.gale.render.RenderException;\n\n");
		out.append("/**\n");
		out.append(" * The constants of the Vulkan subset of tools/vk-subset.txt (API constants, values of the enumerations and bits its\n");
		out.append(" * structures and functions name, names of its extensions) and the helpers of the generated classes.\n");
		out.append(" */\n");
		out.append("public final class Vk {\n");
		out.append("\t/** Fingerprint of tools/vk-subset.txt and of the sources of the generator (VkBindingsFreshTest). */\n");
		out.append("\tpublic static final String BINDINGS_FINGERPRINT = \"").append(this.fingerprint).append("\";\n");
		out.append("\t/** Hash of the content of the generated files, without this line (VkBindingsFreshTest). */\n");
		out.append("\tpublic static final String ").append(VkBindgen.HASH_NAME).append(" = \"").append(VkBindgen.HASH_PLACEHOLDER).append("\";\n");
		out.append("\t/** VK_HEADER_VERSION of the vk.xml these bindings come from. */\n");
		out.append("\tpublic static final int HEADER_VERSION = ").append(this.registry.headerVersion).append(";\n");
		out.append("\t/** Version of the vk.xml these bindings come from. */\n");
		out.append("\tpublic static final String REGISTRY_VERSION = \"").append(this.registry.version).append(".").append(this.registry.headerVersion)
				.append("\";\n");
		out.append("\t/** VK_API_VERSION_1_3. */\n");
		out.append("\tpublic static final int API_VERSION_1_3 = Vk.makeApiVersion(0, 1, 3, 0);\n");
		out.append("\t/** VK_API_VERSION_1_4. */\n");
		out.append("\tpublic static final int API_VERSION_1_4 = Vk.makeApiVersion(0, 1, 4, 0);\n");
		out.append("\t/** Offset of pNext in every structure that has one. */\n");
		out.append("\tpublic static final long PNEXT_OFFSET = 8;\n");
		out.append("\tprivate static final Linker LINKER = Linker.nativeLinker();\n");
		out.append("\n\t// API constants\n");
		for (final Constant constant : this.apiConstants) {
			out.append("\tpublic static final ").append(this.apiConstantDeclaration(constant)).append(";\n");
		}
		out.append("\n\t// Extensions\n");
		for (final Constant constant : this.extensionConstants) {
			if (constant.text() != null) {
				out.append("\tpublic static final String ").append(constant.name()).append(" = ").append(constant.text()).append(";\n");
			} else {
				out.append("\tpublic static final int ").append(constant.name()).append(" = ").append(constant.value()).append(";\n");
			}
		}
		for (final Map.Entry<String, List<Constant>> entry : this.enumValues.entrySet()) {
			final EnumGroup group = this.registry.enumGroups.get(entry.getKey());
			out.append("\n\t// ").append(entry.getKey()).append("\n");
			for (final Constant constant : entry.getValue()) {
				out.append("\tpublic static final ").append(group.bitwidth() == 64 ? "long " : "int ").append(constant.name()).append(" = ")
						.append(VkBindgen.literal(group, constant.value())).append(";\n");
			}
		}
		out.append("\n\tprivate Vk() {\n\t}\n");
		out.append("""

				\t/**
				\t * VK_MAKE_API_VERSION.
				\t * @param variant the variant, 0 for Vulkan
				\t * @param major major version
				\t * @param minor minor version
				\t * @param patch patch version
				\t * @return the packed version
				\t */
				\tpublic static int makeApiVersion(final int variant, final int major, final int minor, final int patch) {
				\t\treturn variant << 29 | major << 22 | minor << 12 | patch;
				\t}

				\t/**
				\t * Text of a packed version.
				\t * @param version a version made by {@link #makeApiVersion}
				\t * @return "major.minor.patch"
				\t */
				\tpublic static String versionText(final int version) {
				\t\treturn (version >>> 22 & 0x7F) + "." + (version >>> 12 & 0x3FF) + "." + (version & 0xFFF);
				\t}

				\t/**
				\t * Chain structures by their pNext (offset 8 in every chainable structure): first, then each of next in order. The
				\t * pNext of the last one is left as it is (null after allocate).
				\t * @param first the head of the chain
				\t * @param next the structures that follow it
				\t * @return first
				\t */
				\tpublic static MemorySegment chain(final MemorySegment first, final MemorySegment... next) {
				\t\tMemorySegment previous = first;
				\t\tfor (final MemorySegment one : next) {
				\t\t\tprevious.set(ValueLayout.ADDRESS, Vk.PNEXT_OFFSET, one);
				\t\t\tprevious = one;
				\t\t}
				\t\treturn first;
				\t}

				\t/**
				\t * Read a NUL-terminated UTF-8 string Vulkan points to.
				\t * @param pointer the pointer, may be NULL
				\t * @return the string, null for NULL
				\t */
				\tpublic static String string(final MemorySegment pointer) {
				\t\tif (pointer.address() == 0) {
				\t\t\treturn null;
				\t\t}
				\t\treturn pointer.reinterpret(Long.MAX_VALUE).getString(0);
				\t}

				""");
		out.append("\t/**\n\t * Name of a VkResult.\n\t * @param result the value\n\t * @return its name, or \"VkResult n\" for a value outside the subset\n\t */\n");
		out.append("\tpublic static String resultName(final int result) {\n\t\treturn switch (result) {\n");
		final List<Constant> results = this.enumValues.get("VkResult");
		if (results == null) {
			throw new IOException("VkResult is not in the subset: list a function that returns it");
		}
		for (final Constant constant : results) {
			out.append("\t\t\tcase ").append(constant.name()).append(" -> \"").append(constant.name()).append("\";\n");
		}
		out.append("\t\t\tdefault -> \"VkResult \" + result;\n\t\t};\n\t}\n");
		out.append("""

				\t/**
				\t * Link a function the loader or the driver returned.
				\t * @param address its address, NULL when it is absent
				\t * @param name its name
				\t * @param descriptor its C signature
				\t * @param required whether its absence is an error (a function of the API versions) or cuts a feature (an extension)
				\t * @param critical whether it is linked as a critical function (short, never calls back into Java)
				\t * @return the handle, null when the function is absent and not required
				\t */
				\tstatic MethodHandle link(final MemorySegment address, final String name, final FunctionDescriptor descriptor, final boolean required,
				\t\t\tfinal boolean critical) {
				\t\tif (address.address() == 0) {
				\t\t\tif (required) {
				\t\t\t\tthrow new RenderException("vulkan", name + " is missing from the Vulkan implementation", "");
				\t\t\t}
				\t\t\treturn null;
				\t\t}
				\t\tif (critical) {
				\t\t\treturn Vk.LINKER.downcallHandle(address, descriptor, Linker.Option.critical(false));
				\t\t}
				\t\treturn Vk.LINKER.downcallHandle(address, descriptor);
				\t}

				\t/**
				\t * Make what the functions of a signature share, that Java keeps: {@link #link} then takes some microseconds instead
				\t * of the milliseconds of the first function of a signature. No native code is called. Any thread.
				\t * @param descriptor the C signature
				\t * @param critical whether the functions are linked as critical
				\t */
				\tpublic static void linkAhead(final FunctionDescriptor descriptor, final boolean critical) {
				\t\tif (critical) {
				\t\t\tVk.LINKER.downcallHandle(descriptor, Linker.Option.critical(false));
				\t\t} else {
				\t\t\tVk.LINKER.downcallHandle(descriptor);
				\t\t}
				\t}

				\t/**
				\t * The error of a call to a function that was not found.
				\t * @param name the function
				\t * @return the error to throw
				\t */
				\tstatic RenderException missing(final String name) {
				\t\treturn new RenderException("vulkan", name + " is not available (its extension is not enabled or not supported)", "");
				\t}

				\t/**
				\t * What a call through a method handle threw, as an unchecked exception.
				\t * @param error what invokeExact threw
				\t * @return the exception to throw
				\t */
				\tstatic RuntimeException rethrow(final Throwable error) {
				\t\tif (error instanceof final RuntimeException runtime) {
				\t\t\treturn runtime;
				\t\t}
				\t\tif (error instanceof final Error fatal) {
				\t\t\tthrow fatal;
				\t\t}
				\t\treturn new IllegalStateException(error);
				\t}
				}
				""");
		return out.toString();
	}

	private String apiConstantDeclaration(final Constant constant) throws IOException {
		final String type = constant.cType() == null ? "uint32_t" : constant.cType();
		switch (type) {
			case "uint32_t", "int32_t":
				if (constant.text() != null) {
					break;
				}
				if (constant.value() > Integer.MAX_VALUE) {
					return "int " + constant.name() + " = 0x" + Long.toHexString(constant.value()).toUpperCase() + "";
				}
				return "int " + constant.name() + " = " + constant.value();
			case "uint64_t":
				if (constant.text() != null) {
					break;
				}
				return "long " + constant.name() + " = " + (constant.value() < 0 ? "0x" + Long.toHexString(constant.value()).toUpperCase() + "L" : constant.value() + "L");
			case "float":
				if (constant.text() == null) {
					break;
				}
				return "float " + constant.name() + " = " + constant.text().replace("F", "f");
			default:
				break;
		}
		throw new IOException("API constant " + constant.name() + " of type " + type + " is not supported: " + constant);
	}

	private static String literal(final EnumGroup group, final long value) {
		if (!group.bitmask()) {
			return Long.toString(value);
		}
		if (group.bitwidth() == 64) {
			return String.format("0x%016XL", value);
		}
		return String.format("0x%08X", value & 0xFFFF_FFFFL);
	}

	private static String javaName(final String name) {
		return VkBindgen.JAVA_KEYWORDS.contains(name) ? name + "_" : name;
	}

	private String emitTable(final String className, final List<Command> commands) throws IOException {
		final StringBuilder out = new StringBuilder(this.header());
		out.append("import java.lang.foreign.Arena;\n");
		out.append("import java.lang.foreign.FunctionDescriptor;\n");
		out.append("import java.lang.foreign.MemorySegment;\n");
		out.append("import java.lang.foreign.ValueLayout;\n");
		out.append("import java.lang.invoke.MethodHandle;\n");
		out.append("import java.util.List;\n\n");
		switch (className) {
			case "VkGlobalFunctions" -> out.append("""
					/**
					 * The global Vulkan functions: vkGetInstanceProcAddr, linked from the address the loader exports, and the functions it
					 * gives without an instance.
					 */
					""");
			case "VkInstanceFunctions" -> out.append("""
					/** The Vulkan functions of an instance and of its physical devices, loaded by vkGetInstanceProcAddr(instance). */
					""");
			default -> out.append("""
					/**
					 * The Vulkan functions of a device, its queues and command buffers, loaded by vkGetDeviceProcAddr(device): calls go to
					 * the driver without the trampoline of the loader. Those of an instance extension (debug utils) are loaded by
					 * vkGetInstanceProcAddr(instance). The vkCmd* functions are linked as critical (short, no call back into Java) when
					 * asked, which a debug messenger forbids: the validation layer may call it back during the call.
					 */
					""");
		}
		out.append("public final class ").append(className).append(" {\n");
		for (final Command command : commands) {
			out.append("\tprivate final MethodHandle ").append(command.name()).append(";\n");
		}
		out.append("\n");
		switch (className) {
			case "VkGlobalFunctions" -> {
				out.append("\t/**\n\t * Link vkGetInstanceProcAddr and load the global functions through it.\n");
				out.append("\t * @param getInstanceProcAddr address of vkGetInstanceProcAddr, the one symbol looked for in the Vulkan loader\n\t */\n");
				out.append("\tpublic VkGlobalFunctions(final MemorySegment getInstanceProcAddr) {\n");
			}
			case "VkInstanceFunctions" -> {
				out.append("\t/**\n\t * Load the functions of an instance.\n\t * @param global the global functions\n\t * @param instance the VkInstance\n\t */\n");
				out.append("\tpublic VkInstanceFunctions(final VkGlobalFunctions global, final MemorySegment instance) {\n");
			}
			default -> {
				out.append("\t/**\n\t * Load the functions of a device.\n\t * @param global the global functions\n\t * @param instance the VkInstance\n");
				out.append("\t * @param instanceFunctions the functions of the instance\n\t * @param device the VkDevice\n");
				out.append("\t * @param criticalCommands whether the vkCmd* functions are linked as critical (only without a debug messenger)\n\t */\n");
				out.append("\tpublic VkDeviceFunctions(final VkGlobalFunctions global, final MemorySegment instance, final VkInstanceFunctions instanceFunctions,\n");
				out.append("\t\t\tfinal MemorySegment device, final boolean criticalCommands) {\n");
			}
		}
		for (final Command command : commands) {
			final String name = command.name();
			final String descriptor = this.descriptor(command);
			final boolean required = VkBindgen.isCoreUpTo13(this.registry.commandSources.get(name));
			final String address;
			switch (className) {
				case "VkGlobalFunctions" -> {
					if (name.equals("vkGetInstanceProcAddr")) {
						out.append("\t\tthis.vkGetInstanceProcAddr = Vk.link(getInstanceProcAddr, \"vkGetInstanceProcAddr\", ").append(descriptor)
								.append(", true, false);\n");
						continue;
					}
					address = "this.procAddr(MemorySegment.NULL, \"" + name + "\")";
				}
				case "VkInstanceFunctions" -> address = "global.procAddr(instance, \"" + name + "\")";
				default -> {
					final String source = this.registry.commandSources.get(name);
					final VkRegistry.Extension extension = this.registry.extensions.get(source);
					if (extension != null && extension.type().equals("instance")) {
						address = "global.procAddr(instance, \"" + name + "\")";
					} else {
						address = "instanceFunctions.deviceProcAddr(device, \"" + name + "\")";
					}
				}
			}
			final String critical = className.equals("VkDeviceFunctions") && name.startsWith("vkCmd") ? "criticalCommands" : "false";
			out.append("\t\tthis.").append(name).append(" = Vk.link(").append(address).append(", \"").append(name).append("\", ").append(descriptor).append(", ")
					.append(required).append(", ").append(critical).append(");\n");
		}
		out.append("\t}\n");
		this.signatures(out, "signatures", "The C signatures of these functions" + (className.equals("VkDeviceFunctions") ? " but the vkCmd* ones" : ""),
				commands.stream().filter(command -> !className.equals("VkDeviceFunctions") || !command.name().startsWith("vkCmd")).toList());
		if (className.equals("VkDeviceFunctions")) {
			this.signatures(out, "commandSignatures", "The C signatures of the vkCmd* functions", commands.stream().filter(command -> command.name().startsWith("vkCmd")).toList());
		}
		if (className.equals("VkGlobalFunctions")) {
			out.append("""

					\t/**
					\t * vkGetInstanceProcAddr with a Java name.
					\t * @param instance the VkInstance, NULL for a global function
					\t * @param name the name of the function
					\t * @return its address, NULL when it is unknown
					\t */
					\tpublic MemorySegment procAddr(final MemorySegment instance, final String name) {
					\t\ttry (Arena arena = Arena.ofConfined()) {
					\t\t\treturn this.vkGetInstanceProcAddr(instance, arena.allocateFrom(name));
					\t\t}
					\t}
					""");
		} else if (className.equals("VkInstanceFunctions")) {
			out.append("""

					\t/**
					\t * vkGetDeviceProcAddr with a Java name.
					\t * @param device the VkDevice
					\t * @param name the name of the function
					\t * @return its address, NULL when it is unknown or not enabled
					\t */
					\tpublic MemorySegment deviceProcAddr(final MemorySegment device, final String name) {
					\t\ttry (Arena arena = Arena.ofConfined()) {
					\t\t\treturn this.vkGetDeviceProcAddr(device, arena.allocateFrom(name));
					\t\t}
					\t}
					""");
		}
		for (final Command command : commands) {
			this.emitFunction(out, command);
		}
		out.append("}\n");
		return out.toString();
	}

	private String descriptor(final Command command) throws IOException {
		final StringBuilder out = new StringBuilder();
		final String returnType = command.returnType();
		final Kind returnKind = returnType.equals("void") ? null : this.kind(this.returnTypeName(command), returnType.endsWith("*") ? 1 : 0);
		if (returnKind == Kind.STRUCT) {
			throw new IOException(command.name() + " returns a structure: not supported by VkBindgen");
		}
		out.append(returnKind == null ? "FunctionDescriptor.ofVoid(" : "FunctionDescriptor.of(ValueLayout." + returnKind.layout);
		boolean first = returnKind == null;
		for (final Field param : command.params()) {
			final Kind kind = param.isArray() ? Kind.ADDRESS : this.kind(param.type(), param.pointers());
			if (kind == Kind.STRUCT) {
				throw new IOException(command.name() + " takes a structure by value (" + param.name() + "): not supported by VkBindgen");
			}
			out.append(first ? "" : ", ").append("ValueLayout.").append(kind.layout);
			first = false;
		}
		return out.append(")").toString();
	}

	private void emitFunction(final StringBuilder out, final Command command) throws IOException {
		final String name = command.name();
		final String source = this.registry.commandSources.get(name);
		final boolean required = VkBindgen.isCoreUpTo13(source);
		final String returnType = command.returnType();
		final Kind returnKind = returnType.equals("void") ? null : this.kind(this.returnTypeName(command), returnType.endsWith("*") ? 1 : 0);
		out.append("\n\t/**\n\t * ").append(name).append(" (").append(source.startsWith("1.") ? "Vulkan " + source : source).append(").\n");
		final List<String> params = new ArrayList<>();
		final List<String> args = new ArrayList<>();
		for (final Field param : command.params()) {
			final Kind kind = param.isArray() ? Kind.ADDRESS : this.kind(param.type(), param.pointers());
			final String javaName = VkBindgen.javaName(param.name());
			out.append("\t * @param ").append(javaName).append(" ").append(this.cText(param)).append("\n");
			params.add("final " + kind.javaType + " " + javaName);
			args.add(javaName);
		}
		if (returnKind != null) {
			out.append("\t * @return ").append(returnType).append("\n");
		}
		out.append("\t */\n");
		out.append("\tpublic ").append(returnKind == null ? "void" : returnKind.javaType).append(" ").append(name).append("(").append(String.join(", ", params))
				.append(") {\n");
		if (!required) {
			out.append("\t\tif (this.").append(name).append(" == null) {\n\t\t\tthrow Vk.missing(\"").append(name).append("\");\n\t\t}\n");
		}
		out.append("\t\ttry {\n\t\t\t");
		if (returnKind != null) {
			out.append("return (").append(returnKind.javaType).append(") ");
		}
		out.append("this.").append(name).append(".invokeExact(").append(String.join(", ", args)).append(");\n");
		out.append("\t\t} catch (final Throwable error) {\n\t\t\tthrow Vk.rethrow(error);\n\t\t}\n\t}\n");
		if (!required) {
			out.append("\n\t/**\n\t * @return whether ").append(name).append(" (").append(source).append(") was found\n\t */\n");
			out.append("\tpublic boolean has").append(Character.toUpperCase(name.charAt(0))).append(name.substring(1)).append("() {\n");
			out.append("\t\treturn this.").append(name).append(" != null;\n\t}\n");
		}
	}

	/** The C declaration of a field, for the comments. */
	private String cText(final Field field) {
		final StringBuilder out = new StringBuilder("{@code ").append(field.type());
		out.append("*".repeat(field.pointers()));
		for (final String dim : field.dims()) {
			out.append("[").append(dim).append("]");
		}
		return out.append("}").toString();
	}

	private String emitStruct(final Struct struct) throws IOException {
		final String name = struct.name();
		final Layout layout = this.layouts.get(name);
		final StringBuilder body = new StringBuilder();
		boolean usesValueLayout = false;
		boolean usesObjects = false;
		String sType = null;
		for (int i = 0; i < struct.members().size(); i++) {
			final Field member = struct.members().get(i);
			final long offset = layout.offsets().get(i);
			final String method = VkBindgen.javaName(member.name());
			final Kind kind = this.kind(member.type(), member.pointers());
			final boolean setter = !struct.returnedOnly() || member.name().equals("sType") || member.name().equals("pNext");
			if (member.structureType() != null) {
				sType = member.structureType();
			}
			body.append("\n\t// ").append(this.cText(member).replace("{@code ", "").replace("}", "")).append(" ").append(member.name()).append("\n");
			if (!member.isArray()) {
				if (kind == Kind.STRUCT) {
					final String inner = this.registry.resolveType(member.type());
					body.append("\tpublic static MemorySegment ").append(method).append("(final MemorySegment struct) {\n");
					body.append("\t\treturn struct.asSlice(").append(offset).append(", ").append(inner).append(".SIZE);\n\t}\n");
					continue;
				}
				usesValueLayout = true;
				body.append("\tpublic static ").append(kind.javaType).append(" ").append(method).append("(final MemorySegment struct) {\n");
				body.append("\t\treturn struct.get(ValueLayout.").append(kind.layout).append(", ").append(offset).append(");\n\t}\n");
				if (setter) {
					body.append("\n\tpublic static void ").append(method).append("(final MemorySegment struct, final ").append(kind.javaType).append(" value) {\n");
					body.append("\t\tstruct.set(ValueLayout.").append(kind.layout).append(", ").append(offset).append(", value);\n\t}\n");
				}
				continue;
			}
			final long count = this.count(member);
			final String type = this.registry.resolveType(member.type());
			if (member.pointers() == 0 && type.equals("char")) {
				body.append("\tpublic static String ").append(method).append("(final MemorySegment struct) {\n");
				body.append("\t\treturn struct.asSlice(").append(offset).append(", ").append(count).append(").getString(0);\n\t}\n");
				continue;
			}
			if (member.pointers() == 0 && type.equals("uint8_t")) {
				body.append("\tpublic static MemorySegment ").append(method).append("(final MemorySegment struct) {\n");
				body.append("\t\treturn struct.asSlice(").append(offset).append(", ").append(count).append(");\n\t}\n");
				continue;
			}
			usesObjects = true;
			if (kind == Kind.STRUCT) {
				final String inner = this.registry.resolveType(member.type());
				body.append("\tpublic static MemorySegment ").append(method).append("(final MemorySegment struct, final int index) {\n");
				body.append("\t\treturn struct.asSlice(").append(offset).append(" + ").append(inner).append(".SIZE * Objects.checkIndex(index, ").append(count)
						.append("), ").append(inner).append(".SIZE);\n\t}\n");
				continue;
			}
			usesValueLayout = true;
			body.append("\tpublic static ").append(kind.javaType).append(" ").append(method).append("(final MemorySegment struct, final int index) {\n");
			body.append("\t\treturn struct.get(ValueLayout.").append(kind.layout).append(", ").append(offset).append(" + ").append(kind.size)
					.append("L * Objects.checkIndex(index, ").append(count).append("));\n\t}\n");
			if (setter) {
				body.append("\n\tpublic static void ").append(method).append("(final MemorySegment struct, final int index, final ").append(kind.javaType)
						.append(" value) {\n");
				body.append("\t\tstruct.set(ValueLayout.").append(kind.layout).append(", ").append(offset).append(" + ").append(kind.size)
						.append("L * Objects.checkIndex(index, ").append(count).append("), value);\n\t}\n");
			}
		}
		if (sType != null) {
			usesValueLayout = true;
		}
		final StringBuilder out = new StringBuilder(this.header());
		out.append("import java.lang.foreign.MemorySegment;\n");
		out.append("import java.lang.foreign.SegmentAllocator;\n");
		if (usesValueLayout) {
			out.append("import java.lang.foreign.ValueLayout;\n");
		}
		if (usesObjects) {
			out.append("import java.util.Objects;\n");
		}
		out.append("\n/**\n * {@code ").append(name).append("}").append(struct.union() ? " (union)" : "").append(": ").append(layout.size()).append(" bytes, aligned on ")
				.append(layout.align()).append(sType != null ? "; allocate sets its sType" : "").append(struct.returnedOnly() ? "; filled by Vulkan" : "")
				.append(".\n */\n");
		out.append("public final class ").append(name).append(" {\n");
		out.append("\t/** Size in bytes. */\n\tpublic static final long SIZE = ").append(layout.size()).append(";\n");
		out.append("\t/** Alignment in bytes. */\n\tpublic static final long ALIGN = ").append(layout.align()).append(";\n\n");
		out.append("\tprivate ").append(name).append("() {\n\t}\n\n");
		out.append("\t/** Allocate one, zeroed").append(sType != null ? ", its sType set" : "").append(". */\n");
		out.append("\tpublic static MemorySegment allocate(final SegmentAllocator allocator) {\n");
		out.append("\t\treturn ").append(name).append(".allocateArray(allocator, 1);\n\t}\n\n");
		out.append("\t/** Allocate {@code count} of them, zeroed").append(sType != null ? ", the sType of each set" : "").append(". */\n");
		out.append("\tpublic static MemorySegment allocateArray(final SegmentAllocator allocator, final int count) {\n");
		out.append("\t\tfinal MemorySegment array = allocator.allocate(").append(name).append(".SIZE * count, ").append(name).append(".ALIGN);\n");
		out.append("\t\tarray.fill((byte) 0);\n");
		if (sType != null) {
			out.append("\t\tfor (int i = 0; i < count; i++) {\n");
			out.append("\t\t\tarray.set(ValueLayout.JAVA_INT, ").append(name).append(".SIZE * i, Vk.").append(sType).append(");\n\t\t}\n");
		}
		out.append("\t\treturn array;\n\t}\n\n");
		out.append("\t/** Element {@code index} of an array. */\n");
		out.append("\tpublic static MemorySegment at(final MemorySegment array, final int index) {\n");
		out.append("\t\treturn array.asSlice(").append(name).append(".SIZE * index, ").append(name).append(".SIZE);\n\t}\n\n");
		out.append("\t/** The structure at an address Vulkan gave. */\n");
		out.append("\tpublic static MemorySegment of(final MemorySegment address) {\n");
		out.append("\t\treturn address.reinterpret(").append(name).append(".SIZE);\n\t}\n");
		out.append(body);
		out.append("}\n");
		return out.toString();
	}

	/** The C program that prints the layouts and constants as the compiler sees them, and what it must print. */
	private String emitCheck(final List<String> expected) throws IOException {
		final StringBuilder out = new StringBuilder();
		out.append("/* Generated by VkBindgen: the layouts and constants of the bindings as the C compiler sees them. */\n");
		out.append("#include <stddef.h>\n#include <stdio.h>\n#include <vulkan/vulkan.h>\n\nint main(void) {\n");
		out.append("\tprintf(\"H %d\\n\", (int) VK_HEADER_VERSION);\n");
		expected.add("H " + this.registry.headerVersion);
		for (final Struct struct : this.structs.values()) {
			final Layout layout = this.layouts.get(struct.name());
			out.append("\tprintf(\"S ").append(struct.name()).append(" %zu %zu\\n\", sizeof(").append(struct.name()).append("), _Alignof(").append(struct.name())
					.append("));\n");
			expected.add("S " + struct.name() + " " + layout.size() + " " + layout.align());
			for (int i = 0; i < struct.members().size(); i++) {
				final String member = struct.members().get(i).name();
				out.append("\tprintf(\"M ").append(struct.name()).append(".").append(member).append(" %zu\\n\", offsetof(").append(struct.name()).append(", ")
						.append(member).append("));\n");
				expected.add("M " + struct.name() + "." + member + " " + layout.offsets().get(i));
			}
		}
		for (final Constant constant : this.apiConstants) {
			if (constant.text() != null) {
				continue;
			}
			final boolean unsigned32 = constant.cType() == null || constant.cType().equals("uint32_t");
			out.append("\tprintf(\"C ").append(constant.name()).append(" %lld\\n\", (long long) (").append(constant.name()).append("));\n");
			expected.add("C " + constant.name() + " " + (unsigned32 ? constant.value() & 0xFFFF_FFFFL : constant.value()));
		}
		for (final Constant constant : this.extensionConstants) {
			if (constant.text() != null) {
				out.append("\tprintf(\"N ").append(constant.name()).append(" %s\\n\", ").append(constant.name()).append(");\n");
				expected.add("N " + constant.name() + " " + constant.text().replace("\"", ""));
			} else {
				out.append("\tprintf(\"C ").append(constant.name()).append(" %lld\\n\", (long long) (").append(constant.name()).append("));\n");
				expected.add("C " + constant.name() + " " + constant.value());
			}
		}
		for (final List<Constant> values : this.enumValues.values()) {
			for (final Constant constant : values) {
				out.append("\tprintf(\"C ").append(constant.name()).append(" %lld\\n\", (long long) (").append(constant.name()).append("));\n");
				expected.add("C " + constant.name() + " " + constant.value());
			}
		}
		out.append("\treturn 0;\n}\n");
		return out.toString();
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// The tool.
	// ----------------------------------------------------------------------------------------------------------------------

	/**
	 * Compile and run the C check, compare with what the generator computed.
	 * @return the differences, empty when none
	 */
	static List<String> crossCheck(final Output output, final Path work, final String cc, final Path include) throws IOException, InterruptedException {
		Files.createDirectories(work);
		final Path source = work.resolve("vk-layout-check.c");
		final Path binary = work.resolve("vk-layout-check");
		Files.writeString(source, output.checkProgram());
		final Process compile = new ProcessBuilder(cc, "-std=c11", "-Wall", "-I" + include, "-o", binary.toString(), source.toString()).redirectErrorStream(true)
				.start();
		final String compileLog = new String(compile.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		if (!compile.waitFor(120, TimeUnit.SECONDS) || compile.exitValue() != 0) {
			throw new IOException(cc + " failed on " + source + ":\n" + compileLog);
		}
		final Process run = new ProcessBuilder(binary.toString()).redirectErrorStream(true).start();
		final List<String> lines = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().toList();
		if (!run.waitFor(60, TimeUnit.SECONDS) || run.exitValue() != 0) {
			throw new IOException(binary + " failed");
		}
		final List<String> differences = new ArrayList<>();
		final int count = Math.max(lines.size(), output.expectedCheck().size());
		for (int i = 0; i < count; i++) {
			final String actual = i < lines.size() ? lines.get(i) : "(nothing)";
			final String wanted = i < output.expectedCheck().size() ? output.expectedCheck().get(i) : "(nothing)";
			if (!actual.equals(wanted)) {
				differences.add("computed '" + wanted + "', the compiler says '" + actual + "'");
			}
		}
		return differences;
	}

	/**
	 * Regenerate the bindings: {@code --registry vk.xml --subset tools/vk-subset.txt --out DIR --work DIR [--cc cc]
	 * [--include /usr/include]}. Stops on the first difference with the C compiler, before writing anything.
	 * @param args the options
	 * @throws Exception on any failure
	 */
	public static void main(final String[] args) throws Exception {
		final Map<String, String> options = new LinkedHashMap<>();
		options.put("--cc", "cc");
		options.put("--include", "/usr/include");
		for (int i = 0; i + 1 < args.length; i += 2) {
			options.put(args[i], args[i + 1]);
		}
		for (final String required : List.of("--registry", "--subset", "--out", "--work")) {
			if (!options.containsKey(required)) {
				System.err.println("VkBindgen: missing " + required + " (--registry vk.xml --subset vk-subset.txt --out DIR --work DIR [--cc cc] [--include DIR])");
				System.exit(2);
			}
		}
		final VkRegistry registry = VkRegistry.read(Path.of(options.get("--registry")));
		final Output output = VkBindgen.generate(registry, Files.readAllBytes(Path.of(options.get("--subset"))));
		final List<String> differences = VkBindgen.crossCheck(output, Path.of(options.get("--work")), options.get("--cc"), Path.of(options.get("--include")));
		if (!differences.isEmpty()) {
			System.err.println("VkBindgen: " + differences.size() + " differences with the C compiler, nothing written:");
			differences.stream().limit(40).forEach(line -> System.err.println("  " + line));
			System.exit(1);
		}
		final Path out = Path.of(options.get("--out"));
		Files.createDirectories(out);
		try (Stream<Path> files = Files.list(out)) {
			for (final Path file : files.toList()) {
				if (file.toString().endsWith(".java") && !output.files().containsKey(file.getFileName().toString())) {
					Files.delete(file);
				}
			}
		}
		long lines = 0;
		int written = 0;
		for (final Map.Entry<String, String> file : output.files().entrySet()) {
			final Path path = out.resolve(file.getKey());
			lines += file.getValue().lines().count();
			if (!Files.exists(path) || !Files.readString(path).equals(file.getValue())) {
				Files.writeString(path, file.getValue());
				written++;
			}
		}
		final long members = output.expectedCheck().stream().filter(line -> line.startsWith("M ")).count();
		final long structures = output.expectedCheck().stream().filter(line -> line.startsWith("S ")).count();
		final long constants = output.expectedCheck().stream().filter(line -> line.startsWith("C ") || line.startsWith("N ")).count();
		System.out.println("VkBindgen " + VkBindgen.VERSION + ": vk.xml " + registry.version + "." + registry.headerVersion + ", " + structures + " structures, "
				+ members + " members, " + constants + " constants checked against " + options.get("--cc") + "; " + output.files().size() + " files, " + lines
				+ " lines, " + written + " written");
	}
}
