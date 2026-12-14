package org.atriasoft.gale.render.gl.gen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.atriasoft.gale.render.gl.gen.GlHeader.Constant;
import org.atriasoft.gale.render.gl.gen.GlHeader.Param;
import org.atriasoft.gale.render.gl.gen.GlHeader.Prototype;

/**
 * The generator of the OpenGL bindings of {@code render.gl.ffi} (SDL_S5.md section 3.2, lot S5.7), on the model of
 * {@code VkBindgen}: reads {@code GL/glcorearb.h} and the committed list {@code tools/gl-subset.txt}, checks every constant and
 * every prototype it keeps against the C compiler on the same header, and writes {@code Gl} (constants, helpers),
 * {@code GlProcAddress} (where the addresses come from) and {@code GlFunctions} (one method handle per function), in the style
 * of the repository. Test sources only: it is not in gale-gl's jar. Run by {@code tools/gl-bindings.sh};
 * {@code GlBindingsFreshTest} regenerates in memory and compares.
 * <p>
 * Pure Java on the JDK alone (the script compiles it with javac, without Maven), so that it runs even when the committed
 * bindings do not compile.
 */
public final class GlBindgen {
	/** Version of the generator, part of the fingerprint: bump it when the output changes. */
	public static final int VERSION = 2;
	/** The sources of the generator the fingerprint covers, in {@link #SOURCE_FOLDER}. */
	private static final List<String> GENERATOR_SOURCES = List.of("GlBindgen.java", "GlHeader.java");
	/** Where the generator sources are, from the module folder (where the script and the tests run). */
	static final Path SOURCE_FOLDER = Path.of("src/test/org/atriasoft/gale/render/gl/gen");
	/** Name of the constant of {@code Gl} that holds the hash of the generated files. */
	static final String HASH_NAME = "BINDINGS_CONTENT_HASH";
	private static final String HASH_PLACEHOLDER = "@CONTENT_HASH@";
	/** Package of the output. */
	static final String PACKAGE = "org.atriasoft.gale.render.gl.ffi";
	/** Where the header is, under the include folder. */
	static final String HEADER = "GL/glcorearb.h";
	/** The functions of OpenGL up to this version (major * 10 + minor) are required; later ones and extensions are optional. */
	static final int REQUIRED_UP_TO = 45;
	private static final Set<String> JAVA_KEYWORDS = Set.of("abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
			"continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if", "implements", "import",
			"instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
			"super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null");

	/** How a value is passed in Java. {@code classOfC} is what {@code __builtin_classify_type} says of the C type: 1 integer, 5 pointer, 8 real. */
	enum Kind {
		VOID("void", null, 0, 0),
		BYTE("byte", "JAVA_BYTE", 1, 1),
		SHORT("short", "JAVA_SHORT", 2, 1),
		INT("int", "JAVA_INT", 4, 1),
		LONG("long", "JAVA_LONG", 8, 1),
		FLOAT("float", "JAVA_FLOAT", 4, 8),
		DOUBLE("double", "JAVA_DOUBLE", 8, 8),
		ADDRESS("MemorySegment", "ADDRESS", 8, 5);

		final String javaType;
		final String layout;
		final int size;
		final int classOfC;

		Kind(final String javaType, final String layout, final int size, final int classOfC) {
			this.javaType = javaType;
			this.layout = layout;
			this.size = size;
			this.classOfC = classOfC;
		}
	}

	/**
	 * What each OpenGL type of the header is in Java. The sizes and classes are checked against the C compiler (a pointer to
	 * anything is an address, whatever it points to). A type that is not here stops the generator on the function that uses it.
	 */
	private static final Map<String, Kind> TYPES = Map.ofEntries(Map.entry("void", Kind.VOID), Map.entry("GLenum", Kind.INT),
			Map.entry("GLbitfield", Kind.INT), Map.entry("GLuint", Kind.INT), Map.entry("GLint", Kind.INT), Map.entry("GLsizei", Kind.INT),
			Map.entry("GLboolean", Kind.BYTE), Map.entry("GLubyte", Kind.BYTE), Map.entry("GLbyte", Kind.BYTE), Map.entry("GLchar", Kind.BYTE),
			Map.entry("GLshort", Kind.SHORT), Map.entry("GLushort", Kind.SHORT), Map.entry("GLhalf", Kind.SHORT), Map.entry("GLfloat", Kind.FLOAT),
			Map.entry("GLclampf", Kind.FLOAT), Map.entry("GLdouble", Kind.DOUBLE), Map.entry("GLclampd", Kind.DOUBLE), Map.entry("GLint64", Kind.LONG),
			Map.entry("GLuint64", Kind.LONG), Map.entry("GLintptr", Kind.LONG), Map.entry("GLsizeiptr", Kind.LONG), Map.entry("GLsync", Kind.ADDRESS),
			Map.entry("GLDEBUGPROC", Kind.ADDRESS));

	/** What tools/gl-subset.txt asks for. */
	record Subset(List<Function> functions, List<String> constants, List<Extension> extensions) {
	}

	/** A line {@code function NAME [critical] [also=EXTENSION]}. */
	record Function(String name, boolean critical, String also, int line) {
	}

	/** A line {@code extension NAME [name-only]}. */
	record Extension(String name, boolean nameOnly, int line) {
	}

	/** One function with everything the output needs. */
	private record Selected(Function function, Prototype prototype, Kind returnKind, List<Kind> kinds, int since, String extension) {
		boolean required() {
			return this.extension == null && this.since <= GlBindgen.REQUIRED_UP_TO;
		}
	}

	/** The generated files and the C program that checks them with its expected output. */
	record Output(Map<String, String> files, String checkProgram, List<String> expectedCheck) {
	}

	private final GlHeader header;
	private final Subset subset;
	private final String fingerprint;
	private final List<Selected> selected = new ArrayList<>();
	private final List<Constant> constants = new ArrayList<>();

	private GlBindgen(final GlHeader header, final Subset subset, final String fingerprint) {
		this.header = header;
		this.subset = subset;
		this.fingerprint = fingerprint;
	}

	/**
	 * Read the subset file: lines {@code function NAME [critical] [also=EXTENSION]}, {@code constant NAME},
	 * {@code extension NAME [name-only]}; {@code #} starts a comment.
	 * @param lines the lines of the file
	 * @return the subset
	 * @throws IOException on a line that is not understood or a name given twice
	 */
	static Subset readSubset(final List<String> lines) throws IOException {
		final List<Function> functions = new ArrayList<>();
		final List<String> constants = new ArrayList<>();
		final List<Extension> extensions = new ArrayList<>();
		final Set<String> seen = new TreeSet<>();
		for (int i = 0; i < lines.size(); i++) {
			final String line = lines.get(i).replaceAll("#.*", "").trim();
			if (line.isEmpty()) {
				continue;
			}
			final String[] words = line.split("\\s+");
			if (words.length < 2) {
				throw new IOException("gl-subset.txt:" + (i + 1) + ": expected 'KIND NAME [OPTIONS]', found '" + line + "'");
			}
			if (!seen.add(words[0] + " " + words[1])) {
				throw new IOException("gl-subset.txt:" + (i + 1) + ": " + words[0] + " " + words[1] + " is listed twice");
			}
			switch (words[0]) {
				case "function" -> {
					boolean critical = false;
					String also = null;
					for (int word = 2; word < words.length; word++) {
						if (words[word].equals("critical")) {
							critical = true;
						} else if (words[word].startsWith("also=")) {
							also = words[word].substring("also=".length());
						} else {
							throw new IOException("gl-subset.txt:" + (i + 1) + ": unknown option '" + words[word] + "' (critical, also=EXTENSION)");
						}
					}
					functions.add(new Function(words[1], critical, also, i + 1));
				}
				case "constant" -> {
					if (words.length != 2) {
						throw new IOException("gl-subset.txt:" + (i + 1) + ": a constant takes no option");
					}
					constants.add(words[1]);
				}
				case "extension" -> {
					if (words.length > 3 || words.length == 3 && !words[2].equals("name-only")) {
						throw new IOException("gl-subset.txt:" + (i + 1) + ": expected 'extension NAME [name-only]'");
					}
					extensions.add(new Extension(words[1], words.length == 3, i + 1));
				}
				default -> throw new IOException("gl-subset.txt:" + (i + 1) + ": unknown kind '" + words[0] + "' (function, constant, extension)");
			}
		}
		return new Subset(functions, constants, extensions);
	}

	/**
	 * Fingerprint of what produces the bindings besides the header: the committed list and the generator itself (GlBindgen and
	 * GlHeader, read from the test sources of the module: the working folder is the module). Written in {@code Gl}; a subset or
	 * a generator changed without regenerating shows in GlBindingsFreshTest, without the header.
	 * @param subsetFile the bytes of tools/gl-subset.txt
	 * @return 16 hexadecimal digits
	 * @throws IOException when a source of the generator cannot be read
	 */
	public static String fingerprint(final byte[] subsetFile) throws IOException {
		try {
			final MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update(subsetFile);
			digest.update(("\nGlBindgen " + GlBindgen.VERSION + "\n").getBytes(StandardCharsets.UTF_8));
			for (final String source : GlBindgen.GENERATOR_SOURCES) {
				digest.update(Files.readAllBytes(GlBindgen.SOURCE_FOLDER.resolve(source)));
				digest.update((byte) 0);
			}
			return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Hash of the content of the generated files (name to content), without the line that holds this very hash in {@code Gl}.
	 * Written in {@code Gl}: a generated file edited by hand shows in GlBindingsFreshTest, without the header.
	 * @param files the generated files, by name
	 * @return 16 hexadecimal digits
	 */
	public static String contentHash(final Map<String, String> files) {
		try {
			final MessageDigest digest = MessageDigest.getInstance("SHA-256");
			for (final Map.Entry<String, String> file : new TreeMap<>(files).entrySet()) {
				digest.update(file.getKey().getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
				digest.update(file.getValue().replaceAll("(?m)^.*" + GlBindgen.HASH_NAME + ".*\\R", "").getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
			}
			return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
		} catch (final NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Generate the bindings in memory.
	 * @param header what glcorearb.h declares
	 * @param subsetFile the bytes of tools/gl-subset.txt
	 * @return the files (name to content) and the C program that checks them with its expected output
	 * @throws IOException when the subset names something the header does not have, or a type is not supported
	 */
	static Output generate(final GlHeader header, final byte[] subsetFile) throws IOException {
		final String text = new String(subsetFile, StandardCharsets.UTF_8);
		final GlBindgen generator = new GlBindgen(header, GlBindgen.readSubset(text.lines().toList()), GlBindgen.fingerprint(subsetFile));
		generator.select();
		return generator.emit();
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// Selection: what the list names, found in the header.
	// ----------------------------------------------------------------------------------------------------------------------

	private void select() throws IOException {
		final Set<String> declared = new TreeSet<>();
		for (final Extension extension : this.subset.extensions()) {
			final boolean inHeader = this.header.extensions.contains(extension.name());
			if (!extension.nameOnly() && !inHeader) {
				throw new IOException("gl-subset.txt:" + extension.line() + ": glcorearb.h declares no " + extension.name()
						+ " (add 'name-only' for an extension of glext.h, of which only the name is bound)");
			}
			if (extension.nameOnly() && inHeader) {
				throw new IOException("gl-subset.txt:" + extension.line() + ": glcorearb.h declares " + extension.name() + ": drop 'name-only'");
			}
			declared.add(extension.name());
		}
		for (final Function function : this.subset.functions()) {
			final Prototype prototype = this.header.prototypes.get(function.name());
			if (prototype == null) {
				throw new IOException("gl-subset.txt:" + function.line() + ": glcorearb.h declares no " + function.name());
			}
			final int since = GlHeader.versionOf(prototype.block());
			String extension = null;
			if (since == 0) {
				extension = prototype.block();
				if (!declared.contains(extension)) {
					throw new IOException("gl-subset.txt:" + function.line() + ": " + function.name() + " belongs to " + extension + ": list 'extension "
							+ extension + "'");
				}
			}
			if (function.also() != null && !declared.contains(function.also())) {
				throw new IOException("gl-subset.txt:" + function.line() + ": also=" + function.also() + ": list 'extension " + function.also() + "'");
			}
			final List<Kind> kinds = new ArrayList<>();
			for (final Param param : prototype.params()) {
				kinds.add(GlBindgen.kindOf(function, param.type(), false));
			}
			this.selected.add(new Selected(function, prototype, GlBindgen.kindOf(function, prototype.returnType(), true), kinds, since, extension));
		}
		this.selected.sort((a, b) -> a.function().name().compareTo(b.function().name()));
		for (final String name : this.subset.constants()) {
			final Constant constant = this.header.constants.get(name);
			if (constant == null) {
				throw new IOException("gl-subset.txt: glcorearb.h defines no numeric constant " + name);
			}
			this.constants.add(constant);
		}
		this.constants.sort((a, b) -> a.name().compareTo(b.name()));
	}

	/**
	 * The Java kind of a C type of the header: any pointer is an address, a typedef of OpenGL by the table.
	 * @param function the function that uses the type, for the message
	 * @param type the type as the header spells it
	 * @param result whether it is a return type (void is allowed only there)
	 * @return the kind
	 * @throws IOException on a type the table does not have
	 */
	private static Kind kindOf(final Function function, final String type, final boolean result) throws IOException {
		if (type.indexOf('*') >= 0) {
			return Kind.ADDRESS;
		}
		final String base = baseOf(type);
		final Kind kind = GlBindgen.TYPES.get(base);
		if (kind == null || kind == Kind.VOID && !result) {
			throw new IOException("gl-subset.txt:" + function.line() + ": " + function.name() + " uses the type '" + type + "', which GlBindgen does not know (TYPES)");
		}
		return kind;
	}

	private static String baseOf(final String type) {
		return type.replaceAll("\\bconst\\b", "").replace("*", "").trim();
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// Output.
	// ----------------------------------------------------------------------------------------------------------------------

	private Output emit() {
		final Map<String, String> files = new TreeMap<>();
		files.put("GlProcAddress.java", this.procAddress());
		files.put("Gl.java", this.gl());
		files.put("GlFunctions.java", this.functions());
		files.put("Gl.java", files.get("Gl.java").replace(GlBindgen.HASH_PLACEHOLDER, GlBindgen.contentHash(files)));
		return new Output(files, this.checkProgram(), this.expectedCheck());
	}

	private String banner() {
		return "// Generated by tools/gl-bindings.sh from glcorearb.h " + this.header.digest + " (GlBindgen " + GlBindgen.VERSION + "): do not edit.\n";
	}

	private String procAddress() {
		final StringBuilder out = new StringBuilder(this.banner());
		out.append("package ").append(GlBindgen.PACKAGE).append(";\n\n");
		out.append("import java.lang.foreign.MemorySegment;\n\n");
		out.append("/**\n * Where the addresses of the OpenGL functions come from: the loader of the window (SDL_GL_GetProcAddress, eglGetProcAddress or\n");
		out.append(" * glXGetProcAddress). It is asked on the render thread, with the context current.\n */\n");
		out.append("@FunctionalInterface\n");
		out.append("public interface GlProcAddress {\n");
		out.append("\t/**\n\t * The address of a function.\n\t * @param name its name, such as {@code glDrawArrays}\n");
		out.append("\t * @return its address, or the NULL segment (address 0) when the loader does not know it\n\t */\n");
		out.append("\tMemorySegment procAddress(String name);\n");
		out.append("}\n");
		return out.toString();
	}

	private String gl() {
		final StringBuilder out = new StringBuilder(this.banner());
		out.append("package ").append(GlBindgen.PACKAGE).append(";\n\n");
		out.append("import java.lang.foreign.FunctionDescriptor;\nimport java.lang.foreign.Linker;\nimport java.lang.foreign.MemorySegment;\n");
		out.append("import java.lang.invoke.MethodHandle;\nimport java.util.List;\n\n");
		out.append("import org.atriasoft.gale.render.RenderException;\n\n");
		out.append("/**\n * The constants of the OpenGL subset of tools/gl-subset.txt (values of glcorearb.h, checked against the C compiler) and the names of\n");
		out.append(" * its extensions, and the helpers of the generated classes.\n */\n");
		out.append("public final class Gl {\n");
		out.append("\t/** Fingerprint of tools/gl-subset.txt and of the sources of the generator (GlBindingsFreshTest). */\n");
		out.append("\tpublic static final String BINDINGS_FINGERPRINT = \"").append(this.fingerprint).append("\";\n");
		out.append("\t/** Hash of the content of the generated files, without this line (GlBindingsFreshTest). */\n");
		out.append("\tpublic static final String ").append(GlBindgen.HASH_NAME).append(" = \"").append(GlBindgen.HASH_PLACEHOLDER).append("\";\n");
		out.append("\t/** Digest of the glcorearb.h these bindings come from (the header has no version number). */\n");
		out.append("\tpublic static final String HEADER_DIGEST = \"").append(this.header.digest).append("\";\n");
		out.append("\t/** The functions of OpenGL up to this version (major * 10 + minor) are required, the others are linked on request. */\n");
		out.append("\tpublic static final int REQUIRED_VERSION = ").append(GlBindgen.REQUIRED_UP_TO).append(";\n");
		out.append("\tprivate static final Linker LINKER = Linker.nativeLinker();\n\n");
		out.append("\t// Extensions\n");
		for (final Extension extension : this.subset.extensions()) {
			out.append("\tpublic static final String ").append(extension.name().toUpperCase()).append("_EXTENSION_NAME = \"").append(extension.name())
					.append("\";\n");
		}
		out.append("\n\t// Constants\n");
		for (final Constant constant : this.constants) {
			out.append(GlBindgen.constantLine(constant));
		}
		out.append("\n");
		out.append("\t/**\n\t * Link a function the loader returned.\n");
		out.append("\t * @param provider where the address comes from\n\t * @param name its name\n\t * @param descriptor its C signature\n");
		out.append("\t * @param critical whether it is linked as a critical function (short, never calls back into Java)\n");
		out.append("\t * @param absent receives the name when the loader does not know the function\n");
		out.append("\t * @return the handle, null when the loader does not know the function\n\t */\n");
		out.append("\tstatic MethodHandle link(final GlProcAddress provider, final String name, final FunctionDescriptor descriptor, final boolean critical,\n");
		out.append("\t\t\tfinal List<String> absent) {\n");
		out.append("\t\tfinal MemorySegment address = provider.procAddress(name);\n");
		out.append("\t\tif (address == null || Gl.isAbsent(address.address())) {\n");
		out.append("\t\t\tabsent.add(name);\n\t\t\treturn null;\n\t\t}\n");
		out.append("\t\tif (critical) {\n\t\t\treturn Gl.LINKER.downcallHandle(address, descriptor, Linker.Option.critical(false));\n\t\t}\n");
		out.append("\t\treturn Gl.LINKER.downcallHandle(address, descriptor);\n\t}\n\n");
		out.append("\t/**\n\t * Whether an address a loader returned stands for a function it does not know. Null is the answer of every loader, but\n");
		out.append("\t * wglGetProcAddress (Windows, behind SDL_GL_GetProcAddress) may return 1, 2, 3 or -1 for an unknown function, and a downcall\n");
		out.append("\t * to such an address crashes the process: they are absent too, on every platform.\n");
		out.append("\t * @param address the address the loader returned\n\t * @return true when there is no such function\n\t */\n");
		out.append("\tstatic boolean isAbsent(final long address) {\n");
		out.append("\t\treturn address == 0L || address == 1L || address == 2L || address == 3L || address == -1L;\n\t}\n\n");
		out.append("\t/**\n\t * The error of a call to a function that was not linked.\n\t * @param name the function\n\t * @return the error to throw\n\t */\n");
		out.append("\tstatic RenderException missing(final String name) {\n");
		out.append("\t\treturn new RenderException(\"gl\", name + \" is not available (its OpenGL version or its extension is not supported by the context)\", \"\");\n");
		out.append("\t}\n\n");
		out.append("\t/**\n\t * What a call through a method handle threw, as an unchecked exception.\n\t * @param error what invokeExact threw\n");
		out.append("\t * @return the exception to throw\n\t */\n");
		out.append("\tstatic RuntimeException rethrow(final Throwable error) {\n");
		out.append("\t\tif (error instanceof final RuntimeException runtime) {\n\t\t\treturn runtime;\n\t\t}\n");
		out.append("\t\tif (error instanceof final Error fatal) {\n\t\t\tthrow fatal;\n\t\t}\n");
		out.append("\t\treturn new IllegalStateException(error);\n\t}\n");
		out.append("}\n");
		return out.toString();
	}

	/** One line of constant: an int up to 32 bits, a long above. */
	private static String constantLine(final Constant constant) {
		final String digits = constant.text().replaceAll("[uUlL]+$", "");
		if (constant.value() >= 0 && constant.value() <= 0xFFFFFFFFL) {
			return "\tpublic static final int " + constant.name() + " = " + digits + ";\n";
		}
		return "\tpublic static final long " + constant.name() + " = " + digits + "L;\n";
	}

	private String functions() {
		final StringBuilder out = new StringBuilder(this.banner());
		out.append("package ").append(GlBindgen.PACKAGE).append(";\n\n");
		out.append("import java.lang.foreign.FunctionDescriptor;\nimport java.lang.foreign.MemorySegment;\nimport java.lang.foreign.ValueLayout;\n");
		out.append("import java.lang.invoke.MethodHandle;\nimport java.util.ArrayList;\nimport java.util.List;\nimport java.util.Set;\n\n");
		out.append("/**\n * The OpenGL functions of the subset, linked from a {@link GlProcAddress}: one table per device. The functions up to OpenGL ")
				.append(GlBindgen.REQUIRED_UP_TO / 10).append('.').append(GlBindgen.REQUIRED_UP_TO % 10)
				.append(" are linked by the constructor; those that\n");
		out.append(" * come with a later version or an extension are linked by {@link #linkOptional(int, Set)}, once the context says what it has (the loader of\n");
		out.append(" * GLX answers an address for any name, so the version and the extensions decide, not the address). The functions the loader did not know are\n");
		out.append(" * listed by {@link #missing()}; calling one of them throws a {@link NullPointerException}, an optional one a RenderException. The\n");
		out.append(" * functions marked critical in the list are linked as critical (short, no call back into Java) when asked, which a debug callback forbids:\n");
		out.append(" * the driver may call it back during the call (glDebugMessageCallback refuses a callback on a table linked so). Every method must be called on the thread of the context.\n");
		out.append(" * The table is valid only for the context it was loaded on: the addresses may differ from one context to another (WGL), so a new context gets a new table.\n */\n");
		out.append("public final class GlFunctions {\n");
		for (final Selected function : this.selected) {
			out.append(function.required() ? "\tprivate final MethodHandle " : "\tprivate MethodHandle ").append(function.function().name()).append(";\n");
		}
		out.append("\tprivate final GlProcAddress provider;\n\tprivate final boolean criticalCalls;\n\tprivate final List<String> missing;\n\n");
		out.append("\t/**\n\t * Link the functions every OpenGL ").append(GlBindgen.REQUIRED_UP_TO / 10).append('.').append(GlBindgen.REQUIRED_UP_TO % 10)
				.append(" context has.\n");
		out.append("\t * @param provider where the addresses come from\n");
		out.append("\t * @param criticalCalls whether the functions marked critical are linked as critical (only without a debug callback)\n\t */\n");
		out.append("\tpublic GlFunctions(final GlProcAddress provider, final boolean criticalCalls) {\n");
		out.append("\t\tthis.provider = provider;\n\t\tthis.criticalCalls = criticalCalls;\n");
		out.append("\t\tfinal List<String> absent = new ArrayList<>();\n");
		for (final Selected function : this.selected) {
			if (function.required()) {
				out.append("\t\tthis.").append(function.function().name()).append(" = ").append(this.link(function, "provider", "absent")).append(";\n");
			}
		}
		out.append("\t\tthis.missing = List.copyOf(absent);\n\t}\n\n");
		out.append("\t/**\n\t * The required functions the loader did not know, in alphabetical order. A context of the required version has none.\n");
		out.append("\t * @return their names, empty when every one was found\n\t */\n");
		out.append("\tpublic List<String> missing() {\n\t\treturn this.missing;\n\t}\n\n");
		out.append("\t/**\n\t * Link the functions of the later versions and of the extensions that the context has. To call once, after the version and the\n");
		out.append("\t * extensions are read with the functions of the constructor.\n");
		out.append("\t * @param version the version of the context (major * 10 + minor, 46 for OpenGL 4.6)\n");
		out.append("\t * @param extensions the extensions of the context, such as {@code GL_KHR_debug}\n");
		out.append("\t * @return the names of the optional functions it linked that the loader does not know, in alphabetical order\n\t */\n");
		out.append("\tpublic List<String> linkOptional(final int version, final Set<String> extensions) {\n");
		out.append("\t\tfinal List<String> absent = new ArrayList<>();\n");
		for (final Selected function : this.selected) {
			if (!function.required()) {
				out.append("\t\tif (").append(GlBindgen.gate(function)).append(") {\n");
				out.append("\t\t\tthis.").append(function.function().name()).append(" = ").append(this.link(function, "this.provider", "absent")).append(";\n");
				out.append("\t\t}\n");
			}
		}
		out.append("\t\treturn absent;\n\t}\n");
		for (final Selected function : this.selected) {
			this.method(out, function);
		}
		out.append("}\n");
		return out.toString();
	}

	/** The condition under which an optional function is linked. */
	private static String gate(final Selected function) {
		final List<String> conditions = new ArrayList<>();
		if (function.since() != 0) {
			conditions.add("version >= " + function.since());
		}
		if (function.extension() != null) {
			conditions.add("extensions.contains(Gl." + function.extension().toUpperCase() + "_EXTENSION_NAME)");
		}
		if (function.function().also() != null) {
			conditions.add("extensions.contains(Gl." + function.function().also().toUpperCase() + "_EXTENSION_NAME)");
		}
		return String.join(" || ", conditions);
	}

	private String link(final Selected function, final String provider, final String absent) {
		final StringBuilder descriptor = new StringBuilder();
		final List<String> layouts = new ArrayList<>();
		for (final Kind kind : function.kinds()) {
			layouts.add("ValueLayout." + kind.layout);
		}
		if (function.returnKind() == Kind.VOID) {
			descriptor.append("FunctionDescriptor.ofVoid(").append(String.join(", ", layouts)).append(')');
		} else {
			layouts.add(0, "ValueLayout." + function.returnKind().layout);
			descriptor.append("FunctionDescriptor.of(").append(String.join(", ", layouts)).append(')');
		}
		return "Gl.link(" + provider + ", \"" + function.function().name() + "\", " + descriptor + ", " + (function.function().critical() ? "this.criticalCalls" : "false")
				+ ", " + absent + ")";
	}

	private void method(final StringBuilder out, final Selected function) {
		final Prototype prototype = function.prototype();
		out.append("\n\t/**\n\t * ").append(prototype.name()).append(" (").append(function.since() != 0 ? "OpenGL " + function.since() / 10 + "." + function.since() % 10 : prototype.block());
		out.append(function.function().also() != null ? ", or " + function.function().also() : "").append(").\n");
		final List<String> parameters = new ArrayList<>();
		final List<String> names = new ArrayList<>();
		for (int i = 0; i < prototype.params().size(); i++) {
			final Param param = prototype.params().get(i);
			final String name = GlBindgen.JAVA_KEYWORDS.contains(param.name()) ? param.name() + "_" : param.name();
			out.append("\t * @param ").append(name).append(" {@code ").append(param.type()).append("}\n");
			parameters.add("final " + function.kinds().get(i).javaType + " " + name);
			names.add(name);
		}
		if (function.returnKind() != Kind.VOID) {
			out.append("\t * @return {@code ").append(prototype.returnType()).append("}\n");
		}
		out.append("\t */\n");
		out.append("\tpublic ").append(function.returnKind().javaType).append(' ').append(prototype.name()).append('(').append(String.join(", ", parameters))
				.append(") {\n");
		if (!function.required()) {
			out.append("\t\tif (this.").append(prototype.name()).append(" == null) {\n\t\t\tthrow Gl.missing(\"").append(prototype.name()).append("\");\n\t\t}\n");
		}
		if ("glDebugMessageCallback".equals(prototype.name())) {
			out.append("\t\tif (this.criticalCalls && callback.address() != 0) {\n\t\t\tthrow new IllegalStateException(\"glDebugMessageCallback: a debug callback may be called back by the driver during any call, \"\n");
			out.append("\t\t\t\t\t+ \"which a critical call forbids: build the GlFunctions with criticalCalls=false first\");\n\t\t}\n");
		}
		out.append("\t\ttry {\n\t\t\t");
		final String call = "this." + prototype.name() + ".invokeExact(" + String.join(", ", names) + ")";
		if (function.returnKind() == Kind.VOID) {
			out.append(call).append(";\n");
		} else {
			out.append("return (").append(function.returnKind().javaType).append(") ").append(call).append(";\n");
		}
		out.append("\t\t} catch (final Throwable error) {\n\t\t\tthrow Gl.rethrow(error);\n\t\t}\n\t}\n");
	}

	// ----------------------------------------------------------------------------------------------------------------------
	// The check against the C compiler.
	// ----------------------------------------------------------------------------------------------------------------------

	/** The OpenGL types the selected functions pass or return by value (pointers are addresses whatever they point to). */
	private Set<String> typesUsed() {
		final Set<String> types = new TreeSet<>();
		for (final Selected function : this.selected) {
			final String result = baseOf(function.prototype().returnType());
			if (function.prototype().returnType().indexOf('*') < 0 && !result.equals("void")) {
				types.add(result);
			}
			for (final Param param : function.prototype().params()) {
				if (param.type().indexOf('*') < 0) {
					types.add(baseOf(param.type()));
				}
			}
		}
		return types;
	}

	/** A C program on the header that prints the size and class of the types, and fails to compile on a prototype read differently. */
	private String checkProgram() {
		final StringBuilder out = new StringBuilder();
		out.append("/* Generated by GlBindgen: what the compiler sees of the OpenGL subset. */\n");
		out.append("#define GL_GLEXT_PROTOTYPES 1\n#include <stdio.h>\n#include <").append(GlBindgen.HEADER).append(">\n\n");
		out.append("#define TYPE(t) printf(\"T %s %zu %d\\n\", #t, sizeof(t), (int) __builtin_classify_type((t) 0))\n");
		out.append("#define FUNCTION(name, ret, ...) _Static_assert(__builtin_types_compatible_p(__typeof__(&name), ret (APIENTRYP)(__VA_ARGS__)), #name \" is not as read\")\n\n");
		for (final Extension extension : this.subset.extensions()) {
			if (!extension.nameOnly()) {
				out.append("#ifndef ").append(extension.name()).append("\n#error ").append(extension.name()).append(" is not defined\n#endif\n");
			}
		}
		for (final Selected function : this.selected) {
			final List<String> types = new ArrayList<>();
			for (final Param param : function.prototype().params()) {
				types.add(param.type());
			}
			out.append("FUNCTION(").append(function.prototype().name()).append(", ").append(function.prototype().returnType()).append(", ")
					.append(types.isEmpty() ? "void" : String.join(", ", types)).append(");\n");
		}
		out.append("\nint main(void) {\n");
		for (final String type : this.typesUsed()) {
			out.append("\tTYPE(").append(type).append(");\n");
		}
		for (final Selected function : this.selected) {
			out.append("\tprintf(\"F ").append(function.prototype().name()).append("\\n\");\n");
		}
		for (final Constant constant : this.constants) {
			out.append("\tprintf(\"C ").append(constant.name()).append(" %llu\\n\", (unsigned long long) (").append(constant.name()).append("));\n");
		}
		out.append("\treturn 0;\n}\n");
		return out.toString();
	}

	private List<String> expectedCheck() {
		final List<String> expected = new ArrayList<>();
		for (final String type : this.typesUsed()) {
			final Kind kind = GlBindgen.TYPES.get(type);
			expected.add("T " + type + " " + kind.size + " " + kind.classOfC);
		}
		for (final Selected function : this.selected) {
			expected.add("F " + function.prototype().name());
		}
		for (final Constant constant : this.constants) {
			expected.add("C " + constant.name() + " " + Long.toUnsignedString(constant.value()));
		}
		return expected;
	}

	/**
	 * Compile and run the C check, compare with what the generator computed.
	 * @param output what the generator wrote
	 * @param work a folder for the C source and the binary
	 * @param cc the C compiler
	 * @param include the folder that holds GL/glcorearb.h
	 * @return the differences, empty when none
	 * @throws IOException when the program does not compile (a prototype read differently) or fails
	 * @throws InterruptedException when interrupted
	 */
	static List<String> crossCheck(final Output output, final Path work, final String cc, final Path include) throws IOException, InterruptedException {
		Files.createDirectories(work);
		final Path source = work.resolve("gl-check.c");
		final Path binary = work.resolve("gl-check");
		Files.writeString(source, output.checkProgram());
		final Process compile = new ProcessBuilder(cc, "-std=c11", "-Wall", "-I" + include, "-o", binary.toString(), source.toString()).redirectErrorStream(true)
				.start();
		final String compileLog = new String(compile.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		if (!compile.waitFor(120, TimeUnit.SECONDS) || compile.exitValue() != 0) {
			throw new IOException(cc + " failed on " + source + " (a prototype or a type is not what the generator read):\n" + compileLog);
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
	 * Regenerate the bindings: {@code --subset tools/gl-subset.txt --out DIR --work DIR [--cc cc] [--include /usr/include]}. Stops on
	 * the first difference with the C compiler, before writing anything. Exit status 1 on a difference or a prototype the compiler
	 * reads otherwise, 2 for a missing option.
	 * @param args the options
	 * @throws Exception on any other failure
	 */
	public static void main(final String[] args) throws Exception {
		final Map<String, String> options = new LinkedHashMap<>();
		options.put("--cc", "cc");
		options.put("--include", "/usr/include");
		for (int i = 0; i + 1 < args.length; i += 2) {
			options.put(args[i], args[i + 1]);
		}
		for (final String required : List.of("--subset", "--out", "--work")) {
			if (!options.containsKey(required)) {
				System.err.println("GlBindgen: missing " + required + " (--subset gl-subset.txt --out DIR --work DIR [--cc cc] [--include DIR])");
				System.exit(2);
			}
		}
		final Path include = Path.of(options.get("--include"));
		final GlHeader header = GlHeader.read(include.resolve(GlBindgen.HEADER));
		final Output output = GlBindgen.generate(header, Files.readAllBytes(Path.of(options.get("--subset"))));
		final List<String> differences;
		try {
			differences = GlBindgen.crossCheck(output, Path.of(options.get("--work")), options.get("--cc"), include);
		} catch (final IOException e) {
			System.err.println("GlBindgen: " + e.getMessage() + "\nnothing written");
			System.exit(1);
			return;
		}
		if (!differences.isEmpty()) {
			System.err.println("GlBindgen: " + differences.size() + " differences with the C compiler, nothing written:");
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
		final long functions = output.expectedCheck().stream().filter(line -> line.startsWith("F ")).count();
		final long types = output.expectedCheck().stream().filter(line -> line.startsWith("T ")).count();
		final long constants = output.expectedCheck().stream().filter(line -> line.startsWith("C ")).count();
		System.out.println("GlBindgen " + GlBindgen.VERSION + ": glcorearb.h " + header.digest + ", " + functions + " prototypes, " + types + " types, " + constants
				+ " constants checked against " + options.get("--cc") + "; " + output.files().size() + " files, " + lines + " lines, " + written + " written");
	}
}
