package org.atriasoft.gale.window.pick;

import java.util.function.Consumer;

import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;

/**
 * One way to pick a color anywhere on the screen: the portal of the desktop, an AWT {@code Robot}, ... The window chains them
 * ({@link ChainedScreenPicker}).
 */
public interface ScreenPicker {
	/**
	 * Whether this way may work here (cheap, no wait). A {@code true} is not a promise: the pick may still end with
	 * {@link ColorPickResult#unsupported()}, and the chain then tries the next way.
	 * @return true when worth trying
	 */
	boolean isSupported();

	/**
	 * Start a pick. Never blocks; {@code onResult} is called once, from any thread.
	 * @param onResult receives the result
	 * @return the handle that gives the pick up
	 */
	ColorPickHandle pick(Consumer<ColorPickResult> onResult);
}
