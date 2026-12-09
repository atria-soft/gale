package org.atriasoft.gale.render.shader;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.SetLayout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Build-time tool of the native shaders (RENDER_API.md section 5.2): for each {@code X.vert} / {@code X.frag} that
 * starts with {@code #version 450} in the source folders of a module,
 * <ol>
 * <li>the includes are expanded ({@link ShaderIncludes}, {@code #include "lib:path"}) and {@code glslc} compiles the
 * text to SPIR-V for Vulkan 1.3, without optimization: {@code X.vert.spv};</li>
 * <li>{@code spirv-cross --reflect} gives the reflection, read by {@link SpirvCrossReflection} and checked by
 * {@link ShaderRules}: {@code X.vert.refl.json} ({@link ReflectionJson});</li>
 * <li>a copy of the SPIR-V with the bindings replaced by the GL slots ({@link SpirvBindings}) goes through
 * {@code spirv-cross --version 450 --no-es}: {@code X.vert.gl}, the GLSL of the GL backend. The push constants, which
 * GLSL for GL has no block for, are a plain uniform struct named {@value #PUSH_INSTANCE}.</li>
 * </ol>
 * The outputs go to the output folder (a module's {@code target/classes}) beside the source and under the same path, so
 * that {@code Uri("DATA", "x/y.vert", lib)} finds {@code y.vert.spv} next to {@code y.vert}. Nothing is committed. A stage
 * whose source (assembled) did not change is not built again. A vertex and a fragment stage of the same name are linked
 * ({@link ProgramLinker}) to check they fit. Legacy shaders (any other version) are left alone ({@code ShaderLint}
 * reports on them). The tools are required only when a native shader is found.
 * <p>
 * Up to date: the outputs of a stage (four files: {@code .spv}, {@code .refl.json}, {@code .gl}, {@code .chain}) are kept
 * when the hash in the reflection is the one of the assembled source ({@link #sourceHash}, what the loader checks) and
 * the {@code .chain} file holds the fingerprint of the chain that made them ({@link #CHAIN_VERSION}, the slot scheme, the
 * push instance name and the versions the two tools print): a new compiler or a changed rule rebuilds. The reflection of an
 * up to date stage still goes through {@link ShaderRules}. The outputs of a shader that was deleted, or became legacy,
 * are removed, and so are those of a stage that fails to build.
 * <p>
 * Command line: {@code --sources DIR} (repeatable, a folder holding {@code resources/<lib>/data/...}), {@code --out DIR},
 * {@code --work DIR} (scratch files, default {@code <out>/../shader-build}), {@code --default-library LIB} (the
 * library of an include without {@code lib:}, default the library of the shader), {@code --force}. Exit code 1 when a
 * shader fails; every failure is printed first.
 */
public final class ShaderBuild {
	/** The name of the push constants uniform in the GL source. */
	public static final String PUSH_INSTANCE = "gale_push";
	/**
	 * The version of the chain, bumped by hand with every change of what the outputs contain without the source or the
	 * tools changing: the GL slot scheme ({@link GlSlots}, which is also part of the fingerprint), the push instance
	 * rename, the normalization of the reflection reader, the rules of {@link ShaderRules}.
	 */
	public static final String CHAIN_VERSION = "chain-2";
	private static final String FORMAT = "gale-shader-build-1\n";
	private static final String[] OUTPUT_SUFFIXES = { ".spv", ".refl.json", ".gl", ".chain" };
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final Pattern SOURCE_PATH = Pattern.compile("^resources/([^/]+)/data/(.+)$");

	/**
	 * What a run did.
	 * @param built stages compiled
	 * @param upToDate stages whose outputs were current
	 * @param legacy shaders skipped because they are not native
	 * @param failures one message per failure
	 */
	public record Result(int built, int upToDate, int legacy, List<String> failures) {
	}

	private ShaderBuild() {
	}

	/**
	 * Run the tool.
	 * @param args see the class comment
	 */
	public static void main(final String[] args) {
		final List<Path> sources = new ArrayList<>();
		Path out = null;
		Path work = null;
		String defaultLibrary = null;
		boolean force = false;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
				case "--sources" -> sources.add(Path.of(args[++i]));
				case "--out" -> out = Path.of(args[++i]);
				case "--work" -> work = Path.of(args[++i]);
				case "--default-library" -> defaultLibrary = args[++i];
				case "--force" -> force = true;
				default -> {
					System.err.println("shader-build: unknown argument " + args[i]);
					System.exit(2);
				}
			}
		}
		if (sources.isEmpty() || out == null) {
			System.err.println("usage: ShaderBuild --sources DIR [--sources DIR] --out DIR [--work DIR] [--default-library LIB] [--force]");
			System.exit(2);
		}
		final Path workDir = work != null ? work : out.toAbsolutePath().getParent().resolve("shader-build");
		final Result result;
		try {
			result = build(sources, out, workDir, defaultLibrary, force, System.out);
		} catch (final IllegalStateException e) {
			System.err.println("shader-build: " + e.getMessage());
			System.exit(1);
			return;
		}
		if (!result.failures().isEmpty()) {
			for (final String failure : result.failures()) {
				System.err.println("shader-build: " + failure);
			}
			System.err.println("shader-build: " + result.failures().size() + " shader(s) failed");
			System.exit(1);
		}
	}

	/**
	 * Build the native shaders of some source folders.
	 *
	 * @param sourceRoots folders holding {@code resources/<lib>/data/...} (a module's {@code src/resources})
	 * @param out where the outputs go (a module's {@code target/classes})
	 * @param work a folder for the scratch files
	 * @param defaultLibrary the library of an include without {@code lib:}, null for the library of the shader
	 * @param force build even when the outputs are current
	 * @param log where one line per stage is written
	 * @return what was done
	 * @throws IllegalStateException when native shaders exist and a tool is missing, or a file cannot be written
	 */
	public static Result build(final List<Path> sourceRoots, final Path out, final Path work, final String defaultLibrary,
			final boolean force, final PrintStream log) {
		final Map<String, Path> shaders = scan(sourceRoots);
		int legacy = 0;
		final Map<String, String> natives = new TreeMap<>();
		for (final Map.Entry<String, Path> entry : shaders.entrySet()) {
			final String text = read(entry.getValue());
			if (ShaderSources.isNative(text)) {
				natives.put(entry.getKey(), text);
			} else {
				legacy++;
			}
		}
		removeOrphans(out, natives.keySet(), log);
		final List<String> failures = new ArrayList<>();
		final Map<String, String> libraries = new HashMap<>();
		for (final String relative : new ArrayList<>(natives.keySet())) {
			final Matcher matcher = SOURCE_PATH.matcher(relative);
			if (matcher.matches()) {
				libraries.put(relative, defaultLibrary != null ? defaultLibrary : matcher.group(1));
			} else {
				natives.remove(relative);
				failures.add(relative.substring("resources/".length())
						+ ": a native shader must be under resources/<lib>/data/ (the DATA folder of a library) to be found by its Uri");
			}
		}
		if (natives.isEmpty()) {
			log.println("shader-build: no native shader in " + sourceRoots + " (" + legacy + " legacy)");
			return new Result(0, 0, legacy, failures);
		}
		final ShaderTools tools = ShaderTools.require();
		final String chain = chainFingerprint(tools);
		int built = 0;
		int upToDate = 0;
		final Map<String, StageReflection> reflections = new HashMap<>();
		for (final Map.Entry<String, String> entry : natives.entrySet()) {
			final String relative = entry.getKey();
			final String source = relative.substring("resources/".length());
			try {
				final String assembled = assemble(source, entry.getValue(), libraries.get(relative), sourceRoots);
				final String hash = sourceHash(assembled);
				final StageReflection current = force ? null : current(out, relative, hash, chain);
				if (current != null) {
					ShaderRules.check(current);
					reflections.put(relative, current);
					upToDate++;
					continue;
				}
				final StageReflection reflection = buildStage(tools, relative, source, assembled, hash, chain, out, work);
				reflections.put(relative, reflection);
				built++;
				log.println("shader-build: " + source + " -> .spv .refl.json .gl");
			} catch (final IllegalArgumentException | IllegalStateException e) {
				failures.add(source + ": " + e.getMessage());
				deleteOutputs(out, relative);
			}
		}
		for (final Map.Entry<String, StageReflection> entry : reflections.entrySet()) {
			final String relative = entry.getKey();
			if (!relative.endsWith("." + ShaderStage.VERTEX.extension())) {
				continue;
			}
			final String fragment = relative.substring(0, relative.length() - ShaderStage.VERTEX.extension().length()) + ShaderStage.FRAGMENT.extension();
			final StageReflection other = reflections.get(fragment);
			if (other != null) {
				try {
					ProgramLinker.link(entry.getValue(), other);
				} catch (final IllegalArgumentException e) {
					failures.add(e.getMessage());
				}
			}
		}
		log.println("shader-build: " + built + " built, " + upToDate + " up to date, " + legacy + " legacy shader(s) left alone");
		return new Result(built, upToDate, legacy, failures);
	}

	/**
	 * Fail now, with the way out, when the source folders hold native shaders and a tool of the build is missing: the
	 * check {@link ShaderCheck} runs before the compilation of a module, where {@link #build} would fail after it.
	 *
	 * @param sourceRoots folders holding {@code resources/<lib>/data/...} (a module's {@code src/resources})
	 * @throws IllegalStateException naming each missing tool, when a native shader exists; nothing otherwise
	 */
	public static void requireToolsForNativeShaders(final List<Path> sourceRoots) {
		for (final Path shader : scan(sourceRoots).values()) {
			if (ShaderSources.isNative(read(shader))) {
				ShaderTools.require();
				return;
			}
		}
	}

	/** Every .vert and .frag under the source roots, by path relative to its root ({@code resources/lib/data/...}). */
	private static Map<String, Path> scan(final List<Path> sourceRoots) {
		final Map<String, Path> shaders = new TreeMap<>();
		for (final Path root : sourceRoots) {
			final Path resources = root.resolve("resources");
			if (!Files.isDirectory(resources)) {
				continue;
			}
			try (Stream<Path> files = Files.walk(resources)) {
				files.filter(Files::isRegularFile).filter(file -> ShaderStage.ofFile(file.getFileName().toString()) != null)
						.forEach(file -> shaders.putIfAbsent(root.relativize(file).toString().replace('\\', '/'), file));
			} catch (final IOException e) {
				throw new IllegalStateException("cannot scan " + resources + ": " + e.getMessage(), e);
			}
		}
		return shaders;
	}

	/** What the outputs depend on besides the source: the chain version, the GL slot scheme, the push name and the tools. */
	private static String chainFingerprint(final ShaderTools tools) {
		return ShaderSources.hash(CHAIN_VERSION + "\nblocks " + GlSlots.BLOCKS_PER_SET + " units " + GlSlots.UNITS_PER_SET + " push " + PUSH_INSTANCE + "\n"
				+ tools.versions());
	}

	/** Delete the outputs of the shaders that are not native sources any more (deleted, renamed or made legacy). */
	private static void removeOrphans(final Path out, final Set<String> natives, final PrintStream log) {
		final Path resources = out.resolve("resources");
		if (!Files.isDirectory(resources)) {
			return;
		}
		final List<Path> orphans = new ArrayList<>();
		try (Stream<Path> files = Files.walk(resources)) {
			files.filter(Files::isRegularFile).forEach(file -> {
				final String relative = out.relativize(file).toString().replace('\\', '/');
				for (final String suffix : OUTPUT_SUFFIXES) {
					if (relative.endsWith(suffix) && ShaderStage.ofFile(relative.substring(0, relative.length() - suffix.length())) != null
							&& !natives.contains(relative.substring(0, relative.length() - suffix.length()))) {
						orphans.add(file);
						return;
					}
				}
			});
		} catch (final IOException e) {
			throw new IllegalStateException("cannot scan " + resources + ": " + e.getMessage(), e);
		}
		for (final Path orphan : orphans) {
			try {
				Files.delete(orphan);
			} catch (final IOException e) {
				throw new IllegalStateException("cannot delete the orphan output " + orphan + ": " + e.getMessage(), e);
			}
			log.println("shader-build: removed the output of a deleted shader: " + out.relativize(orphan));
		}
	}

	private static void deleteOutputs(final Path out, final String relative) {
		for (final String suffix : OUTPUT_SUFFIXES) {
			try {
				Files.deleteIfExists(out.resolve(relative + suffix));
			} catch (final IOException e) {
				// the failure of the stage is what gets reported
			}
		}
	}

	/**
	 * The hash written in the reflection file of a stage built from an assembled source: a loader that assembles the
	 * source again and finds another hash knows the build outputs are stale.
	 *
	 * @param assembled the source with its includes expanded
	 * @return {@code sha256:} and the digest
	 */
	public static String sourceHash(final String assembled) {
		return ShaderSources.hash(FORMAT + assembled);
	}

	private static String assemble(final String source, final String text, final String defaultLibrary, final List<Path> sourceRoots) {
		try {
			return ShaderIncludes.expand(text, includeResolver(defaultLibrary, sourceRoots));
		} catch (final IllegalArgumentException e) {
			throw new IllegalArgumentException("cannot assemble " + source + ": " + e.getMessage(), e);
		}
	}

	/**
	 * Include resolution of the build: {@code lib:path} is the file {@code resources/lib/data/path} of a source folder,
	 * else the same resource on the classpath (the libraries the module depends on).
	 */
	private static Function<String, String> includeResolver(final String defaultLibrary, final List<Path> sourceRoots) {
		return name -> {
			final String[] parts = ShaderIncludes.splitName(name, defaultLibrary);
			if (parts[0] == null) {
				return null;
			}
			final String resource = "resources/" + parts[0] + "/data/" + parts[1];
			for (final Path root : sourceRoots) {
				final Path file = root.resolve(resource);
				if (Files.isRegularFile(file)) {
					return read(file);
				}
			}
			try (InputStream stream = ShaderBuild.class.getClassLoader().getResourceAsStream(resource)) {
				return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
			} catch (final IOException e) {
				return null;
			}
		};
	}

	/** The reflection of a stage whose outputs are all there and were made from this source hash by this chain, null otherwise. */
	private static StageReflection current(final Path out, final String relative, final String hash, final String chain) {
		for (final String suffix : OUTPUT_SUFFIXES) {
			if (!Files.isRegularFile(out.resolve(relative + suffix))) {
				return null;
			}
		}
		if (!chain.equals(read(out.resolve(relative + ".chain")))) {
			return null;
		}
		try {
			final StageReflection stage = ReflectionJson.read(read(out.resolve(relative + ".refl.json")));
			return stage.sourceHash().equals(hash) ? stage : null;
		} catch (final IllegalArgumentException e) {
			return null;
		}
	}

	private static StageReflection buildStage(final ShaderTools tools, final String relative, final String source, final String assembled,
			final String hash, final String chain, final Path out, final Path work) {
		final ShaderStage stage = ShaderStage.ofFile(relative);
		final Path scratch = work.resolve(relative);
		try {
			Files.createDirectories(scratch.getParent());
			Files.writeString(scratch, assembled, StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new IllegalStateException("cannot write " + scratch + ": " + e.getMessage(), e);
		}
		final Path spirv = Path.of(scratch + ".spv");
		tools.compile(scratch, stage, spirv);
		final String json = tools.reflect(spirv, Path.of(scratch + ".json"));
		final StageReflection reflection = SpirvCrossReflection.read(json, stage, source, hash);
		ShaderRules.check(reflection);
		final Map<Long, Integer> slots = new HashMap<>();
		for (final SetLayout set : reflection.sets()) {
			for (final BindingLayout binding : set.bindings()) {
				slots.put(SpirvBindings.key(set.set(), binding.binding()), binding.glSlot());
			}
		}
		final Path remapped = Path.of(scratch + ".gl.spv");
		try {
			Files.write(remapped, SpirvBindings.remap(Files.readAllBytes(spirv), slots));
		} catch (final IOException e) {
			throw new IllegalStateException("cannot write " + remapped + ": " + e.getMessage(), e);
		}
		String glsl = tools.toGlsl(remapped, Path.of(scratch + ".gl"));
		final String pushName = pushInstance(json);
		if (pushName != null) {
			glsl = renamePushInstance(glsl, pushName, reflection.pushConstants());
		}
		try {
			final Path target = out.resolve(relative);
			Files.createDirectories(target.getParent());
			Files.copy(spirv, Path.of(target + ".spv"), StandardCopyOption.REPLACE_EXISTING);
			Files.writeString(Path.of(target + ".gl"), glsl, StandardCharsets.UTF_8);
			Files.writeString(Path.of(target + ".refl.json"), ReflectionJson.write(reflection), StandardCharsets.UTF_8);
			Files.writeString(Path.of(target + ".chain"), chain, StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new IllegalStateException("cannot write the outputs of " + relative + ": " + e.getMessage(), e);
		}
		return reflection;
	}

	/**
	 * Give the push constants variable of the GL source the same name in every stage ({@value #PUSH_INSTANCE}): the
	 * declaration {@code uniform Push NAME;} and the uses {@code NAME.member}, nothing else (a local variable or a
	 * member that happens to be spelled like the instance is not touched, or, for a member, refused).
	 *
	 * @param glsl the GL source of spirv-cross
	 * @param instance the name spirv-cross gave the variable (the instance name of the source, else {@code _NN})
	 * @param push the push constants block of the stage, null when there is none
	 * @return the source with the variable renamed
	 * @throws IllegalArgumentException when a member of the block has the name of the instance
	 * @throws IllegalStateException when the declaration is not found
	 */
	static String renamePushInstance(final String glsl, final String instance, final BlockLayout push) {
		if (instance.equals(PUSH_INSTANCE)) {
			return glsl;
		}
		if (push != null) {
			for (final BlockMember member : push.members()) {
				if (member.name().equals(instance)) {
					throw new IllegalArgumentException("the push constant member '" + member.name() + "' has the name of the block instance: rename the member"
							+ " or the instance (the GL backend renames the instance to " + PUSH_INSTANCE + ")");
				}
			}
		}
		final String quoted = Pattern.quote(instance);
		final Matcher declaration = Pattern.compile("(\\buniform\\s+\\w+\\s+)" + quoted + "(\\s*;)").matcher(glsl);
		if (!declaration.find()) {
			throw new IllegalStateException("the declaration of the push constants variable '" + instance + "' is not in the GL source of spirv-cross");
		}
		final String declared = declaration.replaceFirst("$1" + PUSH_INSTANCE + "$2");
		return Pattern.compile("(?<![\\w.])" + quoted + "(?=\\s*\\.)").matcher(declared).replaceAll(PUSH_INSTANCE);
	}

	/** The name SPIRV-Cross gives the push constants variable (an instance name of the source, else {@code _NN}). */
	private static String pushInstance(final String json) {
		try {
			final JsonNode push = MAPPER.readTree(json).path("push_constants");
			return push.size() == 0 ? null : push.get(0).path("name").asText(null);
		} catch (final IOException e) {
			return null;
		}
	}

	private static String read(final Path file) {
		try {
			return Files.readString(file, StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new IllegalStateException("cannot read " + file + ": " + e.getMessage(), e);
		}
	}
}
