package org.atriasoft.gale.render.vk;

import java.util.List;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.GaleStartException;
import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.RenderBackendProvider;

/**
 * Not a unit test: the choice and the fallback of lot R6.8 in tools/vk-fallback-check.sh (RENDER_VULKAN.md sections 2 and 9),
 * with the real providers and the real Vulkan probe. The mode is the first argument:
 * <ul>
 * <li>{@code explicit}: {@code Gale.run} with the system properties of the command line ({@code -Dgale.backend=vulkan
 * -Dgale.window=headless}); prints the {@code GaleStartException} and exits 1 when the start is refused, 3 when the
 * application ran;</li>
 * <li>{@code implicit}: the default choice of R6bis, Vulkan above OpenGL (the real priorities),
 * no {@code -Dgale.backend}, the windows of gale (the default window of Vulkan is sdl when SDL3 loads); the choice only (OpenGL
 * cannot open a window without a display), the announcement goes through the log; a software device (lavapipe) is passed over for
 * OpenGL unless {@code -Dgale.vk.device} asks for it; prints {@code SELECTED backend=NAME window=NAME} and exits 0, 1 when the backend is not the expected one (second
 * argument, {@code gl} or {@code vulkan}; for vulkan the window is {@code headless}, which shows it off screen, unless a third
 * argument names one, {@code default} for none: the default window of Vulkan, {@code sdl}).</li>
 * </ul>
 */
public final class VkFallbackRun {
	private VkFallbackRun() {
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
		// the real providers, in the order of the real priorities: Vulkan (200) above OpenGL (100) since R6bis
		final List<RenderBackendProvider> backends = Backends.renderBackends();
		final String window;
		if (asked != null) {
			window = asked.equals("default") ? null : asked;
		} else {
			window = expected.equals(VkBackendProvider.NAME) ? "headless" : null;
		}
		// the real windows: without -Dgale.window, the sdl one is the default of Vulkan and of OpenGL when SDL3 loads and its video
		// starts (lots R6.7 and S5.4), else no window is a default and the choice is refused with the reason of SDL3
		final Backends.Selection selection;
		try {
			selection = Backends.select(null, window, backends, Backends.windowBackends());
		} catch (final IllegalArgumentException e) {
			// no window shows any API by default (SDL3 cannot open its video, and it is the only window since lot S5.6)
			System.out.println("NO-WINDOW " + e.getMessage());
			return 1;
		}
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
