package org.atriasoft.gale.render.gl.gen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What GlBindgen needs of {@code GL/glcorearb.h} (SDL_S5.md section 3.2): the prototypes ({@code GLAPI ... APIENTRY name (...);},
 * one per line), the numeric constants ({@code #define GL_NAME value}) and the block each one is declared in
 * ({@code #ifndef GL_VERSION_4_5} or {@code #ifndef GL_KHR_debug}, closed by an {@code #endif} comment that names the block).
 * The header is the one Khronos generates from its registry (MIT licence); it has no version number, so the bindings keep a digest of the
 * bytes read. Test sources only, JDK only, like the reader of vk.xml.
 */
final class GlHeader {
	/** One parameter, its type as the header spells it (for the C check) and its name. */
	record Param(String type, String name) {
	}

	/** One prototype; {@code block} is the name of the version or extension block that declares it. */
	record Prototype(String name, String returnType, List<Param> params, String block) {
	}

	/** One numeric constant: the text of its value and the value as an unsigned 64-bit number. */
	record Constant(String name, String text, long value, String block) {
	}

	private static final Pattern PROTOTYPE = Pattern.compile("^GLAPI\\s+(.*?)\\s*APIENTRY\\s+(\\w+)\\s+\\((.*)\\);\\s*$");
	private static final Pattern CONSTANT = Pattern.compile("^#define\\s+(GL_\\w+)\\s+(0[xX][0-9A-Fa-f]+|[0-9]+)([uU]?[lL]{0,2})\\s*(?:/\\*.*\\*/)?\\s*$");
	private static final Pattern BLOCK_START = Pattern.compile("^#ifndef\\s+(GL_\\w+)\\s*$");
	private static final Pattern BLOCK_DEFINE = Pattern.compile("^#define\\s+(GL_\\w+)\\s+1\\s*$");
	private static final Pattern BLOCK_END = Pattern.compile("^#endif\\s*/\\*\\s*(GL_\\w+)\\s*\\*/\\s*$");
	private static final Pattern VERSION_BLOCK = Pattern.compile("GL_VERSION_(\\d+)_(\\d+)");
	private static final Pattern PARAM = Pattern.compile("^(.*?[\\s*])(\\w+)$");

	final String digest;
	final Map<String, Prototype> prototypes = new TreeMap<>();
	final Map<String, Constant> constants = new TreeMap<>();
	/** The blocks of the header that are not a core version: the extensions it declares. */
	final Set<String> extensions = new TreeSet<>();

	private GlHeader(final String digest) {
		this.digest = digest;
	}

	/**
	 * Read a header.
	 * @param path glcorearb.h
	 * @return what it declares
	 * @throws IOException when it cannot be read or a line is not understood
	 */
	static GlHeader read(final Path path) throws IOException {
		return GlHeader.parse(Files.readAllBytes(path));
	}

	/**
	 * Parse the bytes of a header.
	 * @param bytes the file
	 * @return what it declares
	 * @throws IOException when a prototype or a constant of a line it recognizes cannot be read
	 */
	static GlHeader parse(final byte[] bytes) throws IOException {
		final GlHeader header = new GlHeader(GlHeader.digestOf(bytes));
		final List<String> lines = new String(bytes, StandardCharsets.UTF_8).lines().toList();
		String block = null;
		for (int i = 0; i < lines.size(); i++) {
			final String line = lines.get(i);
			if (block == null) {
				final Matcher start = GlHeader.BLOCK_START.matcher(line);
				if (start.matches() && i + 1 < lines.size()) {
					final Matcher define = GlHeader.BLOCK_DEFINE.matcher(lines.get(i + 1));
					if (define.matches() && define.group(1).equals(start.group(1))) {
						block = start.group(1);
						if (!GlHeader.VERSION_BLOCK.matcher(block).matches()) {
							header.extensions.add(block);
						}
						i++;
					}
				}
				continue;
			}
			final Matcher end = GlHeader.BLOCK_END.matcher(line);
			if (end.matches() && end.group(1).equals(block)) {
				block = null;
				continue;
			}
			final Matcher constant = GlHeader.CONSTANT.matcher(line);
			if (constant.matches()) {
				header.addConstant(constant.group(1), constant.group(2) + constant.group(3), GlHeader.parseValue(constant.group(1), constant.group(2)), block, i + 1);
				continue;
			}
			final Matcher prototype = GlHeader.PROTOTYPE.matcher(line);
			if (prototype.matches()) {
				final Prototype read = new Prototype(prototype.group(2), prototype.group(1).trim(), GlHeader.params(prototype.group(2), prototype.group(3)), block);
				if (header.prototypes.put(read.name(), read) != null) {
					throw new IOException("glcorearb.h:" + (i + 1) + ": " + read.name() + " is declared twice");
				}
			}
		}
		return header;
	}

	/**
	 * Digest of the bytes of the header, kept in the generated bindings.
	 * @param bytes the file
	 * @return 16 hexadecimal digits
	 */
	static String digestOf(final byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 16);
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * The version of a core block.
	 * @param block the name of a block
	 * @return major * 10 + minor ({@code GL_VERSION_4_5} gives 45), or 0 when the block is an extension
	 */
	static int versionOf(final String block) {
		final Matcher matcher = GlHeader.VERSION_BLOCK.matcher(block);
		return matcher.matches() ? Integer.parseInt(matcher.group(1)) * 10 + Integer.parseInt(matcher.group(2)) : 0;
	}

	private void addConstant(final String name, final String text, final long value, final String block, final int line) throws IOException {
		final Constant known = this.constants.get(name);
		if (known != null) {
			if (known.value() != value) {
				throw new IOException("glcorearb.h:" + line + ": " + name + " is " + value + " here and " + known.value() + " in " + known.block());
			}
			return;
		}
		this.constants.put(name, new Constant(name, text, value, block));
	}

	private static long parseValue(final String name, final String digits) throws IOException {
		try {
			return digits.startsWith("0x") || digits.startsWith("0X") ? Long.parseUnsignedLong(digits.substring(2), 16) : Long.parseUnsignedLong(digits);
		} catch (final NumberFormatException e) {
			throw new IOException(name + " = " + digits + " does not fit in 64 bits", e);
		}
	}

	/**
	 * The parameters of a prototype: {@code (void)} is none, the name is the last word of each, the type what comes before.
	 * @param function the name of the function, for the messages
	 * @param text what is between the parentheses
	 * @return the parameters
	 * @throws IOException on a parameter that is not understood (an array, a function pointer, no name)
	 */
	private static List<Param> params(final String function, final String text) throws IOException {
		final List<Param> result = new ArrayList<>();
		if (text.trim().equals("void") || text.isBlank()) {
			return result;
		}
		for (final String raw : text.split(",")) {
			final String param = raw.trim();
			final Matcher matcher = GlHeader.PARAM.matcher(param);
			if (param.contains("[") || param.contains("(") || !matcher.matches() || matcher.group(1).isBlank()) {
				throw new IOException(function + ": cannot read the parameter '" + param + "'");
			}
			result.add(new Param(matcher.group(1).trim().replaceAll("\\s+", " "), matcher.group(2)));
		}
		return result;
	}
}
