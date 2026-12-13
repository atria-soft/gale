package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The frames of the render loop, on an injected clock: the Perf: window, its percentiles and verdict, the Hitch: lines, the session. */
class FramePerfTest {
	private static final long MS = 1_000_000L;
	/** 60 frames a second. */
	private static final long TARGET = 16_666_667L;

	private long now;
	private long gcMillis;
	/** The pause of the garbage collector during the next frame, milliseconds. */
	private long pauseNext;
	private final List<String> info = new ArrayList<>();
	private final List<String> debug = new ArrayList<>();

	private FramePerf perf(final FramePerf.Mode mode) {
		return new FramePerf(() -> this.now, () -> this.gcMillis, (isInfo, line) -> (isInfo ? this.info : this.debug).add(line), mode);
	}

	/**
	 * One turn that draws: the update, the draw (with a GPU wait and a compilation inside), the swap after it, then the wait of the
	 * loop up to the length of the frame.
	 */
	private void frame(final FramePerf perf, final long update, final long draw, final long gpuInDraw, final long compile, final long swap, final long total) {
		frameAt(perf, FramePerfTest.TARGET, update, draw, gpuInDraw, compile, swap, total);
	}

	/** {@link #frame} for a loop whose frame budget is {@code target}. */
	private void frameAt(final FramePerf perf, final long target, final long update, final long draw, final long gpuInDraw, final long compile, final long swap,
			final long total) {
		final long start = this.now;
		perf.turnBegin(target);
		this.gcMillis += this.pauseNext;
		this.pauseNext = 0;
		perf.updateBegin();
		this.now += update;
		perf.updateEnd();
		perf.drawBegin();
		this.now += draw;
		if (gpuInDraw > 0) {
			this.now += gpuInDraw;
			perf.gpuWait(gpuInDraw);
		}
		if (compile > 0) {
			this.now += compile;
			perf.compiled(compile);
		}
		perf.drawEnd(true);
		if (swap > 0) {
			this.now += swap;
			perf.gpuWait(swap);
		}
		this.now = Math.max(this.now, start + total);
	}

	private void frames(final FramePerf perf, final int count, final long update, final long draw, final long gpu, final long total) {
		for (int i = 0; i < count; i++) {
			frame(perf, update, draw, gpu, 0, 0, total);
		}
	}

	private List<String> perfLines(final List<String> lines) {
		return lines.stream().filter(line -> line.startsWith("Perf: ") && !line.startsWith("Perf: session")).toList();
	}

	@Test
	void aSteadySixtyFramesASecondIsSmoothAndLoggedAtDebugInTheMenus() {
		final FramePerf perf = perf(FramePerf.Mode.AUTO);
		frames(perf, 610, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 2 * FramePerfTest.MS, FramePerfTest.TARGET);
		assertTrue(this.info.isEmpty(), this.info.toString());
		final List<String> lines = perfLines(this.debug);
		assertEquals(1, lines.size(), this.debug.toString());
		final String line = lines.get(0);
		assertTrue(line.startsWith("Perf: app, 10.0 s, 600 frames, 60.0 fps (target 60), frame p50 16.7 / p95 16.7 / p99 16.7 / max 16.7 ms, 0 hitches over 33.3 ms;"),
				line);
		assertTrue(line.contains("per frame game 3.00, draw 4.00, GPU wait 2.00, GC 0.00, compile 0.00 ms; 0 shaders compiled, 0 swapchain remakes; verdict smooth"), line);
	}

	@Test
	void aMatchLogsAtInfo() {
		final FramePerf perf = perf(FramePerf.Mode.AUTO);
		perf.setActivity("match", true);
		frames(perf, 610, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, FramePerfTest.TARGET);
		assertEquals(1, perfLines(this.info).size(), this.info.toString());
		assertTrue(this.info.get(0).startsWith("Perf: match, "), this.info.get(0));
	}

	@Test
	void framesThatWaitForTheGpuAreGpuBound() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		// lavapipe: the fence and the present take most of a 33 ms frame
		frames(perf, 310, 2 * FramePerfTest.MS, 3 * FramePerfTest.MS, 28 * FramePerfTest.MS, 33 * FramePerfTest.MS);
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("30.3 fps") && line.endsWith("verdict GPU-bound"), line);
	}

	@Test
	void aSlowUpdateIsCpuBoundGameAndASlowDrawIsCpuBoundDraw() {
		final FramePerf game = perf(FramePerf.Mode.INFO);
		frames(game, 350, 25 * FramePerfTest.MS, 4 * FramePerfTest.MS, 1 * FramePerfTest.MS, 30 * FramePerfTest.MS);
		assertTrue(perfLines(this.info).get(0).endsWith("verdict CPU-bound game"), this.info.toString());
		this.info.clear();
		final FramePerf draw = perf(FramePerf.Mode.INFO);
		frames(draw, 350, 2 * FramePerfTest.MS, 25 * FramePerfTest.MS, 1 * FramePerfTest.MS, 30 * FramePerfTest.MS);
		assertTrue(perfLines(this.info).get(0).endsWith("verdict CPU-bound draw"), this.info.toString());
	}

	@Test
	void theSwapAfterTheFrameCountsAsGpuWaitNotAsDraw() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		for (int i = 0; i < 310; i++) {
			frame(perf, 2 * FramePerfTest.MS, 3 * FramePerfTest.MS, 0, 0, 28 * FramePerfTest.MS, 33 * FramePerfTest.MS);
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("game 2.00, draw 3.00, GPU wait 28.00") && line.endsWith("verdict GPU-bound"), line);
	}

	@Test
	void garbageCollectionPausesThatMakeHitchesAreGc() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		for (int i = 0; i < 620; i++) {
			if (i % 50 == 25) {
				// a pause of 70 ms inside the update: the pause is also in the game's time, the GC still wins
				this.pauseNext = 70;
				frame(perf, 73 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 0, 0, 80 * FramePerfTest.MS);
			} else {
				frame(perf, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 0, 0, FramePerfTest.TARGET);
			}
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.endsWith("verdict GC"), line);
		assertTrue(line.contains(" 12 hitches over 33.3 ms") || line.contains(" 11 hitches over 33.3 ms"), line);
	}

	@Test
	void compilationsWhilePlayingAreShaderCompileAndTheHitchLinesAreRateLimited() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		for (int i = 0; i < 400; i++) {
			// a pipeline of 150 ms every tenth frame: about 33 hitches in 10 s
			frame(perf, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, i % 10 == 0 ? 150 * FramePerfTest.MS : 0, 0, FramePerfTest.TARGET);
		}
		final int window = this.info.indexOf(perfLines(this.info).get(0));
		final List<String> hitches = this.info.subList(0, window).stream().filter(line -> line.startsWith("Hitch: ")).toList();
		assertEquals(FramePerf.MAX_HITCH_LINES, hitches.size(), "at most one a second, five a window: " + hitches);
		assertTrue(hitches.get(1).startsWith("Hitch: frame 41 took"), "frames 11, 21 and 31 came less than a second after frame 1: " + hitches.get(1));
		assertTrue(hitches.get(0).startsWith("Hitch: frame 1 took 157.0 ms (target 16.7 ms), mostly shader compile: game 3.0, draw 4.0, GPU wait 0.0, GC 0.0,"
				+ " compile 150.0 ms (1 shaders), 0 swapchain remakes"), hitches.get(0));
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains(" shaders compiled") && line.contains("verdict shader compile") && line.endsWith("long frames without their Hitch line"), line);
	}

	@Test
	void withTheVsyncOnTheWaitOfThePresentIsNoGpuWaitWhenTheCpuIsOverTheBudget() {
		// 9 ms of game and 9 ms of draw against a budget of 16.7 ms, then the wait for the next blank: 30 frames a second, and the CPU is the cause
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(true, 0.0);
		for (int i = 0; i < 310; i++) {
			frame(perf, 9 * FramePerfTest.MS, 9 * FramePerfTest.MS, 0, 0, 15 * FramePerfTest.MS, 33_333_333L);
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("30.0 fps (target 60, vsync on, display unknown)") && line.contains("GPU wait 15.00"), line);
		assertTrue(line.endsWith("verdict CPU-bound game"), line);
	}

	@Test
	void withTheVsyncOnAWaitFarBeyondAPeriodIsTheGpuEvenWhenTheCpuIsOverTheBudget() {
		// a software device: 30 ms of CPU and 700 ms of wait a frame; no display waits that long
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(true, 0.0);
		for (int i = 0; i < 20; i++) {
			frame(perf, 5 * FramePerfTest.MS, 25 * FramePerfTest.MS, 0, 0, 700 * FramePerfTest.MS, 730 * FramePerfTest.MS);
		}
		perf.sessionEnd();
		final String session = this.info.stream().filter(line -> line.startsWith("Perf: session")).findFirst().orElseThrow();
		assertTrue(session.contains("verdict GPU-bound"), session);
	}

	@Test
	void aDisplayThatIsSlowerThanTheTargetPacesTheFramesWhateverTheGpu() {
		// 50 Hz with the vsync on and 4 ms of CPU: 50 frames a second, and the wait is the display's
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(true, 50.0);
		for (int i = 0; i < 520; i++) {
			frame(perf, 2 * FramePerfTest.MS, 2 * FramePerfTest.MS, 0, 0, 16 * FramePerfTest.MS, 20 * FramePerfTest.MS);
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("50.0 fps (target 60, vsync on, display 50.0 Hz)"), line);
		assertTrue(line.endsWith("verdict display-paced"), line);
	}

	@Test
	void withTheVsyncOnAndTheCpuUnderTheBudgetFramesThatMissTheBlanksAreGpuBound() {
		// 60 Hz, 3 ms of CPU, 36 ms frames: the present waits for two blanks, the GPU does not finish in time
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(true, 60.0);
		for (int i = 0; i < 300; i++) {
			frame(perf, FramePerfTest.MS, 2 * FramePerfTest.MS, 0, 0, 33 * FramePerfTest.MS, 33_333_333L);
		}
		assertTrue(perfLines(this.info).get(0).endsWith("verdict GPU-bound"), this.info.toString());
	}

	@Test
	void withTheVsyncOffTheWaitIsTheGpuWhateverTheDisplay() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(false, 50.0);
		for (int i = 0; i < 310; i++) {
			frame(perf, 2 * FramePerfTest.MS, 3 * FramePerfTest.MS, 28 * FramePerfTest.MS, 0, 0, 33 * FramePerfTest.MS);
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("(target 60), frame") && line.endsWith("verdict GPU-bound"), "vsync off: nothing of the pacing in the line: " + line);
	}

	@Test
	void aLimitThatFollowsTheDisplayIsSaidInTheTargetAndAFrameHeldTwoBlanksIsNoHitch() {
		// 165 Hz, vsync on, the loop does not sleep: the budget is the refresh period; every tenth frame is held two blanks (12.1 ms)
		final long period = 6_060_606L;
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(true, 165.0, FramePerf.LIMIT_DISPLAY);
		for (int i = 0; i < 1700; i++) {
			final long total = i % 10 == 0 ? 2 * period : period;
			frameAt(perf, period, 2 * FramePerfTest.MS, 2 * FramePerfTest.MS, 0, 0, total - 4 * FramePerfTest.MS, total);
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("(target 165 (display), vsync on, display 165.0 Hz)"), line);
		assertTrue(line.contains(", 0 hitches over 33.3 ms;"), "two blanks (12.1 ms) are under the floor of 33.3 ms: " + line);
		assertTrue(line.endsWith("verdict smooth") || line.endsWith("verdict display-paced"), "a wait for the blank is the display's: " + line);
		assertTrue(!line.contains("GPU-bound"), line);
	}

	@Test
	void aLimitThatIsOffIsSaidUnlimitedAndTheVsyncStillPaces() {
		final long period = 6_060_606L;
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(true, 165.0, FramePerf.LIMIT_UNLIMITED);
		for (int i = 0; i < 1700; i++) {
			frameAt(perf, period, 2 * FramePerfTest.MS, 2 * FramePerfTest.MS, 0, 0, period - 4 * FramePerfTest.MS, period);
		}
		assertTrue(perfLines(this.info).get(0).contains("(target unlimited, vsync on, display 165.0 Hz)"), this.info.toString());
		final FramePerf off = perf(FramePerf.Mode.INFO);
		this.info.clear();
		off.setPacing(false, 0.0, FramePerf.LIMIT_UNLIMITED);
		for (int i = 0; i < 3500; i++) {
			frameAt(off, FramePerfTest.TARGET, FramePerfTest.MS, FramePerfTest.MS, 0, 0, 0, 3 * FramePerfTest.MS);
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("(target unlimited), frame") && line.endsWith("verdict smooth"), line);
	}

	@Test
	void aChangeOfTheFrameLimitEndsTheWindow() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(false, 0.0, FramePerf.LIMIT_DISPLAY);
		frames(perf, 120, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		perf.setPacing(false, 0.0, "");
		frames(perf, 10, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		assertEquals(1, perfLines(this.info).size(), this.info.toString());
		assertTrue(this.info.get(0).contains("(target 60 (display))"), this.info.get(0));
	}

	@Test
	void aChangeOfTheFrameBudgetEndsTheWindowEvenWhenTheLimitIsStillFixed() {
		// a fixed 60 then a fixed 120: the same Pacing, another budget
		final long budget120 = 8_333_333L;
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(false, 0.0, "");
		for (int i = 0; i < 120; i++) {
			frameAt(perf, FramePerfTest.TARGET, FramePerfTest.MS, FramePerfTest.MS, 0, 0, 0, FramePerfTest.TARGET);
		}
		for (int i = 0; i < 20; i++) {
			frameAt(perf, budget120, FramePerfTest.MS, FramePerfTest.MS, 0, 0, 0, budget120);
		}
		final List<String> lines = perfLines(this.info);
		assertEquals(1, lines.size(), this.info.toString());
		assertTrue(lines.get(0).contains("120 frames") && lines.get(0).contains("(target 60)"), "the window of the 60 ends with the 60 frames, under its own target: " + lines.get(0));
		perf.sessionEnd();
		assertTrue(perfLines(this.info).get(1).contains("20 frames") && perfLines(this.info).get(1).contains("(target 120)"), this.info.toString());
	}

	@Test
	void aChangeOfTheVsyncEndsTheWindow() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		perf.setPacing(false, 0.0);
		frames(perf, 120, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		perf.setPacing(true, 60.0);
		frames(perf, 10, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		assertEquals(1, perfLines(this.info).size(), this.info.toString());
		assertTrue(this.info.get(0).startsWith("Perf: app, 2.0 s, 120 frames") && !this.info.get(0).contains("vsync"), this.info.get(0));
	}

	@Test
	void aGapWhereTheLoopDoesNotTurnIsAPauseNotAHitch() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		frames(perf, 100, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, FramePerfTest.TARGET);
		// a debugger stop: 30 s between two turns, the frame itself took 7 ms
		frame(perf, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 0, 0, 30_016_700_000L);
		frames(perf, 610, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, FramePerfTest.TARGET);
		perf.sessionEnd();
		assertTrue(this.info.stream().noneMatch(line -> line.startsWith("Hitch: ")), "no hitch of 30 s: " + this.info);
		final List<String> pauses = this.info.stream().filter(line -> line.startsWith("Perf: pause")).toList();
		assertEquals(1, pauses.size(), this.info.toString());
		assertTrue(pauses.get(0).startsWith("Perf: pause of 30.0 s"), pauses.get(0));
		final List<String> windows = perfLines(this.info).stream().filter(line -> !line.startsWith("Perf: pause")).toList();
		assertTrue(windows.get(0).startsWith("Perf: app, 1.7 s, 100 frames, 60.0 fps") && windows.get(0).contains("max 16.7 ms, 0 hitches"), windows.get(0));
		assertTrue(windows.get(1).contains(" 610 frames, 61.0 fps") || windows.get(1).contains(" 600 frames, 60.0 fps"), "the pause is not in the rate: " + windows.get(1));
		final String session = this.info.stream().filter(line -> line.startsWith("Perf: session")).findFirst().orElseThrow();
		assertTrue(session.contains(" 710 frames, 6") && session.contains("max 16.7 ms, 0 hitches;") && session.endsWith("; 1 pause, 30.0 s, left out"), session);
	}

	@Test
	void aLongFrameWithItsOwnTimeInTheUpdateOrTheDrawStaysAHitch() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		frames(perf, 10, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, FramePerfTest.TARGET);
		// a synchronous load inside the update: 5 s, over the pause line, and it is a frame
		frame(perf, 5_000 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 0, 0, 5_010 * FramePerfTest.MS);
		// a pipeline compiled in the draw, the swap after it blocking 3 s: also frames
		frame(perf, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 3_000 * FramePerfTest.MS, 0, 3_010 * FramePerfTest.MS);
		frame(perf, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 0, 2_500 * FramePerfTest.MS, 2_510 * FramePerfTest.MS);
		perf.sessionEnd();
		assertTrue(this.info.stream().noneMatch(line -> line.startsWith("Perf: pause")), this.info.toString());
		assertTrue(this.info.stream().anyMatch(line -> line.startsWith("Hitch: frame 11 took 5010.0 ms") && line.contains("mostly game")), this.info.toString());
		final String session = this.info.stream().filter(line -> line.startsWith("Perf: session")).findFirst().orElseThrow();
		assertTrue(session.contains(" 13 frames, ") && session.contains("max 5010.0 ms, 3 hitches;") && !session.contains("pause"), session);
	}

	@Test
	void anIdleGapUnderTheLimitOutsideTheFrameIsStillAHitchOfTheLoop() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		frames(perf, 10, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, FramePerfTest.TARGET);
		frame(perf, 3 * FramePerfTest.MS, 4 * FramePerfTest.MS, 0, 0, 0, 1_900 * FramePerfTest.MS);
		perf.sessionEnd();
		assertTrue(this.info.stream().noneMatch(line -> line.startsWith("Perf: pause")), this.info.toString());
		assertTrue(this.info.stream().anyMatch(line -> line.startsWith("Hitch: frame 11 took 1900.0 ms") && line.contains("mostly loop")), this.info.toString());
	}

	@Test
	void aTurnThatDrawsNothingIsNoFrame() {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		for (int i = 0; i < 700; i++) {
			perf.turnBegin(FramePerfTest.TARGET);
			perf.updateBegin();
			this.now += FramePerfTest.MS;
			perf.updateEnd();
			perf.drawBegin();
			perf.drawEnd(i % 2 == 0);
			this.now += FramePerfTest.TARGET;
		}
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains(" 284 frames,") || line.contains(" 285 frames,"), "half the turns of 10 s draw: " + line);
		assertTrue(line.endsWith("verdict smooth"), "a menu that draws only when needed is not slow: " + line);
	}

	@Test
	void callsFromAnotherThreadAreIgnored() throws InterruptedException {
		final FramePerf perf = perf(FramePerf.Mode.INFO);
		frame(perf, FramePerfTest.MS, FramePerfTest.MS, 0, 0, 0, FramePerfTest.TARGET);
		final Thread other = new Thread(() -> {
			perf.gpuWait(500 * FramePerfTest.MS);
			perf.compiled(500 * FramePerfTest.MS);
		});
		other.start();
		other.join();
		frames(perf, 610, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		final String line = perfLines(this.info).get(0);
		assertTrue(line.contains("GPU wait 0.00, GC 0.00, compile 0.00 ms; 0 shaders") && line.endsWith("verdict smooth"), line);
	}

	@Test
	void aChangeOfActivityEndsTheWindow() {
		final FramePerf perf = perf(FramePerf.Mode.AUTO);
		perf.setActivity("menu", false);
		frames(perf, 120, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		perf.setActivity("match", true);
		frames(perf, 10, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		assertEquals(1, perfLines(this.debug).size(), this.debug.toString());
		assertTrue(this.debug.get(0).startsWith("Perf: menu, 2.0 s, 120 frames"), this.debug.get(0));
		assertTrue(this.info.isEmpty(), "the match has not run 10 s yet: " + this.info);
	}

	@Test
	void theSessionEndsWithItsSummary() {
		final FramePerf perf = perf(FramePerf.Mode.AUTO);
		frames(perf, 900, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		frame(perf, 200 * FramePerfTest.MS, FramePerfTest.MS, 0, 0, 0, 0);
		perf.sessionEnd();
		perf.sessionEnd();
		final List<String> sessions = this.info.stream().filter(line -> line.startsWith("Perf: session, ")).toList();
		assertEquals(1, sessions.size(), "once, at INFO even in the menus: " + this.info);
		final String line = sessions.get(0);
		assertTrue(line.contains(" 901 frames, ") && line.contains("max 201.0 ms, 1 hitches;") && line.contains("verdict smooth; windows: smooth 2"), line);
		assertTrue(this.debug.stream().anyMatch(each -> each.startsWith("Hitch: frame 901 took 201.0 ms")), "the last frame is closed at the end: " + this.debug);
	}

	@Test
	void offLogsNothing() {
		final FramePerf perf = perf(FramePerf.Mode.OFF);
		frames(perf, 700, FramePerfTest.MS, FramePerfTest.MS, 0, FramePerfTest.TARGET);
		perf.sessionEnd();
		assertTrue(this.info.isEmpty() && this.debug.isEmpty());
		assertEquals(FramePerf.Mode.OFF, FramePerf.Mode.of("off"));
		assertEquals(FramePerf.Mode.INFO, FramePerf.Mode.of(" INFO "));
		assertEquals(FramePerf.Mode.AUTO, FramePerf.Mode.of(null));
	}

	@Test
	void theVerdictNeedsASlowFrameTimeOrMoreThanOnePercentOfHitches() {
		final FramePerf.Sums all = new FramePerf.Sums();
		final FramePerf.Sums hitches = new FramePerf.Sums();
		for (int i = 0; i < 200; i++) {
			all.add(FramePerfTest.TARGET, 2 * FramePerfTest.MS, 3 * FramePerfTest.MS, 10 * FramePerfTest.MS, 0, 0);
		}
		assertEquals(FramePerf.Verdict.SMOOTH, FramePerf.verdict(all, hitches, FramePerfTest.TARGET, FramePerfTest.TARGET, FramePerfTest.TARGET, FramePerf.Pacing.FREE),
				"waiting for the vertical sync at 60 frames a second is not GPU-bound");
		hitches.add(60 * FramePerfTest.MS, 50 * FramePerfTest.MS, FramePerfTest.MS, FramePerfTest.MS, 0, 0);
		all.add(60 * FramePerfTest.MS, 50 * FramePerfTest.MS, FramePerfTest.MS, FramePerfTest.MS, 0, 0);
		assertEquals(FramePerf.Verdict.SMOOTH, FramePerf.verdict(all, hitches, FramePerfTest.TARGET, FramePerfTest.TARGET, FramePerfTest.TARGET, FramePerf.Pacing.FREE),
				"one hitch in 201 frames");
		for (int i = 0; i < 3; i++) {
			hitches.add(60 * FramePerfTest.MS, 50 * FramePerfTest.MS, FramePerfTest.MS, FramePerfTest.MS, 0, 0);
		}
		assertEquals(FramePerf.Verdict.GAME, FramePerf.verdict(all, hitches, FramePerfTest.TARGET, FramePerfTest.TARGET, FramePerfTest.TARGET, FramePerf.Pacing.FREE));
		assertEquals(FramePerf.Verdict.LOOP, FramePerf.dominant(sums(40 * FramePerfTest.MS, FramePerfTest.MS, FramePerfTest.MS, FramePerfTest.MS), FramePerfTest.TARGET, FramePerf.Pacing.FREE),
				"time outside the frame: events, waits");
	}

	private static FramePerf.Sums sums(final long total, final long update, final long draw, final long gpu) {
		final FramePerf.Sums sums = new FramePerf.Sums();
		sums.add(total, update, draw, gpu, 0, 0);
		return sums;
	}

	@Test
	void percentilesAndBuckets() {
		final long[] sorted = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
		assertEquals(5, FramePerf.percentile(sorted, 10, 50));
		assertEquals(10, FramePerf.percentile(sorted, 10, 95));
		assertEquals(1, FramePerf.percentile(sorted, 1, 99));
		assertEquals(166, FramePerf.bucket(FramePerfTest.TARGET));
		assertEquals(1000, FramePerf.bucket(100 * FramePerfTest.MS));
		assertEquals(2900, FramePerf.bucket(5_000 * FramePerfTest.MS));
		assertEquals(33_333_334L, FramePerf.hitchThreshold(FramePerfTest.TARGET));
		assertEquals(FramePerf.HITCH_CAP_NANOS, FramePerf.hitchThreshold(33_333_333L), "30 frames a second: 50 ms, not 67");
		assertEquals(33_333_333L, FramePerf.hitchThreshold(6_060_606L), "165 Hz: a frame held two blanks (12.1 ms) is no hitch, the floor is 33.3 ms");
		assertEquals(33_333_333L, FramePerf.hitchThreshold(1_000_000L), "1000 frames a second: the same floor");
		assertEquals(40_000_000L, FramePerf.hitchThreshold(20_000_000L), "50 frames a second: twice the budget, over the floor");
	}

	@Test
	void theGarbageCollectorBeansAreRead() {
		assertTrue(FramePerf.gcPauseMillis().getAsLong() >= 0);
	}
}
