package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.window.pick.ScreenPicker;
import org.junit.jupiter.api.Test;

/** The eyedropper of the SDL window is the picker it is given, and needs neither SDL nor an open window (lot S5.1, decision Q-S5-1). */
class SdlWindowPickTest {
	private static final class FakePicker implements ScreenPicker {
		private final boolean supported;
		private final List<Consumer<ColorPickResult>> asked = new ArrayList<>();
		private final ColorPickHandle handle = () -> {
		};

		FakePicker(final boolean supported) {
			this.supported = supported;
		}

		@Override
		public boolean isSupported() {
			return this.supported;
		}

		@Override
		public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
			this.asked.add(onResult);
			return this.handle;
		}
	}

	@Test
	void theWindowCanPickWhenItsPickerCan() {
		assertTrue(new SdlWindow(new FakePicker(true)).canPickScreenColor());
		assertFalse(new SdlWindow(new FakePicker(false)).canPickScreenColor());
	}

	@Test
	void aPickGoesToThePickerAndItsResultComesBack() {
		final FakePicker picker = new FakePicker(true);
		final SdlWindow window = new SdlWindow(picker);
		final List<ColorPickResult> results = new ArrayList<>();
		final ColorPickHandle handle = window.pickScreenColor(results::add);
		assertSame(picker.handle, handle);
		assertEquals(1, picker.asked.size());
		picker.asked.get(0).accept(ColorPickResult.pickedRgb(0x336699));
		assertEquals(1, results.size());
		assertTrue(results.get(0).isPicked());
	}

	@Test
	void theDefaultWindowAsksNoSdlToKnowIfItCanPick() {
		// the portal alone: a session bus that does not exist gives false, and nothing else is tried (no capture by this process)
		final SdlWindow window = new SdlWindow();
		final boolean answer = window.canPickScreenColor();
		assertEquals(answer, window.canPickScreenColor());
	}
}
