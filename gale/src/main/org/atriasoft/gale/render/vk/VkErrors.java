package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.DeviceLostException;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.Vk;

/** The VkResult of a call, as gale's exceptions (RENDER_VULKAN.md section 1.6). */
public final class VkErrors {
	private VkErrors() {
	}

	/**
	 * Throw unless the call succeeded.
	 * @param result what the call returned
	 * @param label label of the object the call was for ("vulkan" for the instance and the device)
	 * @param call name of the call, as in the messages ("vkCreateImage")
	 * @throws DeviceLostException for VK_ERROR_DEVICE_LOST
	 * @throws RenderException for any other result than VK_SUCCESS
	 */
	public static void check(final int result, final String label, final String call) {
		if (result == Vk.VK_SUCCESS) {
			return;
		}
		throw VkErrors.error(result, label, call);
	}

	/**
	 * The exception of a failed call.
	 * @param result what the call returned
	 * @param label label of the object the call was for
	 * @param call name of the call
	 * @return a DeviceLostException for VK_ERROR_DEVICE_LOST, else a RenderException naming the call and the result
	 */
	public static RenderException error(final int result, final String label, final String call) {
		if (result == Vk.VK_ERROR_DEVICE_LOST) {
			return new DeviceLostException(call + ": VK_ERROR_DEVICE_LOST", "");
		}
		return new RenderException(label, call + ": " + Vk.resultName(result), "");
	}
}
