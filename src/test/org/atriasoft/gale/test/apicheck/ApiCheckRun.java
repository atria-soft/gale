package org.atriasoft.gale.test.apicheck;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.vk.VkValidationWatch;

/**
 * Not a unit test: the API mode of the render API check, through {@code Gale.run} on the backend and the window the
 * properties choose ({@code -Dgale.backend}, {@code -Dgale.window}; OpenGL in an AWT window by default, so under Xvfb for
 * {@code tools/render-api-check.sh}). Draws the grid of {@link RenderApiCheck} with the native twins of its programs (the
 * only ones a Vulkan device loads) through the frames gale opens, three of them (the ring regions are reused from the third),
 * and writes what the device holds at the end of the last as {@code api-mode.rgba} (raw RGBA, rows top-down, the format of
 * the {@code api.rgba} of {@link RenderApiCheck}) and {@code api-mode.png} in the folder given as first argument. Cell 7 shows
 * no draw of the facade here (there is none under Vulkan), the other cells must equal those of {@code api.rgba}. Prints
 * {@code api-mode-run: PASS} and exits with 0 when the run went through, 1 otherwise (at the end of the application: an AWT
 * window ends the process itself). Without a window ({@code -Dgale.window=headless}, the Vulkan run of
 * {@code render-api-check.sh --backend vulkan}) {@code Gale.run} returns once the device is closed: the verdict is given then,
 * and under {@code -Dgale.debug=true} on Vulkan it also requires 0 validation message from the whole run (the loader's notes on
 * the implicit layers the script turns off aside). The other arguments go to {@code Gale.run}.
 */
public final class ApiCheckRun {
	private static final int FRAMES = 3;
	/** The warning of a fragment output with no attachment (RENDER_VULKAN.md section 9.1, R6.5). */
	private static final String UNUSED_OUTPUT = "[Undefined-Value-ShaderOutputNotConsumed-DynamicRendering]";

	private ApiCheckRun() {
	}

	public static void main(final String[] args) throws IOException {
		final Path out = Path.of(args.length > 0 ? args[0] : "target/render-api-check/api-mode");
		Files.createDirectories(out);
		Gale.init();
		final AtomicReference<PixelData> window = new AtomicReference<>();
		final AtomicReference<ApiCheckApplication> running = new AtomicReference<>();
		final AtomicReference<VkValidationWatch> validation = new AtomicReference<>();
		final AtomicReference<Boolean> result = new AtomicReference<>();
		final boolean headless = "headless".equals(System.getProperty("gale.window"));
		// the capture is delivered before onDestroy at the latest (Frame.captureWindow contract), where the verdict reads it
		// an AWT window ends the process itself and Gale.run returns at once: the verdict is given when the application ends
		final ApiCheckApplication application = new ApiCheckApplication(ApiCheckRun.FRAMES, device -> {
			// a null device reads no shader: it is told what the programs are made of
			if (device instanceof NullDevice nullDevice) {
				ApiCheckReflections.register(nullDevice);
			}
			validation.set(VkValidationWatch.of(device));
		}, window::set, () -> {
			final boolean passed = ApiCheckRun.finish(out, running.get(), window.get());
			if (headless) {
				result.set(passed);
			} else {
				ApiCheckRun.verdict(passed);
			}
		});
		running.set(application);
		final int status = Gale.run(application, args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0]);
		if (!headless) {
			return;
		}
		// no window: Gale.run returned with the device and its instance closed
		boolean passed = status == 0 && Boolean.TRUE.equals(result.get());
		if (status != 0 || result.get() == null) {
			System.out.println("FAIL Gale.run ended with " + status + (result.get() == null ? ", the application did not end" : ""));
		}
		final VkValidationWatch watch = validation.get();
		if (watch != null) {
			final List<String> all = watch.problems();
			// the shadow pass of the grid draws with a colour program into a depth-only target, which the API allows (the colour
			// is dropped, as in OpenGL): the layer notes the unused output of each such draw, one per frame
			final List<String> problems = all.stream().filter(problem -> !problem.contains(ApiCheckRun.UNUSED_OUTPUT)).toList();
			final long unused = all.size() - problems.size();
			if (unused > ApiCheckRun.FRAMES) {
				System.out.println("FAIL " + unused + " warnings of an unused fragment output, one per frame (the shadow pass) expected");
				passed = false;
			}
			if (problems.isEmpty()) {
				System.out.println("validation: 0 message from the instance to its destruction (" + watch.infoCount() + " information messages; " + unused
						+ " warnings of the unused colour of the depth-only shadow pass set aside)");
			} else {
				System.out.println("FAIL " + problems.size() + " validation messages: " + problems);
				passed = false;
			}
		} else if (Boolean.getBoolean("gale.debug") && "vulkan".equals(System.getProperty("gale.backend"))) {
			System.out.println("FAIL no messenger under -Dgale.debug=true");
			passed = false;
		}
		ApiCheckRun.verdict(passed);
	}

	/** The verdict and the end of the process. */
	private static void verdict(final boolean passed) {
		System.out.println(passed ? "api-mode-run: PASS" : "api-mode-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}

	/**
	 * The end of the application: the files and the checks.
	 * @return whether they passed
	 */
	private static boolean finish(final Path out, final ApiCheckApplication application, final PixelData pixels) {
		boolean passed = true;
		try {
			if (application.failure() != null) {
				System.out.println("FAIL a frame of the grid failed: " + application.failure());
				passed = false;
			}
			if (application.framesDrawn() != ApiCheckRun.FRAMES || application.readbacks() != ApiCheckRun.FRAMES) {
				System.out.println("FAIL " + application.framesDrawn() + " frames drawn and " + application.readbacks()
						+ " readbacks read, " + ApiCheckRun.FRAMES + " expected");
				passed = false;
			}
			if (pixels == null) {
				System.out.println("FAIL the window was not captured");
				passed = false;
			} else if (pixels.format() != TextureFormat.RGBA8 || pixels.width() != RenderApiCheck.WIDTH
					|| pixels.height() != RenderApiCheck.HEIGHT) {
				System.out.println("FAIL the capture is " + pixels.width() + "x" + pixels.height() + " " + pixels.format() + ", "
						+ RenderApiCheck.WIDTH + "x" + RenderApiCheck.HEIGHT + " RGBA8 expected");
				passed = false;
			} else {
				Files.write(out.resolve("api-mode.rgba"), pixels.data());
				final BufferedImage image = new BufferedImage(RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT, BufferedImage.TYPE_INT_ARGB);
				image.setRGB(0, 0, RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT, RenderApiCheck.argb(pixels), 0, RenderApiCheck.WIDTH);
				ImageIO.write(image, "png", out.resolve("api-mode.png").toFile());
			}
		} catch (final IOException | RuntimeException ex) {
			ex.printStackTrace(System.out);
			passed = false;
		}
		return passed;
	}
}
