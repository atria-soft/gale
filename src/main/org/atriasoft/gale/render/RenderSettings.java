package org.atriasoft.gale.render;

import java.nio.file.Path;

/**
 * What an application tells the render backends at start-up, before its device is made (before {@code Gale.run}): each backend
 * takes what concerns it, the others ignore it. Process wide, any thread; read when a device is made.
 */
public final class RenderSettings {
	private static volatile Path pipelineCacheDirectory;

	private RenderSettings() {
	}

	/**
	 * The folder of the pipeline cache on disk (Vulkan writes {@code <folder>/<pipelineCacheUUID>.bin} there; OpenGL and the null
	 * backend have no such cache and ignore it). A game under Steam gives a folder of its own; without it the cache folder of the
	 * platform is used. The system property {@code gale.vk.pipelineCache} ({@code off}, or a folder) wins over it.
	 * @param directory the folder, null for the platform's
	 */
	public static void setPipelineCacheDirectory(final Path directory) {
		RenderSettings.pipelineCacheDirectory = directory;
	}

	/**
	 * The folder the application gave for the pipeline cache.
	 * @return it, null when none was given (the platform's)
	 */
	public static Path pipelineCacheDirectory() {
		return RenderSettings.pipelineCacheDirectory;
	}
}
