package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;

import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.window.CursorImages.Glyph;
import org.junit.jupiter.api.Test;

/** Each cursor of gale is a cursor of SDL's theme, the hidden cursor or a drawn hand, never nothing (lot S5.1, no SDL needed). */
class SdlCursorsTest {
	@Test
	void everyCursorIsASystemOneHiddenOrDrawn() {
		for (final Cursor cursor : Cursor.values()) {
			final int system = SdlCursors.system(cursor);
			final boolean named = system >= 0 && system < Sdl.SYSTEM_CURSOR_COUNT;
			final boolean hidden = system == SdlCursors.HIDDEN;
			final boolean drawn = system == SdlCursors.DRAWN;
			assertEquals(1, (named ? 1 : 0) + (hidden ? 1 : 0) + (drawn ? 1 : 0), cursor + " -> " + system);
			assertEquals(drawn, SdlCursors.glyph(cursor) != null, cursor + ": a glyph exactly for a drawn cursor");
		}
	}

	@Test
	void onlyTheHandsAndTheThreeArrowsAreDrawnAndNoneIsHidden() {
		final Set<Cursor> drawn = EnumSet.noneOf(Cursor.class);
		final Set<Cursor> hidden = EnumSet.noneOf(Cursor.class);
		for (final Cursor cursor : Cursor.values()) {
			if (SdlCursors.system(cursor) == SdlCursors.DRAWN) {
				drawn.add(cursor);
			}
			if (SdlCursors.system(cursor) == SdlCursors.HIDDEN) {
				hidden.add(cursor);
			}
		}
		assertEquals(EnumSet.of(Cursor.grab, Cursor.grabbing, Cursor.leftArrow, Cursor.info, Cursor.help), drawn);
		assertEquals(EnumSet.of(Cursor.none), hidden);
		assertEquals(Glyph.LEFT_ARROW, SdlCursors.glyph(Cursor.leftArrow));
		assertEquals(Glyph.INFO, SdlCursors.glyph(Cursor.info));
		assertEquals(Glyph.HELP, SdlCursors.glyph(Cursor.help));
		assertEquals(Sdl.SYSTEM_CURSOR_CROSSHAIR, SdlCursors.system(Cursor.destroy));
		assertEquals(Sdl.SYSTEM_CURSOR_CROSSHAIR, SdlCursors.system(Cursor.spray));
		assertEquals(Sdl.SYSTEM_CURSOR_PROGRESS, SdlCursors.system(Cursor.cycle));
		assertEquals(Glyph.GRAB, SdlCursors.glyph(Cursor.grab));
		assertEquals(Glyph.GRABBING, SdlCursors.glyph(Cursor.grabbing));
		assertNull(SdlCursors.glyph(Cursor.arrow));
		assertNotNull(SdlCursors.glyph(Cursor.grab));
	}

	@Test
	void everySystemCursorOfSdlStandsForAShapeOfGale() {
		final Set<Integer> used = new TreeSet<>();
		for (final Cursor cursor : Cursor.values()) {
			final int system = SdlCursors.system(cursor);
			if (system >= 0) {
				used.add(system);
			}
		}
		assertEquals(Sdl.SYSTEM_CURSOR_COUNT, used.size(), "the 20 cursors of SDL's theme: " + used);
	}

	@Test
	void theNaturalShapes() {
		assertEquals(Sdl.SYSTEM_CURSOR_TEXT, SdlCursors.system(Cursor.text));
		assertEquals(Sdl.SYSTEM_CURSOR_POINTER, SdlCursors.system(Cursor.pointer));
		assertEquals(Sdl.SYSTEM_CURSOR_MOVE, SdlCursors.system(Cursor.move));
		assertEquals(Sdl.SYSTEM_CURSOR_NOT_ALLOWED, SdlCursors.system(Cursor.notAllowed));
		assertEquals(Sdl.SYSTEM_CURSOR_NW_RESIZE, SdlCursors.system(Cursor.cornerTopLeft));
		assertEquals(Sdl.SYSTEM_CURSOR_SE_RESIZE, SdlCursors.system(Cursor.cornerButtomRight));
		assertEquals(Sdl.SYSTEM_CURSOR_EW_RESIZE, SdlCursors.system(Cursor.resizeColumn));
		assertEquals(Sdl.SYSTEM_CURSOR_EW_RESIZE, SdlCursors.system(Cursor.slideLeftRight));
		assertEquals(Sdl.SYSTEM_CURSOR_NS_RESIZE, SdlCursors.system(Cursor.resizeRow));
		assertEquals(Sdl.SYSTEM_CURSOR_NWSE_RESIZE, SdlCursors.system(Cursor.resizeNwSe));
		assertEquals(Sdl.SYSTEM_CURSOR_NESW_RESIZE, SdlCursors.system(Cursor.resizeNeSw));
		assertEquals(Sdl.SYSTEM_CURSOR_PROGRESS, SdlCursors.system(Cursor.cycle));
		assertEquals(Sdl.SYSTEM_CURSOR_WAIT, SdlCursors.system(Cursor.wait));
	}
}
