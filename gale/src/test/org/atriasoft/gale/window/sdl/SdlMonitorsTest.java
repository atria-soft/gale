package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.window.sdl.SdlMonitors.Display;
import org.junit.jupiter.api.Test;

/** The monitors of SDL's displays, without SDL (lot S5.1, doc/SDL_S5.md section 2.5). */
class SdlMonitorsTest {
	private static final Display LEFT = new Display(7, "Left", 0, 0, 1920, 1080);
	private static final Display RIGHT = new Display(3, "Right", 1920, 0, 2560, 1440);
	private static final Display TOP = new Display(9, "Top", 0, -1080, 1920, 1080);

	@Test
	void thePrimaryDisplayIsTheFirstMonitorAndTheOthersKeepSdlsOrder() {
		final SdlMonitors monitors = new SdlMonitors(List.of(LEFT, RIGHT, TOP), 3);
		final List<MonitorInfo> infos = monitors.infos();
		assertEquals(3, infos.size());
		assertEquals("Right", infos.get(0).id());
		assertTrue(infos.get(0).primary());
		assertEquals(new Vector2f(1920, 0), infos.get(0).origin());
		assertEquals(new Vector2f(2560, 1440), infos.get(0).size());
		assertEquals("Left", infos.get(1).id());
		assertEquals("Top", infos.get(2).id());
		assertFalse(infos.get(1).primary());
		for (int index = 0; index < infos.size(); index++) {
			assertEquals(index, infos.get(index).index());
		}
	}

	@Test
	void anUnknownPrimaryLeavesTheOrderAndMakesTheFirstOneThePrimary() {
		final SdlMonitors monitors = new SdlMonitors(List.of(LEFT, RIGHT), 0);
		assertEquals("Left", monitors.infos().get(0).id());
		assertTrue(monitors.infos().get(0).primary());
		assertEquals(1, monitors.indexOf(3));
	}

	@Test
	void anIndexAndItsDisplayGoBothWays() {
		final SdlMonitors monitors = new SdlMonitors(List.of(LEFT, RIGHT, TOP), 3);
		assertEquals(0, monitors.indexOf(3));
		assertEquals(1, monitors.indexOf(7));
		assertEquals(2, monitors.indexOf(9));
		assertEquals(-1, monitors.indexOf(42));
		assertEquals(3, monitors.displayOf(0));
		assertEquals(7, monitors.displayOf(1));
		assertEquals(9, monitors.displayOf(2));
		assertEquals(3, monitors.displayOf(-1), "-1 is the primary monitor");
		assertEquals(0, monitors.displayOf(3), "past the monitors");
		assertEquals(0, monitors.displayOf(-2));
	}

	@Test
	void noDisplayGivesNoMonitor() {
		final SdlMonitors monitors = new SdlMonitors(List.of(), 0);
		assertTrue(monitors.infos().isEmpty());
		assertEquals(0, monitors.displayOf(-1));
		assertEquals(-1, monitors.indexOf(1));
	}
}
