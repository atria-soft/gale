package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.RenderException;

/**
 * The objects that depend on an owner and must be closed before it (the devices of a Vulkan instance): the owner refuses
 * to close while one is alive, with a message that names them (vkDestroyInstance before vkDestroyDevice is invalid, and a
 * later device close would call into what the instance already released). Thread safe.
 */
final class LiveObjects {
	private final Map<Object, String> live = new LinkedHashMap<>();

	/**
	 * Register an object that depends on the owner.
	 * @param object the object (compared by identity)
	 * @param name what the message says of it
	 */
	synchronized void add(final Object object, final String name) {
		this.live.put(object, name);
	}

	/**
	 * Forget an object that was closed.
	 * @param object the object
	 */
	synchronized void remove(final Object object) {
		this.live.remove(object);
	}

	/**
	 * The names of the objects alive, in the order they were registered.
	 * @return a copy
	 */
	synchronized List<String> names() {
		return new ArrayList<>(this.live.values());
	}

	/**
	 * Refuse when an object is alive.
	 * @param owner what is closing, for the message
	 * @param label the label of the exception
	 * @throws RenderException naming the objects still alive
	 */
	synchronized void requireNone(final String owner, final String label) {
		if (!this.live.isEmpty()) {
			throw new RenderException(label, owner + " cannot be closed while " + String.join(", ", this.live.values())
					+ (this.live.size() == 1 ? " is" : " are") + " open: close the devices first, then the instance", "");
		}
	}
}
