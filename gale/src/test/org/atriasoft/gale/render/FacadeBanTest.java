package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Ban on the facade that gale deleted (lot R4.6h of gale/doc/RENDER_R4_EDITORS.md): no source of the modules of gale (gale,
 * gale-null, gale-vk, gale-gl: doc/RENDER_R5.md), main or test, names it again. It replaces the ratchet that counted its uses down to 0. Comments, strings and text blocks are left out, imports are not:
 * a fully qualified name is found as well as an import. A name found here means a class that gale no longer has (the code would
 * not compile either): the draws go through the render API, {@code org.atriasoft.gale.render.RenderDevice}.
 */
class FacadeBanTest {
	/** The modules of gale, folders of the parent of this module. */
	private static final List<String> MODULES = List.of("gale", "gale-null", "gale-vk", "gale-gl");
	/** The source folders scanned in each module that has them. */
	private static final List<String> SOURCE_FOLDERS = List.of("src/main", "src/test");

	/** Anything of the package of the facade, written as an import or as a qualified name. */
	private static final Pattern BACKEND3D = Pattern.compile("org\\s*\\.\\s*atriasoft\\s*\\.\\s*gale\\s*\\.\\s*backend3d\\s*\\.");
	/** A member or a method reference of the facade class, or of the bridge to it. */
	private static final Pattern FACADE_CALL = Pattern.compile("(?<![\\w$])(?:OpenGL|GlInterop)(?:\\s*\\.|::)");
	/** The classes of the facade and of its resources, whatever way they are written. */
	private static final Pattern FACADE_CLASSES = Pattern.compile("(?<![\\w$.])(?:GlInterop|FacadeMode|GlFacadeDefaults|GlFacadeVertexArray|"
			+ "ResourceColored3DObject|ResourceProgram|ResourceShader|ResourceTexture|ResourceVirtualBufferObject|VertexArray)(?![\\w$])");
	/** The draw methods of the facade's resources. */
	private static final Pattern DRAW_CALLS = Pattern.compile("\\.\\s*(?:bindForRendering|unBindForRendering|renderArrays|getRendererId|getGLID)\\s*\\(");

	/**
	 * The code of a Java source: its comments, strings, text blocks and characters each become a space.
	 * @param source the source
	 * @return the code alone
	 */
	static String code(final String source) {
		final StringBuilder out = new StringBuilder(source.length());
		final int length = source.length();
		int i = 0;
		while (i < length) {
			final char c = source.charAt(i);
			if (source.startsWith("//", i)) {
				while (i < length && source.charAt(i) != '\n') {
					i++;
				}
				out.append(' ');
			} else if (source.startsWith("/*", i)) {
				final int end = source.indexOf("*/", i + 2);
				i = end < 0 ? length : end + 2;
				out.append(' ');
			} else if (source.startsWith("\"\"\"", i)) {
				final int end = source.indexOf("\"\"\"", i + 3);
				i = end < 0 ? length : end + 3;
				out.append(' ');
			} else if (c == '"' || c == '\'') {
				i++;
				while (i < length && source.charAt(i) != c && source.charAt(i) != '\n') {
					if (source.charAt(i) == '\\') {
						i++;
					}
					i++;
				}
				i++;
				out.append(' ');
			} else {
				out.append(c);
				i++;
			}
		}
		return out.toString();
	}

	/**
	 * What a source names of the facade.
	 * @param code the code of the source ({@link #code})
	 * @return the names found, one entry each, empty when the source is clean
	 */
	static List<String> bans(final String code) {
		final List<String> found = new ArrayList<>();
		for (final Pattern pattern : List.of(FacadeBanTest.BACKEND3D, FacadeBanTest.FACADE_CALL, FacadeBanTest.FACADE_CLASSES, FacadeBanTest.DRAW_CALLS)) {
			pattern.matcher(code).results().forEach(match -> found.add(match.group().replaceAll("\\s+", "")));
		}
		return found;
	}

	@Test
	void noSourceNamesTheFacade() throws IOException {
		final List<String> errors = new ArrayList<>();
		int files = 0;
		assertTrue(Files.isDirectory(Paths.get("../gale/src/main")), "the modules of gale are not around: " + Paths.get("..").toAbsolutePath());
		for (final String module : FacadeBanTest.MODULES) {
			for (final String folder : FacadeBanTest.SOURCE_FOLDERS) {
				final Path root = Paths.get("..", module, folder);
				if (!Files.isDirectory(root)) {
					continue;
				}
				try (Stream<Path> walk = Files.walk(root)) {
					for (final Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
						files++;
						final List<String> found = FacadeBanTest.bans(FacadeBanTest.code(Files.readString(file, StandardCharsets.UTF_8)));
						if (!found.isEmpty()) {
							errors.add(root.relativize(file) + " (" + module + "/" + folder + "): " + found);
						}
					}
				}
			}
		}
		assertTrue(files > 450, "the scan must see every module of gale, saw " + files + " files");
		assertTrue(errors.isEmpty(), "the facade of gale is gone, draw through the render API (org.atriasoft.gale.render.RenderDevice): " + errors);
	}

	@Test
	void commentsAndStringsAreNotScanned() {
		final String source = "// OpenGL.clear() GlInterop.glName\n/* org.atriasoft.gale.backend3d.OpenGL */ String s = \"OpenGL.x ResourceProgram\";";
		assertEquals(List.of(), FacadeBanTest.bans(FacadeBanTest.code(source)));
	}

	@Test
	void anImportAndAQualifiedNameAreFound() {
		assertFalse(FacadeBanTest.bans("import org.atriasoft.gale.backend3d.FrameCapture;").isEmpty());
		assertFalse(FacadeBanTest.bans("final org.atriasoft.gale.backend3d.PixelRect box = null;").isEmpty());
		assertFalse(FacadeBanTest.bans("org.atriasoft.gale.\n backend3d.\n OpenGL.clear();").isEmpty());
	}

	@Test
	void theCallsAndTheClassesAreFound() {
		assertFalse(FacadeBanTest.bans("OpenGL.clear();").isEmpty());
		assertFalse(FacadeBanTest.bans("final Runnable r = OpenGL::flush;").isEmpty());
		assertFalse(FacadeBanTest.bans("final int n = GlInterop.glName(t);").isEmpty());
		assertFalse(FacadeBanTest.bans("final ResourceColored3DObject o = null;").isEmpty());
		assertFalse(FacadeBanTest.bans("texture.bindForRendering(0);").isEmpty());
		assertFalse(FacadeBanTest.bans("FacadeMode.set(api);").isEmpty());
	}

	@Test
	void theResourcesThatStayAreNotBanned() {
		assertEquals(List.of(), FacadeBanTest.bans("ResourceTexture2 a; ResourceTextureFile b; ResourceTextureCubeMap c; ResourceVirtualArrayObject d;"));
		assertEquals(List.of(), FacadeBanTest.bans("final MyOpenGL.x y; final GlOpenGL z;"));
	}
}
