package org.atriasoft.gale.context;

/**
 * The shape of the mouse cursor over the window ({@code GaleApplication.setCursor}). The window shows the closest shape its
 * system has: the SDL
 * window maps each to one of the 20 cursors of the theme of the system that SDL3 names, hides the cursor for {@link #none} and draws
 * the two hands, the arrow that points left ({@link #leftArrow}), the arrow with an "i" ({@link #info}) and the arrow with a "?"
 * ({@link #help}) (see {@code SdlCursors}); the headless window shows nothing. The values are only ever added at the end.
 */
public enum Cursor {
	arrow, //  this is the normal arrow ...
	/** An arrow whose tip points left, the hotspot at the tip (drawn). */
	leftArrow,
	/** The usual arrow with a small "i" in a disc beside it (drawn). */
	info,
	destroy,
	/** The usual arrow with a "?" in a disc beside it (drawn). */
	help,
	cycle,
	spray,
	wait,
	text,
	crossHair,
	slideUpDown,      //!< change the position (slide) vertical
	slideLeftRight,   //!< change the position (slide) horizontal
	resizeUp,
	resizeDown,
	resizeLeft,
	resizeRight,
	cornerTopLeft,
	cornerTopRight,
	cornerButtomLeft,
	cornerButtomRight,
	none,
	/** The pointing hand over a link or a button. */
	pointer,
	/** The four-way arrow of something that moves. */
	move,
	/** The open hand: something that can be taken and dragged. */
	grab,
	/** The closed hand: something taken, being dragged. */
	grabbing,
	/** The circle with a bar: what is under the pointer cannot be used. */
	notAllowed,
	/** The double arrow of a vertical edge: its width changes (a column, a side panel). */
	resizeColumn,
	/** The double arrow of a horizontal edge: its height changes (a row, a top or bottom panel). */
	resizeRow,
	/** The diagonal double arrow from the top left to the bottom right (a top left or a bottom right corner). */
	resizeNwSe,
	/** The diagonal double arrow from the top right to the bottom left (a top right or a bottom left corner). */
	resizeNeSw
}
