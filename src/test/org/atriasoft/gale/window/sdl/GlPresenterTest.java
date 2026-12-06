package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntPredicate;

import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.junit.jupiter.api.Test;

/**
 * What the SDL window adds around the frames under OpenGL (lot S1.4, doc/SDL_S1.md section 2.9): the swap interval set once per
 * value before a frame (a best effort that never retries nor fails), the swap of the buffers after a frame that drew and only then.
 * Nothing of SDL is loaded.
 */
class GlPresenterTest {
	/** The application: it draws when asked to, says what it did to a shared journal. */
	private static final class FakeDriver implements FrameDriver {
		final List<String> journal;
		boolean draws = true;
		boolean device = true;

		FakeDriver(final List<String> journal) {
			this.journal = journal;
		}

		@Override
		public void surfaceCreated() {
			this.journal.add("surfaceCreated");
		}

		@Override
		public boolean canDraw() {
			return this.device;
		}

		@Override
		public boolean drawFrame() {
			this.journal.add("draw");
			return this.draws;
		}

		@Override
		public void processEvents() {
			this.journal.add("events");
		}

		@Override
		public void waitForEvents(final long timeoutMs) {
			this.journal.add("wait " + timeoutMs);
		}

		@Override
		public long frameTimeMs() {
			return 16;
		}

		@Override
		public long frameTimeNanos() {
			return 16_666_667L;
		}

		@Override
		public boolean isStopRequested() {
			return false;
		}

		@Override
		public void frameFailed(final Throwable error) {
			this.journal.add("failed");
		}

		@Override
		public void shutdown(final RenderSurface surface) {
			this.journal.add("shutdown");
		}

		@Override
		public int finish() {
			return 7;
		}
	}

	@Test
	void theBuffersAreSwappedAfterAFrameThatDrewOnly() {
		final List<String> journal = new ArrayList<>();
		final FakeDriver driver = new FakeDriver(journal);
		final GlPresenter presenter = new GlPresenter(driver, () -> false, interval -> true, () -> 0, () -> journal.add("swap"));
		assertTrue(presenter.drawFrame());
		driver.draws = false;
		assertFalse(presenter.drawFrame());
		driver.draws = true;
		assertTrue(presenter.drawFrame());
		assertEquals(List.of("draw", "swap", "draw", "draw", "swap"), journal);
	}

	@Test
	void theIntervalIsSetBeforeTheFrameOncePerValue() {
		final List<String> journal = new ArrayList<>();
		final FakeDriver driver = new FakeDriver(journal);
		final AtomicBoolean vsync = new AtomicBoolean();
		final IntPredicate set = interval -> journal.add("interval " + interval);
		final GlPresenter presenter = new GlPresenter(driver, vsync::get, set, () -> 0, () -> journal.add("swap"));
		presenter.drawFrame();
		presenter.drawFrame();
		vsync.set(true);
		presenter.drawFrame();
		presenter.drawFrame();
		vsync.set(false);
		presenter.drawFrame();
		assertEquals(List.of("interval 0", "draw", "swap", "draw", "swap", "interval 1", "draw", "swap", "draw", "swap", "interval 0", "draw", "swap"),
				journal);
	}

	@Test
	void anIntervalTheContextCannotSetIsNotRetriedNorFatal() {
		final List<String> journal = new ArrayList<>();
		final int[] attempts = { 0 };
		final GlPresenter presenter = new GlPresenter(new FakeDriver(journal), () -> true, interval -> {
			attempts[0]++;
			return false;
		}, () -> 0, () -> journal.add("swap"));
		for (int i = 0; i < 5; i++) {
			assertTrue(presenter.drawFrame());
		}
		assertEquals(1, attempts[0]);
		assertEquals(5, journal.stream().filter("swap"::equals).count());
	}

	@Test
	void aNewContextStartsFromTheDefaultOfItsDriver() {
		final List<String> journal = new ArrayList<>();
		final int[] attempts = { 0 };
		final GlPresenter presenter = new GlPresenter(new FakeDriver(journal), () -> true, interval -> {
			attempts[0]++;
			return true;
		}, () -> 1, () -> { });
		presenter.drawFrame();
		presenter.surfaceCreated();
		presenter.drawFrame();
		assertEquals(2, attempts[0]);
	}

	@Test
	void withoutADeviceNothingIsSetNorSwapped() {
		final List<String> journal = new ArrayList<>();
		final FakeDriver driver = new FakeDriver(journal);
		driver.device = false;
		driver.draws = false;
		final GlPresenter presenter = new GlPresenter(driver, () -> true, interval -> {
			journal.add("interval");
			return true;
		}, () -> 0, () -> journal.add("swap"));
		assertFalse(presenter.canDraw());
		assertFalse(presenter.drawFrame());
		assertEquals(List.of("draw"), journal);
	}

	@Test
	void everythingElseGoesToTheApplication() {
		final List<String> journal = new ArrayList<>();
		final GlPresenter presenter = new GlPresenter(new FakeDriver(journal), () -> false, interval -> true, () -> 0, () -> { });
		presenter.processEvents();
		presenter.waitForEvents(5);
		presenter.frameFailed(new IllegalStateException());
		presenter.shutdown(null);
		assertEquals(List.of("events", "wait 5", "failed", "shutdown"), journal);
		assertEquals(16, presenter.frameTimeMs());
		assertEquals(16_666_667L, presenter.frameTimeNanos());
		assertFalse(presenter.isStopRequested());
		assertEquals(7, presenter.finish());
	}

	@Test
	void theSwapPacesTheLoopOnlyWhenTheContextConfirmsAnIntervalOfOne() {
		final AtomicBoolean vsync = new AtomicBoolean(true);
		final AtomicBoolean accepted = new AtomicBoolean(true);
		final int[] real = { 1 };
		final GlPresenter presenter = new GlPresenter(new FakeDriver(new ArrayList<>()), vsync::get, interval -> accepted.get(), () -> real[0], () -> { });
		assertFalse(presenter.blocking(), "nothing is known before the first frame");
		// the driver takes the interval and says so
		presenter.drawFrame();
		assertTrue(presenter.blocking());
		// the vertical sync goes off: an interval of 0 does not block
		vsync.set(false);
		real[0] = 0;
		presenter.drawFrame();
		assertFalse(presenter.blocking());
		// on again, the driver accepts the call but the context still says 0: the loop paces itself
		vsync.set(true);
		presenter.drawFrame();
		assertFalse(presenter.blocking());
		// a new context starts unknown
		real[0] = 1;
		presenter.surfaceCreated();
		presenter.drawFrame();
		assertTrue(presenter.blocking());
		presenter.surfaceCreated();
		assertFalse(presenter.blocking());
	}

	@Test
	void whereTheIntervalIsUnsupportedTheLoopPacesItself() {
		// Xvfb: SDL_GL_SetSwapInterval fails, the context stays at its default (which may even read 1)
		final GlPresenter presenter = new GlPresenter(new FakeDriver(new ArrayList<>()), () -> true, interval -> false, () -> 1, () -> { });
		for (int i = 0; i < 3; i++) {
			presenter.drawFrame();
			assertFalse(presenter.blocking());
		}
	}
}
