package org.atriasoft.gale.key;

public enum KeyStatus {
	unknown,
	down, // available on Keyboard too
	/** Keyboard: the auto-repeat of a held key. A held key gives one down, downRepeat while held, then one up. */
	downRepeat,
	move,
	pressSingle,
	pressDouble,
	pressTriple,
	pressQuad,
	pressQuint,
	up, // available on Keyboard too
	/**
	 * Never sent: an auto-repeat is never a release (a held key gives one down, downRepeat while held, then one up).
	 * @deprecated kept only so that code naming it still compiles
	 */
	@Deprecated
	upRepeat,
	upAfter, // mouse input & finger input this appear after the single event (depending on some case...)
	enter,
	leave,
	abort, // Appear when an event is tranfert betwwen widgets (the widget which receive this has lost the events)
	transfer // Appear when an event is tranfert betwwen widgets (the widget which receive this has receive the transfert of the event)
	;
	
	public static KeyStatus pressCount(final int i) {
		return switch (i) {
			case 1 -> pressSingle;
			case 2 -> pressDouble;
			case 3 -> pressTriple;
			case 4 -> pressQuad;
			case 5 -> pressQuint;
			default -> unknown;
		};
	}
}
