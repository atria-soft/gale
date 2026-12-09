package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DebugSettingTest {
	@Test
	void noneIsOff() {
		assertFalse(DebugSetting.resolve(null, null));
		assertFalse(DebugSetting.resolve("false", ""));
	}

	@Test
	void eitherTurnsItOn() {
		assertTrue(DebugSetting.resolve("true", null));
		assertTrue(DebugSetting.resolve(null, "true"));
		assertTrue(DebugSetting.resolve("TRUE", "false"));
	}

	@Test
	void bothTurnItOn() {
		assertTrue(DebugSetting.resolve("true", "true"));
	}

	@Test
	void aliasIsAnnouncedOnce() {
		DebugSetting.resetNotice();
		assertTrue(DebugSetting.noteAlias());
		assertFalse(DebugSetting.noteAlias());
		DebugSetting.resetNotice();
		DebugSetting.resolve(null, "true");
		assertFalse(DebugSetting.noteAlias(), "the first use of the alias already announced it");
		DebugSetting.resetNotice();
		DebugSetting.resolve("true", "true");
		assertTrue(DebugSetting.noteAlias(), "gale.debug set: nothing to announce");
		DebugSetting.resetNotice();
	}
}
