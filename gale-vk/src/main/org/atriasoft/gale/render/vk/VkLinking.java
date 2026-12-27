package org.atriasoft.gale.render.vk;

import java.lang.foreign.FunctionDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkGlobalFunctions;
import org.atriasoft.gale.render.vk.ffi.VkInstanceFunctions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Links the signatures of the Vulkan functions ahead, on other threads ({@link Vk#linkAhead}): Java makes the code of a call at
 * its first function of a signature, some milliseconds for each of the forty of them, that the start of the window waits for
 * otherwise. It touches neither the loader nor a driver. A signature a thread is making when the main thread needs it is waited
 * for, not made twice (Java does it).
 */
final class VkLinking {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkLinking.class);
	private static final int THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
	private static final AtomicBoolean STARTED = new AtomicBoolean();

	/** A signature, and whether its functions are linked as critical. */
	private record Signature(FunctionDescriptor descriptor, boolean critical) {
	}

	private VkLinking() {
	}

	/**
	 * Begin, once per program; does not wait.
	 * @param criticalCommands how the vkCmd* functions will be linked: as critical but under the debug mode
	 */
	static void start(final boolean criticalCommands) {
		if (!VkLinking.STARTED.compareAndSet(false, true)) {
			return;
		}
		final AtomicInteger next = new AtomicInteger();
		for (int i = 0; i < VkLinking.THREADS; i++) {
			final Thread thread = new Thread(() -> VkLinking.link(next, criticalCommands), "gale-vk-linking");
			thread.setDaemon(true);
			thread.start();
		}
	}

	/** The signatures in the order the start asks for them. */
	private static List<Signature> signatures(final boolean criticalCommands) {
		final List<Signature> out = new ArrayList<>();
		for (final List<FunctionDescriptor> some : List.of(VkGlobalFunctions.signatures(), VkInstanceFunctions.signatures(), VkDeviceFunctions.signatures())) {
			for (final FunctionDescriptor descriptor : some) {
				out.add(new Signature(descriptor, false));
			}
		}
		for (final FunctionDescriptor descriptor : VkDeviceFunctions.commandSignatures()) {
			out.add(new Signature(descriptor, criticalCommands));
		}
		return out.stream().distinct().toList();
	}

	private static void link(final AtomicInteger next, final boolean criticalCommands) {
		try {
			final List<Signature> all = VkLinking.signatures(criticalCommands);
			for (int i = next.getAndIncrement(); i < all.size(); i = next.getAndIncrement()) {
				Vk.linkAhead(all.get(i).descriptor(), all.get(i).critical());
			}
		} catch (final RuntimeException | LinkageError e) {
			// the main thread meets it as well, where it is told
			LOGGER.debug("The Vulkan functions are not linked ahead", e);
		}
	}
}
