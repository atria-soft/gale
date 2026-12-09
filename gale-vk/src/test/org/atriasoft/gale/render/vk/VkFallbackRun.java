package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.GaleStartException;
import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.window.WindowBackend;

/**
 * Not a unit test: the choice and the fallback of lot R6.8 in tools/vk-fallback-check.sh (RENDER_VULKAN.md sections 2 and 9),
 * with the real providers and the real Vulkan probe. The mode is the first argument:
 * <ul>
 * <li>{@code explicit}: {@code Gale.run} with the system properties of the command line ({@code -Dgale.backend=vulkan
 * -Dgale.window=headless}); prints the {@code GaleStartException} and exits 1 when the start is refused, 3 when the
 * application ran;</li>
 * <li>{@code implicit}: what R6bis will do, Vulkan above OpenGL (priority 200 over the real provider, the others as declared),
 * no {@code -Dgale.backend}, the windows of gale (the default window of Vulkan is sdl when SDL3 loads); the choice only (OpenGL
 * cannot open a window without a display), the announcement goes through the log; prints {@code SELECTED backend=NAME window=NAME} and exits 0, 1 when the backend is not the expected one (second
 * argument, {@code gl} or {@code vulkan}; for vulkan the window is {@code headless}, which shows it off screen, unless a third
 * argument names one, {@code default} for none: the default window of Vulkan, {@code sdl}).</li>
 * </ul>
 */
public final class VkFallbackRun {
	private VkFallbackRun() {
	}

	/** The real Vulkan provider, preferred as it will be after R6bis. */
	private static final class PreferredVulkan implements RenderBackendProvider {
		private final VkBackendProvider real = new VkBackendProvider();

		@Override
		public String name() {
			return this.real.name();
		}

		@Override
		public int priority() {
			return 200;
		}

		@Override
		public RenderApi api() {
			return this.real.api();
		}

		@Override
		public String unavailable() {
			return this.real.unavailable();
		}

		@Override
		public RenderDevice create(final WindowBackend window) {
			return this.real.create(window);
		}
	}

	/** An application that draws nothing and stops at once. */
	private static final class QuietApplication extends GaleApplication {
		@Override
		public void onDraw(final GaleContext context) {
			context.stop();
		}
	}

	private static int explicit(final String[] args) {
		try {
			final int status = Gale.run(new QuietApplication(), args);
			System.out.println("RAN status=" + status);
			return 3;
		} catch (final GaleStartException e) {
			System.out.println("REFUSED " + e.getClass().getSimpleName() + ": " + e.getMessage());
			return 1;
		}
	}

	private static int implicit(final String expected, final String asked) {
		final List<RenderBackendProvider> backends = new ArrayList<>();
		for (final RenderBackendProvider backend : Backends.renderBackends()) {
			backends.add(backend.name().equals(VkBackendProvider.NAME) ? new PreferredVulkan() : backend);
		}
		backends.sort(Comparator.comparingInt(RenderBackendProvider::priority).reversed());
		final String window;
		if (asked != null) {
			window = asked.equals("default") ? null : asked;
		} else {
			window = expected.equals(VkBackendProvider.NAME) ? "headless" : null;
		}
		// the real windows: without -Dgale.window, the sdl one is the default of Vulkan when SDL3 loads (lot R6.7), else Vulkan is
		// skipped before any probe
		final Backends.Selection selection = Backends.select(null, window, backends, Backends.windowBackends());
		System.out.println("SELECTED backend=" + selection.backend().name() + " window=" + selection.window().name());
		return selection.backend().name().equals(expected) ? 0 : 1;
	}

	/**
	 * @param args the mode, then its argument
	 */
	public static void main(final String[] args) {
		final int status;
		if (args.length >= 2 && args[0].equals("implicit")) {
			status = VkFallbackRun.implicit(args[1], args.length >= 3 ? args[2] : null);
		} else if (args.length >= 1 && args[0].equals("explicit")) {
			status = VkFallbackRun.explicit(new String[0]);
		} else {
			System.err.println("usage: VkFallbackRun explicit | implicit gl|vulkan [WINDOW|default]");
			status = 2;
		}
		System.exit(status);
	}
}
