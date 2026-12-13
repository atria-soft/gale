package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.gale.context.ClipBoard;
import org.atriasoft.gale.context.ClipboardList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The clipboard of the SDL window and its place in {@link ClipBoard}, with a fake SDL (nothing is loaded). */
class SdlClipboardTest {
	private static final class FakeSdl implements SdlClipboard.Natives {
		String clipboard = "";
		String primary = "";
		boolean takesPrimary = true;
		int calls;

		@Override
		public String read(final boolean primaryOne) {
			this.calls++;
			return primaryOne ? this.primary : this.clipboard;
		}

		@Override
		public boolean write(final boolean primaryOne, final String text) {
			this.calls++;
			if (primaryOne) {
				if (!this.takesPrimary) {
					return false;
				}
				this.primary = text;
			} else {
				this.clipboard = text;
			}
			return true;
		}
	}

	private SdlClipboard installed;

	@AfterEach
	void remove() {
		if (this.installed != null) {
			ClipBoard.remove(this.installed);
		}
		// the process buffers of the tests
		for (final ClipboardList list : ClipboardList.values()) {
			ClipBoard.setSystem(list, "");
		}
	}

	private FakeSdl install() {
		final FakeSdl sdl = new FakeSdl();
		this.installed = new SdlClipboard(Thread.currentThread(), sdl);
		ClipBoard.install(this.installed);
		return sdl;
	}

	@Test
	void theTwoExternalBuffersGoToSdlAndComeBackFromIt() {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "copy é\nline 2");
		ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "selected");
		assertEquals("copy é\nline 2", sdl.clipboard);
		assertEquals("selected", sdl.primary);
		// a text copied in another program
		sdl.clipboard = "from outside";
		assertEquals("from outside", ClipBoard.get(ClipboardList.CLIPBOARD_STD));
		assertEquals("selected", ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION));
	}

	@Test
	void theInternalBuffersNeverLeaveTheProcess() {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_3, "kept");
		assertEquals("kept", ClipBoard.get(ClipboardList.CLIPBOARD_3));
		assertEquals(0, sdl.calls);
	}

	@Test
	void anEmptyOrRefusedBufferFallsBackToTheProcess() {
		final FakeSdl sdl = install();
		sdl.takesPrimary = false;
		ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "only here");
		assertEquals("", sdl.primary, "this video driver has no primary selection");
		assertEquals("only here", ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION));
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "mine");
		sdl.clipboard = "";
		assertEquals("mine", ClipBoard.get(ClipboardList.CLIPBOARD_STD), "SDL has nothing: the last text of the process");
	}

	@Test
	void anotherThreadThanTheWindowsIsNotServedAndTheProcessAnswers() throws Exception {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "set on the window thread");
		sdl.clipboard = "changed outside";
		final AtomicReference<String> seen = new AtomicReference<>();
		final Thread other = new Thread(() -> {
			seen.set(ClipBoard.get(ClipboardList.CLIPBOARD_STD));
			ClipBoard.set(ClipboardList.CLIPBOARD_STD, "set elsewhere");
		}, "other");
		final int before = sdl.calls;
		other.start();
		other.join();
		assertEquals("set on the window thread", seen.get());
		assertEquals(before, sdl.calls, "SDL is not called from another thread");
		assertEquals("changed outside", sdl.clipboard);
	}

	@Test
	void withoutAWindowTheProcessKeepsTheTexts() {
		assertNull(ClipBoard.get(null));
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "local");
		assertEquals("local", ClipBoard.get(ClipboardList.CLIPBOARD_STD));
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, null);
		assertEquals("local", ClipBoard.get(ClipboardList.CLIPBOARD_STD));
	}

	@Test
	void aWindowThatClosesRemovesOnlyItsOwnClipboard() {
		final FakeSdl sdl = install();
		final SdlClipboard other = new SdlClipboard(Thread.currentThread(), new FakeSdl());
		ClipBoard.remove(other);
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "still on SDL");
		assertEquals("still on SDL", sdl.clipboard);
		ClipBoard.remove(this.installed);
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "process only");
		assertEquals("still on SDL", sdl.clipboard);
	}
}
