package org.atriasoft.gale.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.etk.math.Vector2f;
import org.junit.jupiter.api.Test;

/** The vertical sync of a window (RENDER_VULKAN.md decision V11): what the application asks, what -Dgale.vsync forces. */
class VsyncSettingTest {
	@Test
	void withoutThePropertyTheApplicationDecides() {
		assertTrue(VsyncSetting.effective(true, null));
		assertFalse(VsyncSetting.effective(false, null));
		assertFalse(VsyncSetting.effective(false, "  "));
	}

	@Test
	void thePropertyForcesTheSettingWhateverIsAsked() {
		assertTrue(VsyncSetting.effective(false, "true"));
		assertTrue(VsyncSetting.effective(true, " TRUE "));
		assertFalse(VsyncSetting.effective(true, "false"));
		assertFalse(VsyncSetting.effective(true, "False"));
		assertEquals(Boolean.TRUE, VsyncSetting.forced("true"));
		assertEquals(Boolean.FALSE, VsyncSetting.forced("false"));
	}

	@Test
	void aValueThatIsNotABooleanIsIgnoredAndReported() {
		assertNull(VsyncSetting.forced("yes"));
		assertNull(VsyncSetting.forced("1"));
		assertTrue(VsyncSetting.effective(true, "yes"));
		assertFalse(VsyncSetting.effective(false, "on"));
		assertTrue(VsyncSetting.isInvalid("yes"));
		assertFalse(VsyncSetting.isInvalid(null));
		assertFalse(VsyncSetting.isInvalid(" "));
		assertFalse(VsyncSetting.isInvalid("false"));
	}

	@Test
	void aWindowOpensWithoutVsyncByDefault() {
		assertFalse(new WindowConfig("t", new Vector2f(10, 10), null, -1).vsync());
		assertTrue(new WindowConfig("t", new Vector2f(10, 10), null, -1, true).vsync());
	}
}
