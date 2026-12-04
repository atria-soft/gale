package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDebugUtilsLabelEXT;
import org.atriasoft.gale.render.vk.ffi.VkDebugUtilsMessengerCallbackDataEXT;
import org.atriasoft.gale.render.vk.ffi.VkDebugUtilsMessengerCreateInfoEXT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The callback of the debug messenger (RENDER_VULKAN.md section 1.6), an upcall: Vulkan calls it on the thread of the
 * faulty call, so the Java stack logged with each warning and error names the call of the API that caused it. It catches
 * everything (an exception out of an upcall kills the JVM) and counts the warnings and errors. The information messages
 * are logged at the debug level, those of the loader (its layers and drivers, many lines) at the trace level. With
 * {@code -Dgale.vk.validationFatal=true} the first error is thrown again by {@link #raiseIfFatal} at the return of the
 * call that caused it.
 */
public final class VkDebugMessenger {
	/** The system property that turns validation errors into exceptions (the checks). */
	public static final String FATAL_PROPERTY = "gale.vk.validationFatal";
	private static final Logger LOGGER = LoggerFactory.getLogger(VkDebugMessenger.class);
	private static final FunctionDescriptor CALLBACK = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
			ValueLayout.ADDRESS);
	/** Errors and warnings kept for {@link #problems()}. */
	private static final int KEPT_PROBLEMS = 1024;
	/** Information messages (not the loader's) kept for {@link #notes()}. */
	private static final int KEPT_NOTES = 64;
	/** The message id of the loader's messages. */
	private static final String LOADER = "Loader Message";

	private final MemorySegment stub;
	private final boolean fatal;
	private final AtomicInteger errors = new AtomicInteger();
	private final AtomicInteger warnings = new AtomicInteger();
	private final AtomicInteger infos = new AtomicInteger();
	private final List<String> problems = new ArrayList<>();
	private final List<String> notes = new ArrayList<>();
	private String pendingFatal;

	/**
	 * Make the callback.
	 * @param arena owns the upcall stub: it must outlive the messenger and the instance
	 */
	public VkDebugMessenger(final Arena arena) {
		this.fatal = Boolean.getBoolean(VkDebugMessenger.FATAL_PROPERTY);
		try {
			final MethodHandle target = MethodHandles.lookup()
					.findVirtual(VkDebugMessenger.class, "callback", MethodType.methodType(int.class, int.class, int.class, MemorySegment.class, MemorySegment.class))
					.bindTo(this);
			this.stub = Linker.nativeLinker().upcallStub(target, VkDebugMessenger.CALLBACK, arena);
		} catch (final NoSuchMethodException | IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * The create info of a messenger that calls this callback: warnings and errors, plus the information messages (the
	 * loader and the layer say which drivers, layers and settings they took; see the class). Also chained to the
	 * VkInstanceCreateInfo, so that vkCreateInstance and vkDestroyInstance are covered.
	 * @param allocator where
	 * @return the structure
	 */
	public MemorySegment createInfo(final SegmentAllocator allocator) {
		final MemorySegment info = VkDebugUtilsMessengerCreateInfoEXT.allocate(allocator);
		VkDebugUtilsMessengerCreateInfoEXT.messageSeverity(info, Vk.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT | Vk.VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT
				| Vk.VK_DEBUG_UTILS_MESSAGE_SEVERITY_INFO_BIT_EXT);
		VkDebugUtilsMessengerCreateInfoEXT.messageType(info, Vk.VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT | Vk.VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT
				| Vk.VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT);
		VkDebugUtilsMessengerCreateInfoEXT.pfnUserCallback(info, this.stub);
		return info;
	}

	/** Called by Vulkan. Never throws. */
	@SuppressWarnings("unused")
	private int callback(final int severity, final int types, final MemorySegment data, final MemorySegment userData) {
		try {
			final MemorySegment info = VkDebugUtilsMessengerCallbackDataEXT.of(data);
			final String id = Vk.string(VkDebugUtilsMessengerCallbackDataEXT.pMessageIdName(info));
			final String message = Vk.string(VkDebugUtilsMessengerCallbackDataEXT.pMessage(info));
			final String text = (id == null ? "" : "[" + id + "] ") + message + VkDebugMessenger.groups(info);
			if ((severity & Vk.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) != 0) {
				this.errors.incrementAndGet();
				this.keep(this.problems, VkDebugMessenger.KEPT_PROBLEMS, "ERROR " + text);
				VkDebugMessenger.LOGGER.error("Vulkan: {}", text, new Throwable("Java stack of the call"));
				synchronized (this.problems) {
					if (this.fatal && this.pendingFatal == null) {
						this.pendingFatal = text;
					}
				}
			} else if ((severity & Vk.VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT) != 0) {
				this.warnings.incrementAndGet();
				this.keep(this.problems, VkDebugMessenger.KEPT_PROBLEMS, "WARNING " + text);
				VkDebugMessenger.LOGGER.warn("Vulkan: {}", text, new Throwable("Java stack of the call"));
			} else if (VkDebugMessenger.LOADER.equals(id)) {
				this.infos.incrementAndGet();
				VkDebugMessenger.LOGGER.trace("Vulkan: {}", text);
			} else {
				this.infos.incrementAndGet();
				this.keep(this.notes, VkDebugMessenger.KEPT_NOTES, text);
				VkDebugMessenger.LOGGER.debug("Vulkan: {}", text);
			}
		} catch (final Throwable error) {
			try {
				VkDebugMessenger.LOGGER.error("the Vulkan debug callback failed", error);
			} catch (final Throwable ignored) {
				// nothing may leave an upcall
			}
		}
		return Vk.VK_FALSE;
	}

	/**
	 * The debug groups open in the command buffer a message comes from (CommandEncoder.pushDebugGroup), outermost first: the layer
	 * gives them apart from the text, which names the objects (their labels) but not where in the frame.
	 * @param info the callback data
	 * @return " [in debug group a > b]", empty when none is open
	 */
	private static String groups(final MemorySegment info) {
		final int count = VkDebugUtilsMessengerCallbackDataEXT.cmdBufLabelCount(info);
		if (count <= 0) {
			return "";
		}
		final MemorySegment labels = VkDebugUtilsMessengerCallbackDataEXT.pCmdBufLabels(info).reinterpret(count * VkDebugUtilsLabelEXT.SIZE);
		final StringBuilder text = new StringBuilder(" [in debug group ");
		// the layer lists the innermost group first
		for (int i = count - 1; i >= 0; i--) {
			text.append(Vk.string(VkDebugUtilsLabelEXT.pLabelName(VkDebugUtilsLabelEXT.at(labels, i))));
			if (i > 0) {
				text.append(" > ");
			}
		}
		return text.append(']').toString();
	}

	private void keep(final List<String> list, final int kept, final String text) {
		synchronized (this.problems) {
			if (list.size() == kept) {
				list.remove(0);
			}
			list.add(text);
		}
	}

	/**
	 * Throw the first validation error met since the last call, under {@code -Dgale.vk.validationFatal=true}.
	 * @param call the call that just returned
	 * @throws RenderException naming the call and the message
	 */
	public void raiseIfFatal(final String call) {
		final String text;
		synchronized (this.problems) {
			text = this.pendingFatal;
			this.pendingFatal = null;
		}
		if (text != null) {
			throw new RenderException("vulkan", call + " raised a validation error: " + text, "");
		}
	}

	/**
	 * Errors received.
	 * @return their number
	 */
	public int errorCount() {
		return this.errors.get();
	}

	/**
	 * Warnings received.
	 * @return their number
	 */
	public int warningCount() {
		return this.warnings.get();
	}

	/**
	 * Information messages received.
	 * @return their number
	 */
	public int infoCount() {
		return this.infos.get();
	}

	/**
	 * The last 1024 errors and warnings, each prefixed by its severity ("ERROR ", "WARNING "): beyond that the oldest are
	 * dropped, so a position in this list is not stable; count with {@link #errorCount} and {@link #warningCount}, which only
	 * grow.
	 * @return a copy, the oldest first
	 */
	public List<String> problems() {
		synchronized (this.problems) {
			return List.copyOf(this.problems);
		}
	}

	/**
	 * The last information messages that do not come from the loader (the validation layer says there what it checks).
	 * @return a copy, the oldest first
	 */
	public List<String> notes() {
		synchronized (this.problems) {
			return List.copyOf(this.notes);
		}
	}
}
