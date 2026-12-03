package org.atriasoft.gale.render.shader;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.backend3d.OpenGL.ShaderType;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.resource.ShaderText;

/**
 * Include mechanism for the GLSL sources (gale's shader loader has none).
 * <p>
 * A line {@code #include "gale:view_scene.glsl"} of a shader is replaced by the text of the file
 * {@code Uri("DATA", "view_scene.glsl", "gale")}, before the shader is compiled. A name without {@code lib:}
 * ({@code #include "shadow/csm.glsl"}) is read in the library of the file that includes it: for the shader itself
 * the default library a caller names, else the library of the shader's own Uri; for an included file the library
 * it was read from (so {@code gale:a.glsl} that includes {@code "b.glsl"} gets {@code gale:b.glsl}). The included
 * text goes where the directive stood, so a {@code #version} line stays first, between {@code #line 1} and
 * {@code #line N+1} directives so that a compile error points at the real line of the real source. The directives
 * carry no file name ({@code #line 1 "file"} needs {@code GL_GOOGLE_cpp_style_line_directive}, which the drivers
 * of the legacy GL path do not all have, and the text must be the same for the build and for the loader). Nothing is written to disk: {@link #assemble(Uri)} gives the assembled text (cached per source Uri
 * and default library until {@link #invalidate()}), {@link #shader(Uri, ShaderType)} a {@link ShaderText} that
 * assembles again at each reload of the resource (live edits of the shader or of an included file show up) and
 * {@link #program(Uri, Uri)} the program. {@link #expand} is the pure part, also used by the build tool of the
 * native shaders ({@code ShaderBuild}).
 * <p>
 * Directive: {@code #include} (after blanks) followed by blanks and a quoted name; only the first quoted token
 * counts, whatever follows is ignored. A line inside a block comment is never a directive.
 */
public final class ShaderIncludes {
	private static final String INCLUDE = "#include";
	private static final int MAX_DEPTH = 8;
	private static final Pattern LIBRARY_NAME = Pattern.compile("^([A-Za-z0-9_]+):(.+)$");
	private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();

	private ShaderIncludes() {
	}

	/**
	 * Replace the {@code #include "name"} lines of {@code source}, recursively.
	 *
	 * @param source the shader text
	 * @param resolver gives the text of an included file by its name as written in the directive, {@code null}
	 *        when it does not exist
	 * @return the text without any directive
	 * @throws IllegalArgumentException on a directive that is malformed, a file not found, or a cycle
	 */
	public static String expand(final String source, final Function<String, String> resolver) {
		return expand(source, null, resolver, new ArrayList<>());
	}

	/**
	 * Replace the {@code #include "name"} lines of {@code source}, recursively, qualifying each name without
	 * {@code lib:} with the library of the file that holds the directive.
	 *
	 * @param source the shader text
	 * @param library the library {@code source} belongs to, {@code null} when unknown (the names are then given to
	 *        the resolver as written, as long as no included file names a library)
	 * @param resolver gives the text of an included file by its name, {@code lib:path} when the library is known
	 *        (written in the directive or inherited), as written otherwise; {@code null} when it does not exist
	 * @return the text without any directive
	 * @throws IllegalArgumentException on a directive that is malformed, a file not found, or a cycle
	 */
	public static String expand(final String source, final String library, final Function<String, String> resolver) {
		return expand(source, library, resolver, new ArrayList<>());
	}

	private static String expand(final String source, final String library, final Function<String, String> resolver,
			final List<String> stack) {
		if (!source.contains(INCLUDE)) {
			return source;
		}
		final List<String> out = new ArrayList<>();
		final String[] lines = source.split("\n", -1);
		boolean inComment = false;
		for (int index = 0; index < lines.length; index++) {
			final String line = lines[index];
			final boolean startsInComment = inComment;
			inComment = endsInComment(line, inComment);
			final String written = startsInComment ? null : includeName(line);
			if (written == null) {
				out.add(line);
				continue;
			}
			final String[] parts = splitName(written, library);
			final String name = parts[0] == null ? parts[1] : parts[0] + ":" + parts[1];
			if (stack.contains(name) || stack.size() >= MAX_DEPTH) {
				throw new IllegalArgumentException("include cycle or too deep: " + stack + " -> " + name);
			}
			final String text = resolver.apply(name);
			if (text == null) {
				throw new IllegalArgumentException("include not found: " + name);
			}
			stack.add(name);
			String expanded = expand(text, parts[0], resolver, stack);
			stack.remove(stack.size() - 1);
			if (expanded.endsWith("\n")) {
				expanded = expanded.substring(0, expanded.length() - 1);
			}
			out.add("#line 1");
			out.add(expanded);
			out.add("#line " + (index + 2));
		}
		return String.join("\n", out);
	}

	/**
	 * The name of the include directive that {@code line} holds, {@code null} when it is not one.
	 *
	 * @throws IllegalArgumentException when it is one but has no quoted name
	 */
	private static String includeName(final String line) {
		final String trimmed = line.strip();
		if (!trimmed.startsWith(INCLUDE)) {
			return null;
		}
		final String rest = trimmed.substring(INCLUDE.length());
		if (!rest.isEmpty() && !Character.isWhitespace(rest.charAt(0))) {
			return null; // another word, such as #includes
		}
		final String argument = rest.strip();
		if (argument.isEmpty() || argument.charAt(0) != '"') {
			throw new IllegalArgumentException("malformed include: " + trimmed);
		}
		final int close = argument.indexOf('"', 1);
		if (close < 0) {
			throw new IllegalArgumentException("malformed include: " + trimmed);
		}
		final String name = argument.substring(1, close);
		if (name.isEmpty()) {
			throw new IllegalArgumentException("malformed include: " + trimmed);
		}
		return name;
	}

	/** Whether a block comment is still open at the end of {@code line}, which starts in the state given. */
	private static boolean endsInComment(final String line, final boolean startsInComment) {
		boolean inComment = startsInComment;
		int position = 0;
		while (position < line.length()) {
			if (inComment) {
				final int end = line.indexOf("*/", position);
				if (end < 0) {
					return true;
				}
				inComment = false;
				position = end + 2;
			} else {
				final int block = line.indexOf("/*", position);
				final int lineComment = line.indexOf("//", position);
				if (block < 0 || (lineComment >= 0 && lineComment < block)) {
					return false;
				}
				inComment = true;
				position = block + 2;
			}
		}
		return inComment;
	}

	/**
	 * Split the name of an include directive into its library and its path.
	 *
	 * @param name the name as written: {@code "gale:view_scene.glsl"} or {@code "shadow/csm.glsl"}
	 * @param defaultLibrary the library of a name without {@code lib:}, {@code null} for none
	 * @return {library, path}; library is {@code null} when the name has none and there is no default
	 */
	public static String[] splitName(final String name, final String defaultLibrary) {
		final Matcher matcher = LIBRARY_NAME.matcher(name);
		if (matcher.matches()) {
			return new String[] { matcher.group(1).toLowerCase(), matcher.group(2) };
		}
		return new String[] { defaultLibrary, name };
	}

	/**
	 * The resolver of {@link #expand}: the include names are read as {@code Uri("DATA", path, lib)}.
	 *
	 * @param defaultLibrary the library of a name without {@code lib:}, {@code null} for none (the application)
	 * @return a resolver
	 */
	public static Function<String, String> uriResolver(final String defaultLibrary) {
		return name -> {
			final String[] parts = splitName(name, defaultLibrary);
			return Uri.getAllDataString(new Uri("DATA", parts[1], parts[0]));
		};
	}

	/**
	 * The assembled text of the shader {@code uri}, the includes without {@code lib:} read in the library of the
	 * shader's Uri. Cached until {@link #invalidate()}.
	 *
	 * @throws IllegalArgumentException when the shader or an included file is not found, or an include is malformed;
	 *         the message names the shader
	 */
	public static String assemble(final Uri uri) {
		return assemble(uri, uri.getProperty("lib"));
	}

	/**
	 * The assembled text of the shader {@code uri}, cached per source Uri and default library until
	 * {@link #invalidate()}.
	 *
	 * @param uri the shader
	 * @param defaultLibrary the library of an include without {@code lib:}, {@code null} for none
	 * @throws IllegalArgumentException when the shader or an included file is not found, or an include is malformed;
	 *         the message names the shader
	 */
	public static String assemble(final Uri uri, final String defaultLibrary) {
		final String key = uri + "|" + defaultLibrary;
		final String cached = CACHE.get(key);
		if (cached != null) {
			return cached;
		}
		return assembleFresh(uri, defaultLibrary);
	}

	/** Forget every cached text: the next {@link #assemble(Uri)} reads the files again. */
	public static void invalidate() {
		CACHE.clear();
	}

	private static String assembleFresh(final Uri uri, final String defaultLibrary) {
		final String source = Uri.getAllDataString(uri);
		if (source == null) {
			throw new IllegalArgumentException("Cannot assemble the shader " + uri + ": source not found");
		}
		final String text;
		try {
			text = expand(source, defaultLibrary, uriResolver(defaultLibrary));
		} catch (final IllegalArgumentException e) {
			throw new IllegalArgumentException("Cannot assemble the shader " + uri + ": " + e.getMessage(), e);
		}
		CACHE.put(uri + "|" + defaultLibrary, text);
		return text;
	}

	/**
	 * The shader {@code uri} as a {@link ShaderText}: the first text comes from the cache, each reload of the
	 * resource assembles it again from the files (and refreshes the cache).
	 *
	 * @throws IllegalArgumentException as {@link #assemble(Uri)}
	 */
	public static ShaderText shader(final Uri uri, final ShaderType type) {
		return shader(uri, type, uri.getProperty("lib"));
	}

	/**
	 * The shader {@code uri} as a {@link ShaderText}, the includes without {@code lib:} read in
	 * {@code defaultLibrary}.
	 *
	 * @throws IllegalArgumentException as {@link #assemble(Uri)}
	 */
	public static ShaderText shader(final Uri uri, final ShaderType type, final String defaultLibrary) {
		final AtomicBoolean first = new AtomicBoolean(true);
		return ShaderText.of(uri.toString(), type,
				() -> first.getAndSet(false) ? assemble(uri, defaultLibrary) : assembleFresh(uri, defaultLibrary));
	}

	/**
	 * The program of a vertex and a fragment shader, assembled.
	 *
	 * @throws IllegalArgumentException when a shader cannot be assembled; the message names its Uri
	 */
	public static ResourceProgram program(final Uri vertexShader, final Uri fragmentShader) {
		return ResourceProgram.create(shader(vertexShader, ShaderType.VERTEX),
				shader(fragmentShader, ShaderType.FRAGMENT));
	}

	/**
	 * The program of a vertex and a fragment shader, assembled, the includes without {@code lib:} read in
	 * {@code defaultLibrary}.
	 *
	 * @throws IllegalArgumentException when a shader cannot be assembled; the message names its Uri
	 */
	public static ResourceProgram program(final Uri vertexShader, final Uri fragmentShader,
			final String defaultLibrary) {
		return ResourceProgram.create(shader(vertexShader, ShaderType.VERTEX, defaultLibrary),
				shader(fragmentShader, ShaderType.FRAGMENT, defaultLibrary));
	}
}
