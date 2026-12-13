package org.atriasoft.gale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * No test touches a real GPU (gale's CLAUDE.md: "Never the NVIDIA driver in a check"). Since lot R6bis a gale application started
 * without {@code -Dgale.backend} probes Vulkan first, which loads every driver installed (the Radeon's, the NVIDIA's): a test that
 * starts one, in its own JVM or in a child, must find lavapipe alone. The guard is the environment of the test JVMs, set by the
 * surefire configuration of the pom ({@code VK_DRIVER_FILES} to the lavapipe file, the implicit layers off), which the processes the
 * tests start inherit. A missing file leaves the loader no driver at all: the probe finds no device and the default takes OpenGL.
 * This test checks the pom (a surefire configuration without the guard fails the build), the environment of this JVM, and that no
 * test source empties the environment of a child.
 */
class GpuGuardTest {
	private static final Pattern SUREFIRE = Pattern.compile("<artifactId>maven-surefire-plugin</artifactId>(.*?)</plugin>", Pattern.DOTALL);
	private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
	private static final Pattern PROPERTY = Pattern.compile("<gale\\.test\\.vk\\.icd>([^<]*)</gale\\.test\\.vk\\.icd>");
	private static final Pattern CLEARED = Pattern.compile("environment\\(\\)\\s*\\.clear\\(\\)");
	private static final List<String> MODULES = List.of("gale", "gale-null", "gale-vk", "gale-gl");
	private static final String DRIVER = "<VK_DRIVER_FILES>${gale.test.vk.icd}</VK_DRIVER_FILES>";
	private static final String LAYERS = "<VK_LOADER_LAYERS_DISABLE>~implicit~</VK_LOADER_LAYERS_DISABLE>";
	/** The variables of the user's environment that add a driver or a layer to the loader: the test JVMs must not see them. */
	private static final List<String> EXCLUDED = List.of("VK_ADD_DRIVER_FILES", "VK_ICD_FILENAMES", "VK_INSTANCE_LAYERS", "VK_LOADER_LAYERS_ENABLE");

	/**
	 * What is wrong with the surefire configuration of a pom.
	 * @param pom the text of the pom
	 * @return the problems, empty when the configuration holds the guard
	 */
	static List<String> problems(final String pom) {
		final String text = GpuGuardTest.COMMENT.matcher(pom).replaceAll("");
		final List<String> found = new ArrayList<>();
		final Matcher plugin = GpuGuardTest.SUREFIRE.matcher(text);
		if (!plugin.find()) {
			found.add("no maven-surefire-plugin: the test JVMs run without the guard");
		} else {
			final String block = plugin.group(1);
			if (!block.replaceAll("\\s+", "").contains(GpuGuardTest.DRIVER)) {
				found.add("the surefire configuration does not set VK_DRIVER_FILES to ${gale.test.vk.icd}");
			}
			if (!block.replaceAll("\\s+", "").contains(GpuGuardTest.LAYERS)) {
				found.add("the surefire configuration does not turn the implicit layers off (VK_LOADER_LAYERS_DISABLE=~implicit~)");
			}
			for (final String name : GpuGuardTest.EXCLUDED) {
				if (!block.replaceAll("\\s+", "").contains("<excludedEnvironmentVariable>" + name + "</excludedEnvironmentVariable>")) {
					found.add("the surefire configuration does not exclude " + name + " (excludedEnvironmentVariables)");
				}
			}
		}
		final Matcher property = GpuGuardTest.PROPERTY.matcher(text);
		if (!property.find()) {
			found.add("the property gale.test.vk.icd is not defined");
		} else if (!Path.of(property.group(1).strip()).getFileName().toString().startsWith("lvp_icd")) {
			found.add("gale.test.vk.icd is not the file of lavapipe (lvp_icd*.json): " + property.group(1));
		}
		return found;
	}

	/**
	 * The test sources that empty the environment of a process they start (it would lose the guard).
	 * @param source the text of a source
	 * @return whether it does
	 */
	static boolean clearsEnvironment(final String source) {
		return GpuGuardTest.CLEARED.matcher(source).find();
	}

	@Test
	void theParentPomGuardsTheTestJvmsOfTheFourModules() throws IOException {
		final List<String> found = GpuGuardTest.problems(Files.readString(GpuGuardTest.parent().resolve("pom.xml"), StandardCharsets.UTF_8));
		assertTrue(found.isEmpty(), "pom.xml of gale-parent: " + found + " (every module inherits this configuration)");
	}

	@Test
	void noModuleOverridesTheGuardWithASurefireConfigurationOfItsOwn() throws IOException {
		for (final String module : GpuGuardTest.MODULES) {
			final String pom = GpuGuardTest.COMMENT.matcher(Files.readString(GpuGuardTest.parent().resolve(module).resolve("pom.xml"), StandardCharsets.UTF_8))
					.replaceAll("");
			final Matcher plugin = GpuGuardTest.SUREFIRE.matcher(pom);
			if (plugin.find()) {
				final String block = plugin.group(1).replaceAll("\\s+", "");
				assertTrue(block.contains(GpuGuardTest.DRIVER) && block.contains(GpuGuardTest.LAYERS) && GpuGuardTest.problems(plugin.group(0)).stream()
						.noneMatch(problem -> problem.contains("excludedEnvironmentVariables")),
						module + "/pom.xml configures surefire without the guard (it replaces the one of gale-parent)");
			}
		}
	}

	private static Path parent() {
		final Path here = Path.of("").toAbsolutePath();
		return Files.isDirectory(here.resolve("gale-null")) ? here : here.getParent();
	}

	@Test
	void theTestJvmSeesLavapipeAlone() {
		final String drivers = System.getenv("VK_DRIVER_FILES");
		assertNotNull(drivers, "VK_DRIVER_FILES is not set: run through Maven (its surefire configuration sets it), or export "
				+ "VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json, so that no gale application of a test probes a real GPU");
		assertTrue(Path.of(drivers).getFileName().toString().startsWith("lvp_icd"), "VK_DRIVER_FILES is not the file of lavapipe: " + drivers);
		assertTrue(System.getenv("VK_LOADER_LAYERS_DISABLE") != null && System.getenv("VK_LOADER_LAYERS_DISABLE").contains("~implicit~"),
				"the implicit layers of the drivers are not turned off (VK_LOADER_LAYERS_DISABLE=~implicit~)");
		assertEquals(null, System.getenv("GALE_VK_ALLOW_GPU"), "GALE_VK_ALLOW_GPU lets a check take a real GPU: never in a test");
		for (final String name : GpuGuardTest.EXCLUDED) {
			assertEquals(null, System.getenv(name), name + " of the user's environment adds a driver or a layer to the Vulkan loader: the pom must exclude it");
		}
	}

	@Test
	void noTestSourceEmptiesTheEnvironmentOfAChild() throws IOException {
		final List<String> found = new ArrayList<>();
		final List<Path> sources = new ArrayList<>();
		for (final String module : GpuGuardTest.MODULES) {
			try (Stream<Path> files = Files.walk(GpuGuardTest.parent().resolve(module).resolve("src").resolve("test"))) {
				sources.addAll(files.filter(path -> path.toString().endsWith(".java") && !path.getFileName().toString().equals("GpuGuardTest.java")).toList());
			}
		}
		for (final Path file : sources) {
			if (GpuGuardTest.clearsEnvironment(Files.readString(file, StandardCharsets.UTF_8))) {
				found.add(file.toString());
			}
		}
		assertTrue(found.isEmpty(), "a child process of a test must inherit the environment (the guard): " + found);
	}

	@Test
	void aPomWithoutTheGuardIsRefused() {
		assertFalse(GpuGuardTest.problems("<project><build><plugins></plugins></build></project>").isEmpty());
		assertFalse(GpuGuardTest.problems("<project><build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>"
				+ "<version>3</version></plugin></plugins></build></project>").isEmpty());
	}

	@Test
	void theGuardInACommentDoesNotCount() {
		final String guarded = GpuGuardTest.model("/usr/share/vulkan/icd.d/lvp_icd.json");
		assertEquals(List.of(), GpuGuardTest.problems(guarded));
		final String commented = guarded.replace("<environmentVariables>", "<!--").replace("</environmentVariables>", "-->");
		assertFalse(GpuGuardTest.problems(commented).isEmpty());
	}

	@Test
	void aDriverFileThatIsNotLavapipesIsRefused() {
		final List<String> found = GpuGuardTest.problems(GpuGuardTest.model("/usr/share/vulkan/icd.d/radeon_icd.json"));
		assertEquals(1, found.size(), found.toString());
		assertTrue(found.get(0).contains("radeon_icd.json"), found.get(0));
	}

	@Test
	void anEmptiedEnvironmentIsSeen() {
		assertTrue(GpuGuardTest.clearsEnvironment("builder.environment() .clear();"));
		assertFalse(GpuGuardTest.clearsEnvironment("builder.environment().remove(\"DISPLAY\");"));
	}

	@Test
	void aPomThatLetsTheUserAddADriverIsRefused() {
		final String guarded = GpuGuardTest.model("/usr/share/vulkan/icd.d/lvp_icd.json");
		final List<String> found = GpuGuardTest.problems(guarded.replace("<excludedEnvironmentVariable>VK_ADD_DRIVER_FILES</excludedEnvironmentVariable>", ""));
		assertEquals(1, found.size(), found.toString());
		assertTrue(found.get(0).contains("VK_ADD_DRIVER_FILES"), found.get(0));
	}

	private static String model(final String icd) {
		final StringBuilder excluded = new StringBuilder("<excludedEnvironmentVariables>");
		for (final String name : GpuGuardTest.EXCLUDED) {
			excluded.append("<excludedEnvironmentVariable>").append(name).append("</excludedEnvironmentVariable>");
		}
		excluded.append("</excludedEnvironmentVariables>");
		return "<project><properties><gale.test.vk.icd>" + icd + "</gale.test.vk.icd></properties><build><plugins><plugin>"
				+ "<artifactId>maven-surefire-plugin</artifactId><configuration><environmentVariables>" + GpuGuardTest.DRIVER + GpuGuardTest.LAYERS
				+ "</environmentVariables>" + excluded + "</configuration></plugin></plugins></build></project>";
	}
}
