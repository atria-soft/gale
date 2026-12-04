package org.atriasoft.gale.render.vk;

import java.util.List;

import org.atriasoft.gale.render.RenderDevice;

/**
 * Not a unit test: the validation messages of the Vulkan device an application runs on, for the checks outside this package
 * (ApiCheckRun under {@code tools/render-api-check.sh --backend vulkan}). Taken while the device is open, read once
 * {@code Gale.run} returned: the messenger keeps its counts after the instance is closed, so the messages of the whole run
 * are seen, its destruction included.
 */
public final class VkValidationWatch {
	/** The loader's note on the implicit layers the scripts turn off (VK_LOADER_LAYERS_DISABLE): not a problem. */
	private static final String LOADER_FILTER = "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'";

	private final VkDebugMessenger messenger;

	private VkValidationWatch(final VkDebugMessenger messenger) {
		this.messenger = messenger;
	}

	/**
	 * Watch the validation of a device.
	 * @param device the device of the application
	 * @return the watch, null when the device is not a Vulkan one or has no messenger (without -Dgale.debug=true)
	 */
	public static VkValidationWatch of(final RenderDevice device) {
		if (!(device instanceof final VkRenderDevice vulkan) || vulkan.raw().instance().messenger() == null) {
			return null;
		}
		return new VkValidationWatch(vulkan.raw().instance().messenger());
	}

	/**
	 * The errors and warnings received, but the loader's notes on the layers turned off.
	 * @return them, the oldest first
	 */
	public List<String> problems() {
		return this.messenger.problems().stream().filter(problem -> !problem.contains(VkValidationWatch.LOADER_FILTER)).toList();
	}

	/**
	 * The information messages received.
	 * @return their number
	 */
	public int infoCount() {
		return this.messenger.infoCount();
	}
}
