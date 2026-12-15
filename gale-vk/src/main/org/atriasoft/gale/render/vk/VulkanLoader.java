package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.VkGlobalFunctions;

/**
 * The Vulkan loader, opened by FFM (RENDER_VULKAN.md section 1.4): one symbol is looked for, {@code vkGetInstanceProcAddr};
 * every other function comes through it.
 */
public final class VulkanLoader {
	private static VkGlobalFunctions loaded;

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
			VulkanLoader.loaded = VulkanLoader.open(Arena.global(), VulkanLoader.libraryNames(System.getProperty("os.name", "")));
		}
		return VulkanLoader.loaded;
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
