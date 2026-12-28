package org.atriasoft.gale;

import java.nio.file.Path;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.function.Supplier;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.platform.Platform;
import org.atriasoft.gale.platform.Platforms;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderSettings;
import org.atriasoft.gale.window.WindowIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Gale {
	static final Logger LOGGER = LoggerFactory.getLogger(Gale.class);
	
	public static GaleContext getContext() {
		// TODO Auto-generated method stub
		return GaleContext.getContext();
	}

	/**
	 * get GALE version
	 * @return The string that describe gale version
	 */
	public static String getVersion() {
		return "J-0.5";
	}

	public static void init() {
		Uri.addLibrary("gale", Gale.class, "/resources/gale/");
	}

	/**
	 * Put the pipeline cache of the render backend in a folder of the application (a game under Steam keeps it in its own
	 * folder): call it before {@link #run}. Without it the cache folder of the platform is used; OpenGL ignores it.
	 * {@code -Dgale.vk.pipelineCache=off|FOLDER} wins over it (doc/RUNTIME.md).
	 * @param directory the folder, null for the platform's
	 */
	public static void setPipelineCacheDirectory(final Path directory) {
		RenderSettings.setPipelineCacheDirectory(directory);
	}

	/**
	 * The name of the application for the window manager: the X11 {@code WM_CLASS} of its windows, which groups them in the
	 * taskbar and matches the {@code StartupWMClass} of a {@code .desktop} file. Call it before {@link #run}: the class is read
	 * when the first window is made, and a later call changes nothing of the window already open. It is not the title.
	 * <p>
	 * The SDL3 window takes it as its application id ({@code SDL_HINT_APP_ID}, the {@code WM_CLASS} of X11 and the {@code app_id} of
	 * Wayland); no JVM option is needed. The headless window ignores it.
	 * @param name the name (for example {@code Showcase}); null or blank for the one SDL derives
	 */
	public static void setApplicationName(final String name) {
		WindowIdentity.applicationName(name);
	}

	/**
	 * The icon of the application, in the title bar and the taskbar: an SVG (drawn at 16, 32, 48, 64, 128 and 256 pixels) or
	 * a raster (PNG, scaled down to these sizes, never up). Call it before {@link #run} so the window opens with it;
	 * {@link GaleApplication#setIcon} changes it afterwards. A square picture is expected. Without a window that has an icon
	 * (headless) it does nothing.
	 * @param source the file, for example {@code Uri.valueOf("DATA:icon.svg")}; null for none
	 */
	public static void setIcon(final Uri source) {
		WindowIdentity.icon(source);
	}

	/**
	 * The window the application prefers, from a {@code main} that holds no {@link GaleApplication} to ask it of (a framework
	 * above gale, ewol, makes the application inside its own {@code run}); {@link GaleApplication#setPreferredWindow}, when the
	 * application asked, comes first. Call it before {@link #run}. The rules are the ones of
	 * {@link GaleApplication#setPreferredWindow}: {@code -Dgale.window} overrides it, and a window that cannot open here gives
	 * the default window of the API with one {@code WARN}, also when it fails to open after passing its probe. Set after
	 * {@link #run} chose the window it is ignored, with a {@code WARN}. It lasts for one run.
	 * @param window the name of the window ({@code sdl}, {@code headless}), null or blank for none
	 */
	public static void setPreferredWindow(final String window) {
		WindowIdentity.preferredWindow(window);
	}

	/**
	 * Whether the screen saver may start while the window is open, from a {@code main} that holds no {@link GaleApplication} to ask
	 * it of (ewol makes its own inside {@code Ewol.run}): the screen saver starts only when both this and
	 * {@link GaleApplication#setScreenSaverAllowed} allow it. True by default; a game says false. Call it before {@link #run}; it lasts
	 * for one run. Only the SDL window acts on it (lot S5.1).
	 * @param allowed false to stop the screen saver
	 */
	public static void setScreenSaverAllowed(final boolean allowed) {
		WindowIdentity.screenSaverAllowed(allowed);
	}

	/**
	 * Begin on other threads what {@link #run} will need and that depends on nothing: the render backend that
	 * {@code -Dgale.backend} names, or each one without it, links its native functions. Call it as early as possible in the main,
	 * before the application reads its own files; without it, the start does the same, later. It opens no window and no driver,
	 * and returns once the log is ready.
	 */
	public static void prepare() {
		// the log is set up here, by one thread: slf4j hands a stand-in to the others meanwhile
		LoggerFactory.getILoggerFactory();
		final String wanted = System.getProperty(Backends.BACKEND_PROPERTY, "").trim();
		final Thread thread = new Thread(() -> Gale.prepare(Backends::renderBackends, wanted), "gale-prepare");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * Prepare the backends one after the other. What fails is logged and nothing more: the start meets the same failure and says it to
	 * the application, or takes the next backend.
	 * @param backends gives the backends of the class path; a provider badly declared makes it throw
	 * @param wanted the name of the only one to prepare, empty for all
	 */
	static void prepare(final Supplier<List<RenderBackendProvider>> backends, final String wanted) {
		final List<RenderBackendProvider> found;
		try {
			found = backends.get();
		} catch (final ServiceConfigurationError | LinkageError | RuntimeException e) {
			LOGGER.warn("No render backend prepared ahead, their declaration cannot be read: {}", e.toString());
			return;
		}
		for (final RenderBackendProvider backend : found) {
			if (!wanted.isEmpty() && !backend.name().equalsIgnoreCase(wanted)) {
				continue;
			}
			try {
				backend.prepare();
			} catch (final LinkageError | RuntimeException e) {
				LOGGER.warn("The render backend {} is not prepared ahead: {}", backend.name(), e.toString());
			}
		}
	}

	/**
	 * This is the only one things the User might done in his main();
	 * @note To answare you before you ask the question, this is really simple:
	 *       Due to the fect that the current system is multiple-platform, you "main"
	 *       Does not exist in the android platform, then gale call other start
	 *       and stop function, to permit to have only one code
	 * @note The main can not be in the gale, due to the fact thet is an librairy
	 * @note The window and the render backend are chosen by {@code -Dgale.window} and {@code -Dgale.backend} (Vulkan in the
	 *       SDL3 window by default, OpenGL in the SDL3 window too as the automatic fallback, see {@link org.atriasoft.gale.context.Backends}; an
	 *       application that must stay in OpenGL sets {@code gale.backend=gl} when the property is absent, before this call).
	 * @param application just created instance of the applicationo
	 * @param arg Standard argv
	 * @return the exit code of the application for a window that runs its loop here (SDL3, headless)
	 * @throws GaleStartException when no window can be made (an unknown backend or window, no backend on the class path):
	 *             it is never a silent return, a caller that ignores the result still ends with a failure
	 */
	public static int run(final GaleApplication application, final String[] arg) {
		init();
		// the System: and Power: lines of the journal, before anything can crash (doc/RUNTIME.md, "Diagnostics")
		Diagnostics.logSystem();
		// the platform opens before the window and the render device (Steam wants it so for its overlay), and closes with the
		// application (GaleContext.operatingSystemShutdown), or here when no window opens
		try {
			Platforms.open();
		} catch (final IllegalArgumentException ex) {
			throw new GaleStartException("Can not open the platform: " + ex.getMessage(), ex);
		}
		final GaleContext context;
		try {
			context = WindowContext.create(application, arg);
		} catch (final IllegalArgumentException ex) {
			Platforms.close();
			throw new GaleStartException("Can not allocate the interface of the GUI: " + ex.getMessage(), ex);
		} catch (final RuntimeException | Error ex) {
			Platforms.close();
			throw ex;
		}
		return context.run();
	}

	/**
	 * The services of the platform the game runs on (achievements, overlay, user and language, device): the null platform, which
	 * does nothing, unless a module brings another and {@link #run} opened it (doc/PLATFORM_S2.md). Never null, never throws. It
	 * opens nothing: before {@link #run} opened the platform, and after the end of the application, it is the null platform.
	 * @return the platform
	 */
	public static Platform platform() {
		return Platforms.current();
	}

	private Gale() {}
}
