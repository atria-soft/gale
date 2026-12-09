package org.atriasoft.gale.window.pick;

import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;

/**
 * Tries the ways to pick in order: the first that is supported starts; if it ends with
 * {@link ColorPickResult.Status#UNSUPPORTED} the next one starts, and so on. Any other result (a color, a cancel, a
 * failure) is the result: a way that ran and failed is not retried by another, which would show a second picker to a user
 * who just closed the first.
 */
public final class ChainedScreenPicker implements ScreenPicker {
	private final List<ScreenPicker> pickers;

	/**
	 * Chain pickers.
	 * @param pickers the ways, preferred first
	 */
	public ChainedScreenPicker(final List<ScreenPicker> pickers) {
		this.pickers = List.copyOf(pickers);
	}

	@Override
	public boolean isSupported() {
		for (final ScreenPicker picker : this.pickers) {
			if (picker.isSupported()) {
				return true;
			}
		}
		return false;
	}

	@Override
	public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
		final OneShot once = new OneShot(onResult);
		final Run run = new Run(once);
		run.next(0);
		return run;
	}

	/** One pick under way: which way runs, and how to stop it. */
	private final class Run implements ColorPickHandle {
		private final OneShot once;
		private ColorPickHandle current = ColorPickHandle.NONE;
		/** The index of the way whose handle is {@link #current}: a later way's handle is never replaced by an earlier one. */
		private int currentIndex = -1;
		private boolean cancelled = false;

		Run(final OneShot once) {
			this.once = once;
		}

		void next(final int from) {
			for (int i = from; i < ChainedScreenPicker.this.pickers.size(); i++) {
				final ScreenPicker picker = ChainedScreenPicker.this.pickers.get(i);
				if (!picker.isSupported()) {
					continue;
				}
				final int following = i + 1;
				final ColorPickHandle handle = picker.pick(result -> {
					if (result.status() == ColorPickResult.Status.UNSUPPORTED) {
						next(following);
					} else {
						this.once.accept(result);
					}
				});
				remember(i, handle);
				return;
			}
			this.once.accept(ColorPickResult.unsupported());
		}

		/**
		 * Keep the handle of the way {@code index}, unless a later way already gave its own: a way that hands over (from
		 * its own thread, or at once inside {@code pick}) starts the next one before its {@code pick} returns, and the
		 * handle of the finished way must not replace the one of the way that runs.
		 */
		private void remember(final int index, final ColorPickHandle handle) {
			final boolean stop;
			synchronized (this) {
				if (index > this.currentIndex) {
					this.currentIndex = index;
					this.current = handle;
				}
				stop = this.cancelled;
			}
			if (stop) {
				handle.cancel();
			}
		}

		@Override
		public void cancel() {
			final ColorPickHandle handle;
			synchronized (this) {
				this.cancelled = true;
				handle = this.current;
			}
			handle.cancel();
			this.once.accept(ColorPickResult.cancelled());
		}
	}
}
