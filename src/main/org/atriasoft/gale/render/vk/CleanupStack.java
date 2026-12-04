package org.atriasoft.gale.render.vk;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * What a constructor has created so far, to be destroyed in the reverse order when a later step fails (a Vulkan object
 * made, then the next call throws: without this the object, and what owns its memory, leak). Push each destroyer right
 * after its creation, {@link #unwind} in the {@code catch}. A destroyer that throws does not stop the others: its exception
 * is attached to the failure as suppressed.
 */
final class CleanupStack {
	private record Step(String name, Runnable action) {
	}

	private final Deque<Step> steps = new ArrayDeque<>();

	/**
	 * Remember a destroyer.
	 * @param name what it destroys (for the suppressed exception)
	 * @param action the destruction
	 */
	void push(final String name, final Runnable action) {
		this.steps.push(new Step(name, action));
	}

	/**
	 * Run every destroyer, the last pushed first, and forget them.
	 * @param failure the exception being thrown, which receives what a destroyer throws as suppressed
	 */
	void unwind(final Throwable failure) {
		while (!this.steps.isEmpty()) {
			final Step step = this.steps.pop();
			try {
				step.action().run();
			} catch (final RuntimeException | Error e) {
				failure.addSuppressed(new IllegalStateException("cleanup of " + step.name() + " failed", e));
			}
		}
	}

	/**
	 * Number of destroyers waiting.
	 * @return the count
	 */
	int size() {
		return this.steps.size();
	}
}
