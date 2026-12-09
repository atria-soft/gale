package org.atriasoft.gale.context;

/**
 * A pick of a color that is under way ({@link GaleContext#pickScreenColor}): the application ends it with {@link #cancel()}.
 */
public interface ColorPickHandle {
	/** A handle of a pick that has nothing to cancel (nothing started, or already over). */
	ColorPickHandle NONE = () -> {
	};

	/**
	 * Give up the pick: whatever the platform shows is closed, and the application gets {@link ColorPickResult#cancelled()}
	 * unless it got another result already. Callable from any thread, more than once.
	 */
	void cancel();
}
