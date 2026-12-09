package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Canvas;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

import org.junit.jupiter.api.Test;

/**
 * Tab reaches the key listener of the canvas: the keyboard focus manager of AWT, which every key goes through before
 * the listeners of the component that has the focus, consumes the keys of its focus traversal (no window needed).
 */
class FocusTraversalKeysTest {
	private static final int SHIFT = InputEvent.SHIFT_DOWN_MASK;
	private static final int CTRL = InputEvent.CTRL_DOWN_MASK;

	/** Whether AWT consumes a press of Tab, with these modifiers, for the component that has the focus. */
	private static boolean consumedByAwt(final Component component, final int modifiers) {
		final KeyEvent event = new KeyEvent(component, KeyEvent.KEY_PRESSED, 0L, modifiers, KeyEvent.VK_TAB, '\t');
		KeyboardFocusManager.getCurrentKeyboardFocusManager().processKeyEvent(component, event);
		return event.isConsumed();
	}

	@Test
	void awtKeepsTabToMoveItsFocus() {
		final Canvas canvas = new Canvas();
		assertTrue(consumedByAwt(canvas, 0));
		assertTrue(consumedByAwt(canvas, SHIFT));
		assertTrue(consumedByAwt(canvas, CTRL));
	}

	@Test
	void theCanvasLetsTabReachItsListener() {
		final Canvas canvas = new Canvas();
		AwtWindow.deliverFocusTraversalKeys(canvas);
		assertFalse(consumedByAwt(canvas, 0));
		assertFalse(consumedByAwt(canvas, SHIFT));
		assertFalse(consumedByAwt(canvas, CTRL));
		assertFalse(consumedByAwt(canvas, CTRL | SHIFT));
	}
}
