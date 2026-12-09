package org.atriasoft.gale.window.pick;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.atriasoft.gale.context.ColorPickResult;

/**
 * Hands a result to a consumer once: the first {@link #accept} wins, the others (a cancel after the answer, the answer after
 * a cancel) are dropped. Callable from any thread.
 */
public final class OneShot implements Consumer<ColorPickResult> {
	private final Consumer<ColorPickResult> target;
	private final AtomicBoolean done = new AtomicBoolean(false);

	/**
	 * Guard a consumer.
	 * @param target receives the first result
	 */
	public OneShot(final Consumer<ColorPickResult> target) {
		this.target = Objects.requireNonNull(target, "target");
	}

	@Override
	public void accept(final ColorPickResult result) {
		if (this.done.compareAndSet(false, true)) {
			this.target.accept(result);
		}
	}

	/**
	 * Whether a result was handed over.
	 * @return true when over
	 */
	public boolean isDone() {
		return this.done.get();
	}
}
