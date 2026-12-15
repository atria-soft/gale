package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.VkGlobalFunctions;

/**
 * The Vulkan loader, opened by FFM (RENDER_VULKAN.md section 1.4): one symbol is looked for, {@code vkGetInstanceProcAddr};
 * every other function comes through it.
 */
public final class VulkanLoader {
	private static VkGlobalFunctions loaded;
	/** The libraries to try instead of those of the system, set by {@link #withLibraryNames} (tests only); null otherwise. */
	private static List<String> names;

	private VulkanLoader() {
	}

	/**
	 * Names of the loader library, tried in order.
	 * @param osName the value of {@code os.name}
	 * @return {@code libvulkan.so.1} on Linux (never {@code libvulkan.so}, a development link the Steam Linux Runtime does not
	 *         have), {@code vulkan-1.dll} on Windows, the loader then MoltenVK on macOS
	 */
	public static List<String> libraryNames(final String osName) {
		final String os = osName.toLowerCase(Locale.ROOT);
		if (os.startsWith("windows")) {
			return List.of("vulkan-1.dll");
		}
		if (os.startsWith("mac") || os.contains("darwin")) {
			return List.of("libvulkan.1.dylib", "libMoltenVK.dylib");
		}
		return List.of("libvulkan.so.1");
	}

	/**
	 * Open the loader and link the global functions, once per process: the library lives in the global arena and is never
	 * unloaded, so that closing an instance (or a device made after it was closed by mistake) never jumps into unmapped
	 * code. Thread safe.
	 * @return the global functions
	 * @throws RenderException when no loader is found
	 */
	public static synchronized VkGlobalFunctions load() {
		if (VulkanLoader.loaded == null) {
			VulkanLoader.loaded = VulkanLoader.open(Arena.global(), VulkanLoader.names != null ? VulkanLoader.names : VulkanLoader.libraryNames(System.getProperty("os.name", "")));
		}
		return VulkanLoader.loaded;
	}

	/**
	 * Run {@code action} with the loader looked for under other names and not yet opened, then put things back (the loader opened before is
	 * kept). It lets a test follow the real path of a machine without Vulkan, from the probe of the backend down to the library that is not
	 * found. The loader is global to the process, so the action holds its lock: no other thread opens it meanwhile.
	 * @param libraryNames the names to try
	 * @param action what to run
	 * @param <T> what it returns
	 * @return what {@code action} returns
	 */
	static synchronized <T> T withLibraryNames(final List<String> libraryNames, final Supplier<T> action) {
		final VkGlobalFunctions savedLoaded = VulkanLoader.loaded;
		final List<String> savedNames = VulkanLoader.names;
		VulkanLoader.loaded = null;
		VulkanLoader.names = libraryNames;
		try {
			return action.get();
		} finally {
			VulkanLoader.loaded = savedLoaded;
			VulkanLoader.names = savedNames;
		}
	}

	/**
	 * Open the first of the libraries that is there. A library that is not found (no {@code vulkan-1.dll} on a Windows without a Vulkan
	 * driver, which brings it into {@code System32}) is no crash: the failure names every library tried, and the probe of the Vulkan
	 * backend turns it into the reason for which the default choice takes OpenGL.
	 * @param arena the arena that owns the library
	 * @param names the names to try, in order
	 * @return the global functions
	 * @throws RenderException when none is found
	 */
	static VkGlobalFunctions open(final Arena arena, final List<String> names) {
		final List<String> tried = new ArrayList<>();
		for (final String name : names) {
			final SymbolLookup library;
			try {
				library = SymbolLookup.libraryLookup(name, arena);
			} catch (final IllegalArgumentException e) {
				tried.add(name + " (" + e.getMessage() + ")");
				continue;
			}
			final Optional<MemorySegment> symbol = library.find("vkGetInstanceProcAddr");
			if (symbol.isPresent()) {
				return new VkGlobalFunctions(symbol.get());
			}
			tried.add(name + " (no vkGetInstanceProcAddr)");
		}
		throw new RenderException("vulkan", "no Vulkan loader: " + String.join(", ", tried), "");
	}
}
