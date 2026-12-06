package org.atriasoft.gale.window.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * A drag of another program simulated by the headless window reaches the application on its GUI thread, in order, with
 * its position and its content; the answer of the application reaches the window.
 */
@ExtendWith(FacadeModeGuard.class)
@Timeout(30)
class HeadlessDropTest {
	/** One step of the drag per frame; the application refuses the drag where x is past 50. */
	private static final class DropApplication extends GaleApplication {
		private final HeadlessWindow window;
		private final List<Runnable> steps;
		private final List<String> seen = new ArrayList<>();
		private final List<Boolean> answers = new ArrayList<>();
		private final List<Thread> threads = new ArrayList<>();
		private DropData dropped = null;
		private int frame = 0;

		DropApplication(final HeadlessWindow window, final List<Runnable> steps) {
			this.window = window;
			this.steps = steps;
			setSize(new Vector2f(100, 100));
		}

		@Override
		public void onExternalDrag(final DragStatus status, final Vector2f pos, final DropData data) {
			this.threads.add(Thread.currentThread());
			this.seen.add(status + " " + (int) pos.x() + "," + (int) pos.y() + " " + data.kind());
			if (status == DragStatus.DROP) {
				this.dropped = data;
			}
			getContext().acceptExternalDrop(pos.x() <= 50);
		}

		@Override
		public void onDraw(final GaleContext context) {
			if (this.frame > 0) {
				this.answers.add(this.window.isDropAccepted());
			}
			if (this.frame < this.steps.size()) {
				this.steps.get(this.frame).run();
				this.frame++;
				markDrawingIsNeeded();
				return;
			}
			context.stop(0);
		}

		private static GaleContext getContext() {
			return GaleContext.getContext();
		}
	}

	@Test
	void aDropOfFilesReachesTheApplication() {
		final HeadlessWindow window = new HeadlessWindow();
		final List<Path> files = List.of(Path.of("/tmp/a.txt"), Path.of("/tmp/b.png"));
		final DropApplication application = new DropApplication(window, List.of(
				() -> window.simulateDrag(DragStatus.ENTER, new Vector2f(10, 20), DropData.SOME_FILES),
				() -> window.simulateDrag(DragStatus.OVER, new Vector2f(80, 20), DropData.SOME_FILES),
				() -> window.simulateDrag(DragStatus.OVER, new Vector2f(30, 40), DropData.SOME_FILES),
				() -> window.simulateDrag(DragStatus.DROP, new Vector2f(30, 40), DropData.ofFiles(files))));
		final Thread gui = Thread.currentThread();
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("ENTER 10,20 FILES", "OVER 80,20 FILES", "OVER 30,40 FILES", "DROP 30,40 FILES"),
				application.seen);
		assertEquals(files, application.dropped.files());
		// the answers reach the window: taken, refused past x = 50, taken again
		assertEquals(List.of(true, false, true, true), application.answers);
		for (final Thread thread : application.threads) {
			assertEquals(gui, thread);
		}
	}

	@Test
	void aTextThatLeavesIsNotDropped() {
		final HeadlessWindow window = new HeadlessWindow();
		final DropApplication application = new DropApplication(window, List.of(
				() -> window.simulateDrag(DragStatus.ENTER, new Vector2f(5, 5), DropData.SOME_TEXT),
				() -> window.simulateDrag(DragStatus.LEAVE, new Vector2f(5, 5), DropData.SOME_TEXT)));
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("ENTER 5,5 TEXT", "LEAVE 5,5 TEXT"), application.seen);
		assertEquals(null, application.dropped);
	}

	@Test
	void theDataSaysWhatItCarries() {
		assertTrue(DropData.ofText("hello").isText());
		assertFalse(DropData.ofText("hello").isFiles());
		assertTrue(DropData.ofFiles(List.of(Path.of("/a"))).isFiles());
		assertEquals("", DropData.ofFiles(List.of()).text());
		assertThrows(NullPointerException.class, () -> DropData.ofText(null));
	}

	@Test
	void aClosedWindowTakesNoDrag() {
		assertThrows(IllegalStateException.class,
				() -> new HeadlessWindow().simulateDrag(DragStatus.ENTER, Vector2f.ZERO, DropData.SOME_FILES));
	}
}
