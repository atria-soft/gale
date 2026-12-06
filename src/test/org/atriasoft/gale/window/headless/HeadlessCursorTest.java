package org.atriasoft.gale.window.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/** The headless window records the cursor shape the application asks for, so that a test can read it. */
@ExtendWith(FacadeModeGuard.class)
@Timeout(30)
class HeadlessCursorTest {
	/** Asks a shape at each frame and reads what the window holds at the next one. */
	private static final class CursorApplication extends GaleApplication {
		private final HeadlessWindow window;
		private final List<Cursor> asked;
		private final List<Cursor> seen = new ArrayList<>();
		private int frame = 0;

		CursorApplication(final HeadlessWindow window, final List<Cursor> asked) {
			this.window = window;
			this.asked = asked;
			setSize(new Vector2f(16, 16));
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.seen.add(this.window.cursor());
			if (this.frame < this.asked.size()) {
				setCursor(this.asked.get(this.frame));
				this.frame++;
				markDrawingIsNeeded();
				return;
			}
			context.stop(0);
		}
	}

	@Test
	void theWindowStartsWithTheArrow() {
		assertEquals(Cursor.arrow, new HeadlessWindow().cursor());
	}

	@Test
	void theShapeAskedReachesTheWindowAndStaysThere() {
		final HeadlessWindow window = new HeadlessWindow();
		final CursorApplication application = new CursorApplication(window, List.of(Cursor.text, Cursor.resizeColumn, Cursor.grabbing));
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		// each shape is on the window when the following frame draws: the request goes through the GUI thread's queue
		assertEquals(Cursor.grabbing, window.cursor());
		assertEquals(Cursor.grabbing, application.getCursor());
		assertEquals(Cursor.arrow, application.seen.get(0));
	}

	@Test
	void everyShapeIsKept() {
		final HeadlessWindow window = new HeadlessWindow();
		for (final Cursor cursor : Cursor.values()) {
			window.setCursor(cursor);
			assertEquals(cursor, window.cursor());
		}
	}

	@Test
	void noShapeIsRefused() {
		assertThrows(NullPointerException.class, () -> new HeadlessWindow().setCursor(null));
	}
}
