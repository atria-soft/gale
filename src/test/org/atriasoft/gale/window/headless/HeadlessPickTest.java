package org.atriasoft.gale.window.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The pick of a color anywhere on the screen, as the headless window plays it for the tests: the application starts it
 * through its context, a test answers it, and the result comes back once, on the thread of the application.
 */
@ExtendWith(FacadeModeGuard.class)
@Timeout(30)
class HeadlessPickTest {
	/** Runs one step per frame, then stops. */
	private static final class PickApplication extends GaleApplication {
		private final List<Consumer<GaleContext>> steps;
		private final List<ColorPickResult> results = new ArrayList<>();
		private final List<Thread> threads = new ArrayList<>();
		private ColorPickHandle handle = ColorPickHandle.NONE;
		private boolean supported;
		private int frame = 0;

		PickApplication(final List<Consumer<GaleContext>> steps) {
			this.steps = steps;
			setSize(new Vector2f(100, 100));
		}

		void start(final GaleContext context) {
			this.supported = context.isScreenPickSupported();
			this.handle = context.pickScreenColor(result -> {
				this.threads.add(Thread.currentThread());
				this.results.add(result);
			});
		}

		@Override
		public void onDraw(final GaleContext context) {
			if (this.frame < this.steps.size()) {
				this.steps.get(this.frame).accept(context);
				this.frame++;
				markDrawingIsNeeded();
				return;
			}
			context.stop(0);
		}
	}

	private static void run(final HeadlessWindow window, final PickApplication application) {
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
	}

	@Test
	void aPickedColorReachesTheApplicationOnceOnItsThread() {
		final HeadlessWindow window = new HeadlessWindow();
		window.simulatePickSupport(true);
		final Thread gui = Thread.currentThread();
		final PickApplication[] holder = new PickApplication[1];
		holder[0] = new PickApplication(List.of(context -> holder[0].start(context), context -> {
			assertTrue(window.isPickPending());
			window.simulatePick(new Color(0.25f, 0.5f, 1.0f, 0.3f));
		}, context -> {
			// one frame to let the result through the queue
		}));
		run(window, holder[0]);
		assertTrue(holder[0].supported);
		assertEquals(1, holder[0].results.size());
		final ColorPickResult result = holder[0].results.get(0);
		assertTrue(result.isPicked());
		assertEquals(new Color(0.25f, 0.5f, 1.0f, 1.0f), result.color());
		assertEquals(gui, holder[0].threads.get(0));
		assertFalse(window.isPickPending());
		assertThrows(IllegalStateException.class, () -> window.simulatePick(Color.BLACK));
	}

	@Test
	void aCancelLeavesNoColor() {
		final HeadlessWindow window = new HeadlessWindow();
		window.simulatePickSupport(true);
		final PickApplication[] holder = new PickApplication[1];
		holder[0] = new PickApplication(
				List.of(context -> holder[0].start(context), context -> window.simulatePickCancel(), context -> {
				}));
		run(window, holder[0]);
		assertEquals(1, holder[0].results.size());
		assertEquals(ColorPickResult.Status.CANCELLED, holder[0].results.get(0).status());
		assertEquals(Color.NONE, holder[0].results.get(0).color());
	}

	@Test
	void aFailureSaysWhy() {
		final HeadlessWindow window = new HeadlessWindow();
		window.simulatePickSupport(true);
		final PickApplication[] holder = new PickApplication[1];
		holder[0] = new PickApplication(List.of(context -> holder[0].start(context),
				context -> window.simulatePickFailure("the portal is gone"), context -> {
				}));
		run(window, holder[0]);
		assertEquals(1, holder[0].results.size());
		assertEquals(ColorPickResult.Status.FAILED, holder[0].results.get(0).status());
		assertEquals("the portal is gone", holder[0].results.get(0).message());
	}

	@Test
	void aWindowWithoutPickIsUnsupportedAtOnce() {
		final HeadlessWindow window = new HeadlessWindow();
		final PickApplication[] holder = new PickApplication[1];
		holder[0] = new PickApplication(List.of(context -> holder[0].start(context), context -> {
			assertFalse(window.isPickPending());
		}, context -> {
		}));
		run(window, holder[0]);
		assertFalse(holder[0].supported);
		assertEquals(1, holder[0].results.size());
		assertEquals(ColorPickResult.Status.UNSUPPORTED, holder[0].results.get(0).status());
	}

	@Test
	void theApplicationCancelsWithTheHandleAndTheLateAnswerIsDropped() {
		final HeadlessWindow window = new HeadlessWindow();
		window.simulatePickSupport(true);
		final PickApplication[] holder = new PickApplication[1];
		holder[0] = new PickApplication(List.of(context -> holder[0].start(context), context -> {
			holder[0].handle.cancel();
			holder[0].handle.cancel();
			assertFalse(window.isPickPending());
			assertThrows(IllegalStateException.class, () -> window.simulatePick(Color.WHITE));
		}, context -> {
		}));
		run(window, holder[0]);
		assertEquals(1, holder[0].results.size());
		assertEquals(ColorPickResult.Status.CANCELLED, holder[0].results.get(0).status());
	}

	@Test
	void aSecondPickCancelsTheFirst() {
		final HeadlessWindow window = new HeadlessWindow();
		window.simulatePickSupport(true);
		final PickApplication[] holder = new PickApplication[1];
		holder[0] = new PickApplication(List.of(context -> holder[0].start(context), context -> holder[0].start(context),
				context -> window.simulatePick(Color.WHITE), context -> {
				}));
		run(window, holder[0]);
		assertEquals(2, holder[0].results.size());
		assertEquals(ColorPickResult.Status.CANCELLED, holder[0].results.get(0).status());
		assertTrue(holder[0].results.get(1).isPicked());
	}

	@Test
	void aClosedWindowHasNothingToPickWith() {
		final HeadlessWindow window = new HeadlessWindow();
		assertFalse(window.canPickScreenColor());
		final List<ColorPickResult> results = new ArrayList<>();
		window.pickScreenColor(results::add);
		assertEquals(List.of(ColorPickResult.unsupported()), results);
	}
}
