package org.atriasoft.gale.render.shader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Lint of the legacy (not {@code #version 450}) shaders: what each one needs to become a native shader of the render
 * API (RENDER_API.md section 5.5). It never fails a build: it writes a report ({@code doc/SHADER_LINT.md}) that the
 * porting lots (R4) use for planning.
 * <p>
 * Each rule has an {@link Impact}: MECHANICAL (a script does it: the version line, the uniforms regrouped in blocks,
 * explicit locations, the include prefix) or CARE (a person must look: the GLSL dialect of ewol, removed built-ins,
 * the depth conventions, types the API does not have). A shader whose issues are all mechanical "ports mechanically".
 * When {@code glslangValidator} is installed, each shader is also compiled alone as Vulkan SPIR-V with the options of
 * RENDER_API.md section 5.3, which tells whether it works unchanged.
 * <p>
 * Command line: {@code --root DIR} (the multi-module checkout), {@code --out FILE} (the markdown report, default
 * standard output), {@code --default-library LIB} (library of an include without {@code lib:}, default {@code ege}).
 */
public final class ShaderLint {
	/** How much work a rule asks. */
	public enum Impact {
		/** A script can do it. */
		MECHANICAL,
		/** A person must look at it. */
		CARE
	}

	/**
	 * A finding.
	 * @param rule the rule name
	 * @param impact the work it asks
	 * @param count how many times it was found
	 * @param detail what was found (names), short
	 * @param advice what to do
	 */
	public record Issue(String rule, Impact impact, int count, String detail, String advice) {
	}

	/**
	 * The result for one file.
	 * @param path path relative to the root
	 * @param module first folder of the path
	 * @param stage vertex or fragment
	 * @param version the declared GLSL version, 0 when none
	 * @param issues the findings
	 * @param vulkan true when glslang compiles it unchanged, false when not, null when glslang was not run
	 * @param vulkanError first error of glslang, null when none
	 */
	public record FileReport(String path, String module, ShaderStage stage, int version, List<Issue> issues, Boolean vulkan,
			String vulkanError) {
		/**
		 * Tell if the file needs no more than scripted changes.
		 * @return true when every issue is mechanical
		 */
		public boolean mechanical() {
			return this.issues.stream().noneMatch(issue -> issue.impact() == Impact.CARE);
		}
	}

	private static final Pattern FREE_UNIFORM = Pattern
			.compile("(?m)^[ \\t]*uniform[ \\t]+(?:(?:lowp|mediump|highp)[ \\t]+)?([A-Za-z0-9_]+)[ \\t]+([A-Za-z0-9_]+)[ \\t]*(\\[[^\\]]*\\])?[ \\t]*(?:=[^;]*)?;");
	private static final Pattern UNLOCATED = Pattern.compile(
			"(?m)^[ \\t]*(?:flat[ \\t]+|smooth[ \\t]+|noperspective[ \\t]+)?(in|out)[ \\t]+(?:(?:lowp|mediump|highp)[ \\t]+)?(?:float|int|uint|bool|[iub]?vec[234]|mat[234])[ \\t]+([A-Za-z0-9_]+)");
	private static final Pattern DIALECT_KEYWORD = Pattern.compile("(?m)^[ \\t]*(attribute|varying)\\b");
	private static final Pattern DIALECT_OUTPUT = Pattern.compile("\\b(gl_FragColor|gl_FragData)\\b");
	private static final Pattern DIALECT_TEXTURE = Pattern
			.compile("\\b(texture1D|texture2D|texture2DProj|texture2DLod|texture3D|textureCube|shadow2D|shadow2DProj)\\s*\\(");
	private static final Pattern REMOVED_BUILTIN = Pattern.compile(
			"\\b(gl_ModelViewMatrix|gl_ModelViewProjectionMatrix|gl_ProjectionMatrix|gl_NormalMatrix|gl_Vertex|gl_Normal|gl_Color|gl_MultiTexCoord\\d|gl_TexCoord|gl_FogFragCoord|gl_FrontColor|gl_TextureMatrix|gl_LightSource)\\b");
	private static final Pattern UNSUPPORTED_TYPE = Pattern.compile(
			"\\b(mat2|mat2x[234]|mat3x[234]|mat4x[234]|dmat[234]\\w*|double|dvec[234]|uvec[234]|isampler\\w+|usampler\\w+|sampler1D\\w*|sampler3D|samplerBuffer|sampler2DRect\\w*|samplerCubeArray\\w*|image\\w+)\\b");
	private static final Pattern GL_ES = Pattern.compile("#\\s*if(?:def)?\\s+(?:defined\\s*\\(\\s*)?GL_ES|\\bprecision\\s+(?:lowp|mediump|highp)\\b");
	private static final Pattern EXTENSION = Pattern.compile("(?m)^[ \\t]*#\\s*extension\\b");
	private static final Pattern SHADOW_REMAP = Pattern.compile("\\*\\s*0?\\.5\\s*\\+\\s*0?\\.5");
	private static final Pattern SAMPLER_ARRAY = Pattern.compile("\\bsampler\\w+\\s+([A-Za-z0-9_]+)\\s*\\[");
	private static final Pattern INCLUDE = Pattern.compile("(?m)^[ \\t]*#\\s*include\\s+\"([^\"]+)\"");
	private static final int NAMES_SHOWN = 6;

	private ShaderLint() {
	}

	/**
	 * Run the rules on a shader text. The text should be the assembled one (includes expanded), since the uniforms of
	 * an included file belong to the shader.
	 *
	 * @param source the text of the shader
	 * @param stage the stage of the shader
	 * @return the findings, empty when the shader is already clean
	 */
	public static List<Issue> analyze(final String source, final ShaderStage stage) {
		final List<Issue> issues = new ArrayList<>();
		final String code = stripComments(source);
		final int version = ShaderSources.versionOf(source);
		if (version == 0) {
			issues.add(new Issue("no-version", Impact.MECHANICAL, 1, "no #version line", "add #version 450 (the file is read as GLSL 1.10)"));
		} else if (version != ShaderSources.NATIVE_VERSION) {
			issues.add(new Issue("old-version", Impact.MECHANICAL, 1, "#version " + version, "write #version 450"));
		}
		final List<String> unlocated = names(UNLOCATED, code, 2);
		if (!unlocated.isEmpty()) {
			issues.add(new Issue("no-location", Impact.MECHANICAL, unlocated.size(), summary(unlocated),
					"give every in/out a layout(location = N): vertex inputs keep 0 position, 1 uv, 2 normal, 3 colour"));
		}
		final List<String> free = new ArrayList<>();
		final List<String> samplers = new ArrayList<>();
		final Matcher uniforms = FREE_UNIFORM.matcher(code);
		while (uniforms.find()) {
			(uniforms.group(1).startsWith("sampler") ? samplers : free).add(uniforms.group(2));
		}
		if (!free.isEmpty()) {
			issues.add(new Issue("free-uniforms", Impact.MECHANICAL, free.size(), summary(free),
					"move into View (per view pass), the Draw block (per draw) or the push constants (RENDER_API.md 2.7); the names stay"));
		}
		if (!samplers.isEmpty()) {
			issues.add(new Issue("samplers", Impact.MECHANICAL, samplers.size(), summary(samplers),
					"declare in set 1 (set 0 binding 1 for in_shadowMap) with layout(set, binding)"));
		}
		if (GL_ES.matcher(code).find()) {
			issues.add(new Issue("gl-es", Impact.MECHANICAL, 1, "#ifdef GL_ES / precision", "drop the precision block"));
		}
		final List<String> bareIncludes = new ArrayList<>();
		final Matcher includes = INCLUDE.matcher(source);
		while (includes.find()) {
			if (!includes.group(1).contains(":")) {
				bareIncludes.add(includes.group(1));
			}
		}
		if (!bareIncludes.isEmpty()) {
			issues.add(new Issue("include-without-library", Impact.MECHANICAL, bareIncludes.size(), summary(bareIncludes),
					"write #include \"ege:...\" (the library prefix)"));
		}
		count(issues, DIALECT_KEYWORD, code, "dialect-attribute-varying", "attribute / varying", "rewrite as in / out with locations");
		count(issues, DIALECT_OUTPUT, code, "dialect-fragment-output", "gl_FragColor / gl_FragData", "declare layout(location = 0) out vec4");
		count(issues, DIALECT_TEXTURE, code, "dialect-texture-function", "texture2D / textureCube / shadow2D", "use texture(): the same result for a bound sampler");
		count(issues, REMOVED_BUILTIN, code, "removed-builtin", "fixed-function built-ins", "replace by the View / push constant matrices");
		count(issues, UNSUPPORTED_TYPE, code, "unsupported-type", "type the API has no model for", "use float, vecN, int, ivecN, uint, mat3, mat4, sampler2D, sampler2DArray, samplerCube");
		count(issues, EXTENSION, code, "extension", "#extension", "check that the extension is core in 450 or has a Vulkan equivalent");
		if (code.contains("gl_FragDepth")) {
			issues.add(new Issue("frag-depth-write", Impact.CARE, 1, "gl_FragDepth", "keep consistent with the depth convention of the pass (section 7), disables early-z"));
		}
		if (stage == ShaderStage.FRAGMENT && code.contains("gl_FragCoord")) {
			issues.add(new Issue("frag-coord", Impact.CARE, 1, "gl_FragCoord", "origin is bottom-left on GL, top-left in the Vulkan window pass (section 7)"));
		}
		if (code.contains("sampler2DShadow") && SHADOW_REMAP.matcher(code).find()) {
			issues.add(new Issue("shadow-depth-remap", Impact.CARE, 1, "* 0.5 + 0.5 on the shadow coordinates",
					"with a [0, 1] depth only xy is remapped (section 5.5)"));
		}
		final List<String> dynamic = dynamicSamplerIndices(code);
		if (!dynamic.isEmpty()) {
			issues.add(new Issue("sampler-array-dynamic-index", Impact.CARE, dynamic.size(), summary(dynamic),
					"index a sampler array by a constant (Vulkan needs shaderSampledImageArrayDynamicIndexing otherwise)"));
		}
		return issues;
	}

	private static void count(final List<Issue> issues, final Pattern pattern, final String code, final String rule, final String detail,
			final String advice) {
		final Matcher matcher = pattern.matcher(code);
		final TreeSet<String> found = new TreeSet<>();
		int count = 0;
		while (matcher.find()) {
			count++;
			found.add(matcher.group(matcher.groupCount() > 0 ? 1 : 0).strip());
		}
		if (count > 0) {
			issues.add(new Issue(rule, Impact.CARE, count, detail + " (" + summary(new ArrayList<>(found)) + ")", advice));
		}
	}

	private static List<String> names(final Pattern pattern, final String code, final int nameGroup) {
		final List<String> out = new ArrayList<>();
		final Matcher matcher = pattern.matcher(code);
		while (matcher.find()) {
			out.add(matcher.group(nameGroup));
		}
		return out;
	}

	private static String summary(final List<String> names) {
		final List<String> shown = names.subList(0, Math.min(NAMES_SHOWN, names.size()));
		return String.join(", ", shown) + (names.size() > NAMES_SHOWN ? ", ... (" + names.size() + ")" : "");
	}

	private static List<String> dynamicSamplerIndices(final String code) {
		final List<String> out = new ArrayList<>();
		final Matcher declared = SAMPLER_ARRAY.matcher(code);
		final TreeSet<String> arrays = new TreeSet<>();
		while (declared.find()) {
			arrays.add(declared.group(1));
		}
		for (final String array : arrays) {
			final String uses = code.replaceAll("\\bsampler\\w+\\s+" + Pattern.quote(array) + "\\s*\\[[^\\]]*\\]", "");
			final Matcher matcher = Pattern.compile("\\b" + Pattern.quote(array) + "\\s*\\[\\s*([A-Za-z_]\\w*)").matcher(uses);
			while (matcher.find()) {
				out.add(array + "[" + matcher.group(1) + "]");
			}
		}
		return out;
	}

	/** Blank the comments of a source, keeping the line structure. */
	static String stripComments(final String source) {
		final StringBuilder out = new StringBuilder(source.length());
		int position = 0;
		final int length = source.length();
		while (position < length) {
			if (source.startsWith("//", position)) {
				while (position < length && source.charAt(position) != '\n') {
					position++;
				}
			} else if (source.startsWith("/*", position)) {
				final int end = source.indexOf("*/", position + 2);
				final int stop = end < 0 ? length : end + 2;
				for (int i = position; i < stop; i++) {
					if (source.charAt(i) == '\n') {
						out.append('\n');
					}
				}
				position = stop;
			} else {
				out.append(source.charAt(position++));
			}
		}
		return out.toString();
	}

	/**
	 * Lint every legacy shader under a checkout.
	 *
	 * @param root the folder holding the modules
	 * @param defaultLibrary the library of an include without {@code lib:}
	 * @param withGlslang whether to compile each shader with glslangValidator when it is installed
	 * @return one report per shader that is not native, ordered by path
	 */
	public static List<FileReport> lint(final Path root, final String defaultLibrary, final boolean withGlslang) {
		final Map<String, Path> includes = new TreeMap<>();
		final List<Path> shaders = new ArrayList<>();
		try (Stream<Path> files = Files.walk(root)) {
			files.filter(Files::isRegularFile).filter(file -> !excluded(root.relativize(file))).forEach(file -> {
				final String name = file.getFileName().toString();
				if (ShaderStage.ofFile(name) != null) {
					shaders.add(file);
				} else if (name.endsWith(".glsl")) {
					includes.put(root.relativize(file).toString().replace('\\', '/'), file);
				}
			});
		} catch (final IOException e) {
			throw new IllegalStateException("cannot scan " + root + ": " + e.getMessage(), e);
		}
		shaders.sort(Comparator.comparing(file -> root.relativize(file).toString()));
		final boolean glslang = withGlslang && glslangAvailable();
		final List<FileReport> reports = new ArrayList<>();
		for (final Path file : shaders) {
			final String relative = root.relativize(file).toString().replace('\\', '/');
			final String text = read(file);
			if (ShaderSources.isNative(text)) {
				continue;
			}
			final ShaderStage stage = ShaderStage.ofFile(file.getFileName().toString());
			String assembled;
			try {
				assembled = ShaderIncludes.expand(text, name -> {
					final String[] parts = ShaderIncludes.splitName(name, defaultLibrary);
					final String suffix = "/resources/" + parts[0] + "/data/" + parts[1];
					for (final Map.Entry<String, Path> candidate : includes.entrySet()) {
						if (("/" + candidate.getKey()).endsWith(suffix)) {
							return read(candidate.getValue());
						}
					}
					return null;
				});
			} catch (final IllegalArgumentException e) {
				assembled = text;
			}
			final List<Issue> issues = analyze(assembled, stage);
			Boolean vulkan = null;
			String error = null;
			if (glslang) {
				final String result = compileWithGlslang(assembled, stage, file.getFileName().toString());
				vulkan = result == null;
				error = result;
			}
			reports.add(new FileReport(relative, relative.substring(0, relative.indexOf('/')), stage, ShaderSources.versionOf(text),
					issues, vulkan, error));
		}
		return reports;
	}

	private static boolean excluded(final Path relative) {
		for (final Path part : relative) {
			final String name = part.toString();
			if (name.equals("target") || name.equals(".git") || name.equals("spring-source") || name.equals("rtsp") || name.equals("island")
					|| name.equals("node_modules") || name.equals(".claude")) {
				return true;
			}
		}
		return false;
	}

	private static boolean glslangAvailable() {
		try {
			final Process process = new ProcessBuilder("glslangValidator", "--version").redirectErrorStream(true).start();
			process.getInputStream().readAllBytes();
			process.waitFor(30, TimeUnit.SECONDS);
			return true;
		} catch (final IOException e) {
			return false;
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** Compile one stage as Vulkan SPIR-V with the options of RENDER_API.md section 5.3; null on success, else the first error. */
	private static String compileWithGlslang(final String assembled, final ShaderStage stage, final String fileName) {
		try {
			final Path directory = Files.createTempDirectory("gale-lint");
			try {
				final Path file = directory.resolve(fileName);
				Files.writeString(file, assembled, StandardCharsets.UTF_8);
				final Process process = new ProcessBuilder("glslangValidator", "-V", "--target-env", "vulkan1.3", "-R", "--amb", "--aml", "--sdub",
						"DrawUniforms", "2", "0", "--rsb", "1", "-S", stage.extension(), "-o", directory.resolve("out.spv").toString(),
						file.toString()).directory(directory.toFile()).redirectErrorStream(true).start();
				final String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
				if (!process.waitFor(60, TimeUnit.SECONDS)) {
					process.destroyForcibly();
					return "glslangValidator timed out";
				}
				if (process.exitValue() == 0) {
					return null;
				}
				for (final String line : output.split("\n")) {
					if (line.startsWith("ERROR:") && !line.contains("compilation errors")) {
						return line.replace(directory.toString() + "/", "").strip();
					}
				}
				return output.strip().split("\n")[0];
			} finally {
				try (Stream<Path> leftovers = Files.walk(directory)) {
					leftovers.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
				}
			}
		} catch (final IOException e) {
			return "cannot run glslangValidator: " + e.getMessage();
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			return "interrupted";
		}
	}

	/**
	 * The markdown report.
	 *
	 * @param reports the files
	 * @return the text of {@code doc/SHADER_LINT.md}
	 */
	public static String markdown(final List<FileReport> reports) {
		final StringBuilder out = new StringBuilder();
		out.append("# Lint of the legacy shaders\n\n");
		out.append("Generated by `org.atriasoft.gale.render.shader.ShaderLint` (lot R2.2), do not edit: regenerate with\n");
		out.append("`gale/tools/shader-lint.sh`. It lists what each non-native shader (anything but `#version 450`) needs to become a native\n");
		out.append("shader of the render API (`RENDER_API.md` section 5). Planning input for the porting lots (R4): it is a report, it\n");
		out.append("never fails the build.\n\n");
		out.append("`ewol/.../theme/shape/round/*` is dead code (RENDER_API.md 5.5): delete it with the ewol overhaul instead of porting it.\n\n");
		out.append("- **mechanical**: only scriptable changes (version line, uniforms regrouped into `View` / `Draw` / push constants,\n");
		out.append("  explicit locations, sampler sets, include prefix). The names stay.\n");
		out.append("- **care**: at least one change a person must make (GLSL dialect of the oldest ewol shaders, removed built-ins, depth\n");
		out.append("  convention, types the API has no model for, variable index in a sampler array).\n");
		out.append("- **Vulkan as is**: result of `glslangValidator -V -R --amb --aml --sdub DrawUniforms 2 0 --rsb 1` on the shader alone\n");
		out.append("  (RENDER_API.md 5.3): whether the legacy text already compiles to valid Vulkan SPIR-V.\n\n");
		final Map<String, List<FileReport>> byModule = new LinkedHashMap<>();
		for (final FileReport report : reports) {
			byModule.computeIfAbsent(report.module(), key -> new ArrayList<>()).add(report);
		}
		out.append("## Summary by module\n\n| Module | Shaders | Mechanical | Care | Vulkan as is | No `#version` |\n|---|---|---|---|---|---|\n");
		int total = 0;
		int mechanical = 0;
		int vulkan = 0;
		int noVersion = 0;
		for (final Map.Entry<String, List<FileReport>> entry : byModule.entrySet()) {
			final List<FileReport> files = entry.getValue();
			final long m = files.stream().filter(FileReport::mechanical).count();
			final long v = files.stream().filter(file -> Boolean.TRUE.equals(file.vulkan())).count();
			final long n = files.stream().filter(file -> file.version() == 0).count();
			out.append("| ").append(entry.getKey()).append(" | ").append(files.size()).append(" | ").append(m).append(" | ").append(files.size() - m)
					.append(" | ").append(files.stream().anyMatch(file -> file.vulkan() != null) ? String.valueOf(v) : "?").append(" | ").append(n)
					.append(" |\n");
			total += files.size();
			mechanical += (int) m;
			vulkan += (int) v;
			noVersion += (int) n;
		}
		out.append("| **all** | ").append(total).append(" | ").append(mechanical).append(" | ").append(total - mechanical).append(" | ").append(vulkan)
				.append(" | ").append(noVersion).append(" |\n\n");
		final Map<String, int[]> rules = new TreeMap<>();
		final Map<String, Impact> impacts = new TreeMap<>();
		final Map<String, String> advice = new TreeMap<>();
		for (final FileReport report : reports) {
			for (final Issue issue : report.issues()) {
				rules.computeIfAbsent(issue.rule(), key -> new int[2])[0]++;
				rules.get(issue.rule())[1] += issue.count();
				impacts.put(issue.rule(), issue.impact());
				advice.put(issue.rule(), issue.advice());
			}
		}
		out.append("## Top issues\n\n| Rule | Impact | Shaders | Occurrences | What to do |\n|---|---|---|---|---|\n");
		rules.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue()[0], a.getValue()[0]))
				.forEach(entry -> out.append("| `").append(entry.getKey()).append("` | ").append(impacts.get(entry.getKey()).name().toLowerCase())
						.append(" | ").append(entry.getValue()[0]).append(" | ").append(entry.getValue()[1]).append(" | ")
						.append(advice.get(entry.getKey())).append(" |\n"));
		out.append("\n## By shader\n");
		for (final Map.Entry<String, List<FileReport>> entry : byModule.entrySet()) {
			out.append("\n### ").append(entry.getKey()).append("\n\n| Shader | Version | Port | Vulkan as is | Issues |\n|---|---|---|---|---|\n");
			for (final FileReport report : entry.getValue()) {
				final StringBuilder issues = new StringBuilder();
				for (final Issue issue : report.issues()) {
					if (issues.length() > 0) {
						issues.append("; ");
					}
					issues.append('`').append(issue.rule()).append('`');
					if (issue.count() > 1) {
						issues.append(" x").append(issue.count());
					}
				}
				final String vulkanCell = report.vulkan() == null ? "?" : report.vulkan() ? "yes" : "no: " + escape(report.vulkanError());
				out.append("| ").append(report.path().substring(report.module().length() + 1).replace("src/resources/resources/", "")).append(" | ")
						.append(report.version() == 0 ? "none" : String.valueOf(report.version())).append(" | ")
						.append(report.mechanical() ? "mechanical" : "care").append(" | ").append(vulkanCell).append(" | ").append(issues).append(" |\n");
			}
		}
		return out.toString();
	}

	private static String escape(final String text) {
		return text == null ? "" : text.replace("|", "\\|");
	}

	private static String read(final Path file) {
		try {
			return Files.readString(file, StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new IllegalStateException("cannot read " + file + ": " + e.getMessage(), e);
		}
	}

	/**
	 * Run the lint.
	 * @param args see the class comment
	 */
	public static void main(final String[] args) {
		Path root = null;
		Path out = null;
		String defaultLibrary = "ege";
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--root" -> root = Path.of(args[++i]);
				case "--out" -> out = Path.of(args[++i]);
				case "--default-library" -> defaultLibrary = args[++i];
				default -> {
					System.err.println("shader-lint: unknown argument " + args[i]);
					System.exit(2);
				}
			}
		}
		if (root == null) {
			System.err.println("usage: ShaderLint --root DIR [--out FILE] [--default-library LIB]");
			System.exit(2);
		}
		final String text = markdown(lint(root, defaultLibrary, true));
		try {
			if (out == null) {
				System.out.print(text);
			} else {
				Files.writeString(out, text, StandardCharsets.UTF_8);
			}
		} catch (final IOException e) {
			System.err.println("shader-lint: cannot write " + out + ": " + e.getMessage());
			System.exit(1);
		}
	}
}
