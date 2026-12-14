package org.atriasoft.gale.context;

/**
 * The family of the keyboard layout the operating system maps the keys to (lot S4W.1, doc/PACKAGING_S4W.md section 4.3): what the
 * letters on the physical keys Q, W, Y and Z type. A game uses it to preselect the keys that move the player ({@code ZQSD} on an AZERTY
 * keyboard, {@code WASD} on the others); it never decides alone, the player's own pressed key does.
 */
public enum KeyboardLayout {
	/** The key Q types {@code a} and the key W types {@code z}: the French and the Belgian layouts. */
	AZERTY,
	/** The key Y types {@code z} and the key Z types {@code y}: the German, Swiss, Czech and similar layouts. */
	QWERTZ,
	/** The key Q types {@code q} and the key W types {@code w}: the English layouts and most of the others. */
	QWERTY,
	/** The window cannot tell: no window system that knows (headless), another alphabet, Dvorak or the like, or the window is not open. */
	UNKNOWN
}
