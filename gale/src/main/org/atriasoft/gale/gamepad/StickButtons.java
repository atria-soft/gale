package org.atriasoft.gale.gamepad;

/**
 * A stick read as four buttons, for menus and for games played on the directional pad. gale has no dead-zone policy of its
 * own: this helper is the only one, and it is opt-in.
 * <p>
 * Each direction has a hysteresis: it turns on when the stick goes past {@code press} and turns off only when it comes
 * back under {@code release}, so a stick resting near the threshold does not flicker. Keep the previous result and give it
 * back at the next reading:
 *
 * <pre>
 * this.stick = StickButtons.read(state.axis(GamepadAxis.LEFT_X), state.axis(GamepadAxis.LEFT_Y), 0.5f, 0.3f, this.stick);
 * if (this.stick.up()) { ... }
 * </pre>
 *
 * Up is a negative y, as SDL gives it. The two axes are read apart: a diagonal turns on two directions.
 * @param up the stick is pushed up
 * @param down the stick is pushed down
 * @param left the stick is pushed left
 * @param right the stick is pushed right
 */
public record StickButtons(boolean up, boolean down, boolean left, boolean right) {
	/** Nothing pushed: the reading to start from. */
	public static final StickButtons NONE = new StickButtons(false, false, false, false);

	/**
	 * The directions of a stick.
	 * @param x the horizontal axis, -1 left to 1 right
	 * @param y the vertical axis, -1 up to 1 down
	 * @param press how far a direction must go to turn on, in ]0, 1]
	 * @param release how far back it must come to turn off, in [0, press[ (strictly under {@code press}: no hysteresis
	 *        without a gap)
	 * @param previous the previous reading, null for {@link #NONE}
	 * @return the new reading
	 * @throws IllegalArgumentException when the thresholds are not 0 &lt;= release &lt; press &lt;= 1
	 */
	public static StickButtons read(final float x, final float y, final float press, final float release, final StickButtons previous) {
		if (!(release >= 0.0f && release < press && press <= 1.0f)) {
			throw new IllegalArgumentException("thresholds must be 0 <= release < press <= 1: press=" + press + " release=" + release);
		}
		final StickButtons last = previous == null ? StickButtons.NONE : previous;
		final float px = Float.isNaN(x) ? 0.0f : x;
		final float py = Float.isNaN(y) ? 0.0f : y;
		return new StickButtons(StickButtons.held(-py, press, release, last.up()), StickButtons.held(py, press, release, last.down()),
				StickButtons.held(-px, press, release, last.left()), StickButtons.held(px, press, release, last.right()));
	}

	private static boolean held(final float toward, final float press, final float release, final boolean was) {
		return was ? toward > release : toward >= press;
	}
}
