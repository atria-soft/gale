package org.atriasoft.gale.render.shader;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Small helpers on GLSL source text shared by the build and the lint. */
public final class ShaderSources {
	/** The version a native shader declares. */
	public static final int NATIVE_VERSION = 450;

	private ShaderSources() {
	}

	/**
	 * The GLSL version a source declares on its {@code #version} line (comments and blank lines may come before it).
	 *
	 * @param source the shader text
	 * @return the version number, 0 when the first code line is not a {@code #version} line
	 */
	public static int versionOf(final String source) {
		int position = 0;
		final int length = source.length();
		while (position < length) {
			final char c = source.charAt(position);
			if (Character.isWhitespace(c)) {
				position++;
			} else if (source.startsWith("//", position)) {
				final int end = source.indexOf('\n', position);
				position = end < 0 ? length : end + 1;
			} else if (source.startsWith("/*", position)) {
				final int end = source.indexOf("*/", position + 2);
				position = end < 0 ? length : end + 2;
			} else {
				break;
			}
		}
		if (!source.startsWith("#version", position)) {
			return 0;
		}
		int cursor = position + "#version".length();
		while (cursor < length && (source.charAt(cursor) == ' ' || source.charAt(cursor) == '\t')) {
			cursor++;
		}
		int end = cursor;
		while (end < length && Character.isDigit(source.charAt(end))) {
			end++;
		}
		return end == cursor ? 0 : Integer.parseInt(source.substring(cursor, end));
	}

	/**
	 * Tell if a source is a native shader.
	 * @param source the shader text
	 * @return true when it starts with {@code #version 450}
	 */
	public static boolean isNative(final String source) {
		return versionOf(source) == NATIVE_VERSION;
	}

	/**
	 * A SHA-256 of a text, as written in the reflection files.
	 * @param text the text
	 * @return {@code sha256:} and 64 hexadecimal digits
	 */
	public static String hash(final String text) {
		try {
			return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
