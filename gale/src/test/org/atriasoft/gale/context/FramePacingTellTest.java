package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.atriasoft.gale.diag.FramePerf;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** What the context tells the frame monitor, and the frame limit against the refresh of the display from another thread. */
@Timeout(60)
class FramePacingTellTest {
	/** A context that records what it tells the frame monitor. */
	private static final class Recording extends GaleContext {
		final List<String> told = Collections.synchronizedList(new ArrayList<>());

		Recording() {
			super(new org.atriasoft.gale.GaleApplication() {
			}, new String[0]);
			setContext(this);
		}

		@Override
		public int run() {
			return 0;
		}

		@Override
		void tellFramePerf(final boolean vsync, final double displayHertz, final String limit) {
			this.told.add(vsync + "/" + displayHertz + "/" + limit);
		}
	}

	@Test
	void theFirstPacingIsToldEvenWhenItIsTheInitialStateAndAnUnchangedOneIsNot() {
		final Recording context = new Recording();
		context.setDisplayPacing(false, 0.0);
		assertEquals(List.of("false/0.0/" + FramePerf.LIMIT_DISPLAY), context.told, "vsync off, no rate, the display limit: the monitor says 'display' from the start");
		context.setDisplayPacing(false, 0.0);
		context.setFrameLimit(FrameLimit.display());
		assertEquals(1, context.told.size(), "nothing changed: nothing told");
		context.setFrameLimit(FrameLimit.fixed(120));
		assertEquals("false/0.0/", context.told.get(1));
		assertEquals(2, context.told.size());
	}

	@Test
	void aLimitSetBeforeTheWindowOpensIsToldAtOnce() {
		final Recording context = new Recording();
		context.setFrameLimit(FrameLimit.unlimited());
		assertEquals(List.of("false/0.0/" + FramePerf.LIMIT_UNLIMITED), context.told);
	}

	@Test
	void theRefreshOfTheDisplayNeverUndoesALimitSetFromAnotherThread() throws InterruptedException {
		for (int round = 0; round < 20; round++) {
			final Recording context = new Recording();
			final CountDownLatch started = new CountDownLatch(1);
			final AtomicBoolean stop = new AtomicBoolean();
			final Thread render = new Thread(() -> {
				started.countDown();
				int i = 0;
				while (!stop.get()) {
					context.setDisplayPacing(true, 60.0 + i++ % 2);
				}
			});
			render.start();
			started.await();
			final FrameLimit wanted = FrameLimit.fixed(30 + round);
			context.setFrameLimit(wanted);
			Thread.sleep(2);
			stop.set(true);
			render.join();
			assertEquals(wanted, context.getFrameLimit(), "round " + round + ": the once-a-second refresh must not put the old limit back");
		}
	}
}
