package org.atriasoft.gale;

import java.nio.file.Path;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.RenderSettings;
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
	 * This is the only one things the User might done in his main();
	 * @note To answare you before you ask the question, this is really simple:
	 *       Due to the fect that the current system is multiple-platform, you "main"
	 *       Does not exist in the android platform, then gale call other start
	 *       and stop function, to permit to have only one code
	 * @note The main can not be in the gale, due to the fact thet is an librairy
	 * @note The window and the render backend are chosen by {@code -Dgale.window} and {@code -Dgale.backend} (AWT and
	 *       OpenGL by default, see {@link org.atriasoft.gale.context.Backends}).
	 * @param application just created instance of the applicationo
	 * @param arg Standard argv
	 * @return the exit code of the application for a window that runs its loop here (headless), 0 for one that runs it on
	 *         its own thread (AWT, which ends the process itself)
	 * @throws GaleStartException when no window can be made (an unknown backend or window, no backend on the class path):
	 *             it is never a silent return, a caller that ignores the result still ends with a failure
	 */
	public static int run(final GaleApplication application, final String[] arg) {
		init();
		final GaleContext context;
		try {
			context = WindowContext.create(application, arg);
		} catch (final IllegalArgumentException ex) {
			throw new GaleStartException("Can not allocate the interface of the GUI: " + ex.getMessage(), ex);
		}
		return context.run();
	}

	private Gale() {}
}
