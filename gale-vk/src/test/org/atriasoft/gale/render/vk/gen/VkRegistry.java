package org.atriasoft.gale.render.vk.gen;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * What VkBindgen needs of the Vulkan registry ({@code vk.xml}), read by the DOM of the JDK: its mixed content
 * ({@code const <type>char</type>* <name>pName</name>}) does not suit jackson (RENDER_VULKAN.md section 1.2, V1). Only the
 * {@code vulkan} API is kept: an element whose {@code api} attribute does not name it (Vulkan SC) is skipped.
 */
final class VkRegistry {
	/** A member of a structure or a parameter of a command, as written in C. */
	record Field(String name, String type, int pointers, List<String> dims, String structureType, String bitfield) {
		/** @return whether the field is an array of fixed size (dims holds a literal or the name of an API constant each) */
		boolean isArray() {
			return !this.dims.isEmpty();
		}
	}

	/** A structure or a union. */
	record Struct(String name, boolean union, boolean returnedOnly, List<Field> members) {
	}

	/** A command. */
	record Command(String name, String returnType, List<Field> params) {
	}

	/** An enumeration of values ({@code type="enum"}) or of bits ({@code type="bitmask"}), and its width in bits. */
	record EnumGroup(String name, boolean bitmask, int bitwidth) {
	}

	/**
	 * A constant: a value of an enumeration (group), an API constant (group {@link #API_CONSTANTS}) or the name or version of
	 * an extension (group null).
	 * @param name its C name
	 * @param group the enumeration it belongs to
	 * @param value its value when it is an integer
	 * @param text its value as written when it is a string or a float, else null
	 * @param cType the C type of an API constant (uint32_t, uint64_t, float), else null
	 * @param source "core" for the API versions, else the name of the extension that adds it
	 * @param alias the constant it is an alias of, else null
	 */
	record Constant(String name, String group, long value, String text, String cType, String source, String alias) {
	}

	/** An extension: its number and whether it is an instance or a device one. */
	record Extension(String name, int number, String type) {
	}

	/** The group of the API constants (array sizes, VK_TRUE, VK_WHOLE_SIZE). */
	static final String API_CONSTANTS = "API Constants";
	/** Source of a constant or a command of the API versions. */
	static final String CORE = "core";
	private static final Pattern DIM = Pattern.compile("\\[([^\\]]+)\\]");
	private static final Pattern BITFIELD = Pattern.compile(":\\s*(\\d+)");
	private static final Pattern COMPLETE = Pattern.compile("VK_MAKE_API_VERSION\\s*\\(\\s*0\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*VK_HEADER_VERSION\\s*\\)");

	/** Category of each type (struct, union, handle, enum, bitmask, basetype, funcpointer, define, include), by name. */
	final Map<String, String> categories = new HashMap<>();
	/** Type aliases: alias to aliased. */
	final Map<String, String> typeAliases = new HashMap<>();
	/** Handles: name to whether they are dispatchable (a pointer) or not (a 64-bit integer). */
	final Map<String, Boolean> handles = new HashMap<>();
	/** Base types: name to the C type it is a typedef of (VkBool32 to uint32_t). */
	final Map<String, String> baseTypes = new HashMap<>();
	/** Bitmask types: name to its integer type (VkFlags or VkFlags64). */
	final Map<String, String> bitmaskTypes = new HashMap<>();
	/** Bitmask types: name to the enumeration of its bits (VkImageUsageFlags to VkImageUsageFlagBits), when there is one. */
	final Map<String, String> bitmaskBits = new HashMap<>();
	/** Structures and unions, by name. */
	final Map<String, Struct> structs = new LinkedHashMap<>();
	/** Commands, by name. */
	final Map<String, Command> commands = new LinkedHashMap<>();
	/** Command aliases: alias to aliased. */
	final Map<String, String> commandAliases = new HashMap<>();
	/** Enumerations, by name. */
	final Map<String, EnumGroup> enumGroups = new LinkedHashMap<>();
	/** Every constant, by name, in the order of the registry. */
	final Map<String, Constant> constants = new LinkedHashMap<>();
	/** The API version ("1.0" to "1.4") or the extension that requires each command. */
	final Map<String, String> commandSources = new HashMap<>();
	/** Extensions, by name. */
	final Map<String, Extension> extensions = new HashMap<>();
	/** The constants an API version ("core") or an extension requires by name only (the API constants), and who does. */
	final Map<String, Set<String>> constantUsers = new HashMap<>();
	/** VK_HEADER_VERSION. */
	int headerVersion = -1;
	/** Version of the registry, from VK_HEADER_VERSION_COMPLETE ("1.4.363"). */
	String version;

	private VkRegistry() {
	}

	/**
	 * Read a registry.
	 * @param file path of vk.xml
	 * @return the registry
	 * @throws IOException when the file cannot be read or parsed
	 */
	static VkRegistry read(final Path file) throws IOException {
		final Document document;
		try (InputStream input = Files.newInputStream(file)) {
			final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setExpandEntityReferences(false);
			final DocumentBuilder builder = factory.newDocumentBuilder();
			document = builder.parse(input);
		} catch (final ParserConfigurationException | SAXException e) {
			throw new IOException(file + ": " + e.getMessage(), e);
		}
		final VkRegistry registry = new VkRegistry();
		final Element root = document.getDocumentElement();
		for (final Element child : VkRegistry.children(root, null)) {
			switch (child.getTagName()) {
				case "types" -> registry.readTypes(child);
				case "enums" -> registry.readEnums(child);
				case "commands" -> registry.readCommands(child);
				case "feature" -> registry.readFeature(child);
				case "extensions" -> registry.readExtensions(child);
				default -> {
				}
			}
		}
		if (registry.headerVersion < 0 || registry.version == null) {
			throw new IOException(file + ": no VK_HEADER_VERSION or VK_HEADER_VERSION_COMPLETE for the vulkan API");
		}
		return registry;
	}

	/**
	 * Whether an element belongs to the vulkan API: no api attribute, or one that lists it.
	 * @param element the element
	 * @return true when it does
	 */
	static boolean isVulkan(final Element element) {
		final String api = element.getAttribute("api");
		if (api.isEmpty()) {
			return true;
		}
		for (final String one : api.split(",")) {
			if (one.trim().equals("vulkan")) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Follow the aliases of a type.
	 * @param type a type name
	 * @return the aliased type, or the type itself
	 */
	String resolveType(final String type) {
		String current = type;
		while (this.typeAliases.containsKey(current)) {
			current = this.typeAliases.get(current);
		}
		return current;
	}

	/**
	 * Follow the aliases of a command.
	 * @param command a command name
	 * @return the aliased command, or the command itself
	 */
	String resolveCommand(final String command) {
		String current = command;
		while (this.commandAliases.containsKey(current)) {
			current = this.commandAliases.get(current);
		}
		return current;
	}

	private void readTypes(final Element types) throws IOException {
		for (final Element type : VkRegistry.children(types, "type")) {
			if (!VkRegistry.isVulkan(type)) {
				continue;
			}
			final String category = type.getAttribute("category");
			final String name = VkRegistry.typeName(type);
			if (name == null) {
				continue;
			}
			if (type.hasAttribute("alias")) {
				this.typeAliases.put(name, type.getAttribute("alias"));
				this.categories.putIfAbsent(name, category);
				continue;
			}
			if (this.categories.containsKey(name) && !category.isEmpty()) {
				continue;
			}
			this.categories.put(name, category);
			switch (category) {
				case "struct", "union" -> this.structs.put(name, new Struct(name, category.equals("union"), "true".equals(type.getAttribute("returnedonly")),
						this.readFields(type, "member")));
				case "handle" -> this.handles.put(name, type.getTextContent().contains("VK_DEFINE_HANDLE"));
				case "basetype" -> {
					final String base = VkRegistry.childText(type, "type");
					if (base != null && !type.getTextContent().contains("*")) {
						this.baseTypes.put(name, base);
					}
				}
				case "bitmask" -> {
					this.bitmaskTypes.put(name, VkRegistry.childText(type, "type"));
					final String bits = type.hasAttribute("bitvalues") ? type.getAttribute("bitvalues") : type.getAttribute("requires");
					if (!bits.isEmpty()) {
						this.bitmaskBits.put(name, bits);
					}
				}
				case "define" -> this.readDefine(name, type.getTextContent());
				default -> {
				}
			}
		}
	}

	private void readDefine(final String name, final String text) throws IOException {
		if (name.equals("VK_HEADER_VERSION")) {
			final String value = text.substring(text.indexOf("VK_HEADER_VERSION") + "VK_HEADER_VERSION".length()).trim();
			try {
				this.headerVersion = Integer.parseInt(value);
			} catch (final NumberFormatException e) {
				throw new IOException("VK_HEADER_VERSION is not a number: " + value, e);
			}
		} else if (name.equals("VK_HEADER_VERSION_COMPLETE")) {
			final Matcher matcher = VkRegistry.COMPLETE.matcher(text);
			if (!matcher.find()) {
				throw new IOException("VK_HEADER_VERSION_COMPLETE is not understood: " + text);
			}
			this.version = matcher.group(1) + "." + matcher.group(2);
		}
	}

	private void readEnums(final Element enums) throws IOException {
		final String group = enums.getAttribute("name");
		final String type = enums.getAttribute("type");
		if (type.equals("enum") || type.equals("bitmask")) {
			final int bitwidth = enums.hasAttribute("bitwidth") ? Integer.parseInt(enums.getAttribute("bitwidth")) : 32;
			this.enumGroups.put(group, new EnumGroup(group, type.equals("bitmask"), bitwidth));
		}
		for (final Element value : VkRegistry.children(enums, "enum")) {
			if (!VkRegistry.isVulkan(value)) {
				continue;
			}
			this.addConstant(value, group, VkRegistry.CORE, 0);
		}
	}

	private void readCommands(final Element commands) throws IOException {
		for (final Element command : VkRegistry.children(commands, "command")) {
			if (!VkRegistry.isVulkan(command)) {
				continue;
			}
			if (command.hasAttribute("alias")) {
				this.commandAliases.put(command.getAttribute("name"), command.getAttribute("alias"));
				continue;
			}
			final Element proto = VkRegistry.children(command, "proto").get(0);
			final String name = VkRegistry.childText(proto, "name");
			if (this.commands.containsKey(name)) {
				continue;
			}
			final String returnType = VkRegistry.childText(proto, "type");
			final String pointer = proto.getTextContent().contains("*") ? "*" : "";
			this.commands.put(name, new Command(name, returnType + pointer, this.readFields(command, "param")));
		}
	}

	private void readFeature(final Element feature) throws IOException {
		if (!VkRegistry.isVulkan(feature)) {
			return;
		}
		final String number = feature.getAttribute("number");
		for (final Element require : VkRegistry.children(feature, "require")) {
			if (!VkRegistry.isVulkan(require)) {
				continue;
			}
			for (final Element item : VkRegistry.children(require, null)) {
				if (!VkRegistry.isVulkan(item)) {
					continue;
				}
				if (item.getTagName().equals("command")) {
					this.commandSources.putIfAbsent(item.getAttribute("name"), number);
				} else if (item.getTagName().equals("enum") && item.hasAttribute("extends")) {
					this.addConstant(item, item.getAttribute("extends"), VkRegistry.CORE, 0);
				} else if (item.getTagName().equals("enum")) {
					this.constantUsers.computeIfAbsent(item.getAttribute("name"), key -> new HashSet<>()).add(VkRegistry.CORE);
				}
			}
		}
	}

	private void readExtensions(final Element extensions) throws IOException {
		for (final Element extension : VkRegistry.children(extensions, "extension")) {
			final String supported = extension.getAttribute("supported");
			boolean vulkan = false;
			for (final String one : supported.split(",")) {
				vulkan |= one.trim().equals("vulkan");
			}
			if (!vulkan) {
				continue;
			}
			final String name = extension.getAttribute("name");
			final int number = Integer.parseInt(extension.getAttribute("number"));
			this.extensions.put(name, new Extension(name, number, extension.getAttribute("type")));
			for (final Element require : VkRegistry.children(extension, "require")) {
				if (!VkRegistry.isVulkan(require)) {
					continue;
				}
				for (final Element item : VkRegistry.children(require, null)) {
					if (!VkRegistry.isVulkan(item)) {
						continue;
					}
					if (item.getTagName().equals("command")) {
						this.commandSources.putIfAbsent(item.getAttribute("name"), name);
					} else if (item.getTagName().equals("enum")) {
						if (item.hasAttribute("extends")) {
							this.addConstant(item, item.getAttribute("extends"), name, number);
						} else if (item.hasAttribute("value") || item.hasAttribute("alias")) {
							this.addConstant(item, null, name, number);
						} else {
							this.constantUsers.computeIfAbsent(item.getAttribute("name"), key -> new HashSet<>()).add(name);
						}
					}
				}
			}
		}
	}

	/**
	 * Record a constant from an {@code <enum>} element: value, bitpos, offset (+ extnumber, dir), string or alias.
	 */
	private void addConstant(final Element element, final String group, final String source, final int extensionNumber) throws IOException {
		final String name = element.getAttribute("name");
		final Constant constant;
		if (element.hasAttribute("alias")) {
			constant = new Constant(name, group, 0, null, null, source, element.getAttribute("alias"));
		} else if (element.hasAttribute("bitpos")) {
			constant = new Constant(name, group, 1L << Integer.parseInt(element.getAttribute("bitpos")), null, null, source, null);
		} else if (element.hasAttribute("offset")) {
			final int number = element.hasAttribute("extnumber") ? Integer.parseInt(element.getAttribute("extnumber")) : extensionNumber;
			final long magnitude = 1_000_000_000L + (number - 1L) * 1000L + Long.parseLong(element.getAttribute("offset"));
			constant = new Constant(name, group, "-".equals(element.getAttribute("dir")) ? -magnitude : magnitude, null, null, source, null);
		} else if (element.hasAttribute("value")) {
			final String text = element.getAttribute("value");
			final String cType = element.hasAttribute("type") ? element.getAttribute("type") : null;
			final Long parsed = VkRegistry.parseInteger(text);
			constant = new Constant(name, group, parsed == null ? 0 : parsed, parsed == null ? text : null, cType, source, null);
		} else {
			return;
		}
		final Constant known = this.constants.get(name);
		if (known == null) {
			this.constants.put(name, constant);
		} else if (known.alias() == null && constant.alias() == null && (known.value() != constant.value() || !Objects.equals(known.text(), constant.text()))) {
			throw new IOException("constant " + name + " has two values: " + known + " and " + constant);
		}
	}

	/**
	 * Parse the integer of a value attribute: decimal, hexadecimal, {@code (~0U)}, {@code (~0ULL)}, {@code (~1U)}, a suffix
	 * U or ULL; null when it is not an integer (a string, a float).
	 */
	static Long parseInteger(final String text) {
		String value = text.trim();
		if (value.contains("\"") || value.contains(".")) {
			return null;
		}
		if (value.startsWith("(") && value.endsWith(")")) {
			value = value.substring(1, value.length() - 1).trim();
		}
		boolean not = false;
		if (value.startsWith("~")) {
			not = true;
			value = value.substring(1);
		}
		while (value.endsWith("U") || value.endsWith("L") || value.endsWith("u") || value.endsWith("l")) {
			value = value.substring(0, value.length() - 1);
		}
		final boolean unsigned32 = text.endsWith("U)") || text.endsWith("U");
		final long parsed;
		try {
			if (value.startsWith("0x") || value.startsWith("0X")) {
				parsed = Long.parseUnsignedLong(value.substring(2), 16);
			} else {
				parsed = Long.parseLong(value);
			}
		} catch (final NumberFormatException e) {
			return null;
		}
		if (!not) {
			return parsed;
		}
		return unsigned32 ? ~parsed & 0xFFFF_FFFFL : ~parsed;
	}

	/**
	 * Read the members of a structure or the parameters of a command.
	 */
	private List<Field> readFields(final Element owner, final String tag) throws IOException {
		final List<Field> fields = new ArrayList<>();
		for (final Element field : VkRegistry.children(owner, tag)) {
			if (!VkRegistry.isVulkan(field)) {
				continue;
			}
			String type = null;
			String name = null;
			int pointers = 0;
			final StringBuilder suffix = new StringBuilder();
			final NodeList nodes = field.getChildNodes();
			for (int i = 0; i < nodes.getLength(); i++) {
				final Node node = nodes.item(i);
				if (node.getNodeType() == Node.ELEMENT_NODE) {
					final Element element = (Element) node;
					switch (element.getTagName()) {
						case "type" -> type = element.getTextContent().trim();
						case "name" -> name = element.getTextContent().trim();
						case "enum" -> suffix.append(element.getTextContent().trim());
						default -> {
						}
					}
				} else if (node.getNodeType() == Node.TEXT_NODE) {
					final String text = node.getNodeValue();
					if (name == null) {
						if (type != null) {
							pointers += text.chars().filter(c -> c == '*').count();
						}
					} else {
						suffix.append(text.trim());
					}
				}
			}
			if (type == null || name == null) {
				throw new IOException("a " + tag + " of " + owner.getAttribute("name") + " has no type or no name: " + field.getTextContent());
			}
			final List<String> dims = new ArrayList<>();
			final Matcher dim = VkRegistry.DIM.matcher(suffix);
			while (dim.find()) {
				dims.add(dim.group(1).trim());
			}
			final Matcher bits = VkRegistry.BITFIELD.matcher(suffix);
			final String bitfield = bits.find() ? bits.group(1) : null;
			final String structureType = field.hasAttribute("values") && name.equals("sType") ? field.getAttribute("values") : null;
			fields.add(new Field(name, type, pointers, List.copyOf(dims), structureType, bitfield));
		}
		return List.copyOf(fields);
	}

	private static String typeName(final Element type) {
		if (type.hasAttribute("name")) {
			return type.getAttribute("name");
		}
		final String name = VkRegistry.childText(type, "name");
		if (name != null) {
			return name;
		}
		for (final Element proto : VkRegistry.children(type, "proto")) {
			return VkRegistry.childText(proto, "name");
		}
		return null;
	}

	private static String childText(final Element element, final String tag) {
		final List<Element> found = VkRegistry.children(element, tag);
		return found.isEmpty() ? null : found.get(0).getTextContent().trim();
	}

	/**
	 * The child elements of an element.
	 * @param element the parent
	 * @param tag the tag wanted, null for all
	 * @return the children, in order
	 */
	static List<Element> children(final Element element, final String tag) {
		final List<Element> out = new ArrayList<>();
		final NodeList nodes = element.getChildNodes();
		for (int i = 0; i < nodes.getLength(); i++) {
			final Node node = nodes.item(i);
			if (node.getNodeType() == Node.ELEMENT_NODE && (tag == null || ((Element) node).getTagName().equals(tag))) {
				out.add((Element) node);
			}
		}
		return out;
	}
}
