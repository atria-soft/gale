package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
	private int wakes;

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
		this.installed = new SdlClipboard(Thread.currentThread(), sdl, () -> this.wakes++);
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
	void aRefusedBufferIsAnsweredByTheProcess() {
		final FakeSdl sdl = install();
		sdl.takesPrimary = false;
		ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "only here");
		assertEquals("", sdl.primary, "this video driver has no primary selection");
		assertEquals("only here", ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION), "the process holds the only copy");
		sdl.takesPrimary = true;
		ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "now taken");
		sdl.primary = "";
		assertNull(ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION), "SDL takes the text again: its empty answer is final");
	}

	@Test
	void aSystemWithNoTextGivesNoTextNotTheStaleOneOfTheProcess() {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "mine");
		ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "selected");
		// another program copied an image, the owner of the selection quit
		sdl.clipboard = "";
		sdl.primary = "";
		assertNull(ClipBoard.get(ClipboardList.CLIPBOARD_STD));
		assertNull(ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION));
		// and it stays gone for a thread that cannot ask SDL
		final AtomicReference<String> seen = new AtomicReference<>("not read");
		final Thread other = new Thread(() -> seen.set(ClipBoard.get(ClipboardList.CLIPBOARD_STD)), "other");
		other.start();
		join(other);
		assertNull(seen.get());
	}

	private static void join(final Thread thread) {
		try {
			thread.join(10_000);
		} catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	@Test
	void anotherProgramTakingTheClipboardDropsTheCopyOfTheProcess() {
		install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "mine");
		this.installed.updated(true);
		final AtomicReference<String> seen = new AtomicReference<>();
		final Thread other = new Thread(() -> seen.set(ClipBoard.get(ClipboardList.CLIPBOARD_STD)), "other");
		other.start();
		join(other);
		assertEquals("mine", seen.get(), "our own update changes nothing");
		this.installed.updated(false);
		final Thread again = new Thread(() -> seen.set(ClipBoard.get(ClipboardList.CLIPBOARD_STD)), "again");
		again.start();
		join(again);
		assertNull(seen.get(), "the update of another program: the copy of the process is stale");
	}

	@Test
	void aReadFromAnotherThreadIsAnsweredByTheProcessAndLeavesSdlAlone() {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "set on the window thread");
		sdl.clipboard = "changed outside";
		final AtomicReference<String> seen = new AtomicReference<>();
		final Thread other = new Thread(() -> seen.set(ClipBoard.get(ClipboardList.CLIPBOARD_STD)), "other");
		final int before = sdl.calls;
		other.start();
		join(other);
		assertEquals("set on the window thread", seen.get());
		assertEquals(before, sdl.calls, "SDL is not called from another thread");
	}

	@Test
	void aWriteFromAnotherThreadReachesSdlOnTheWindowThread() {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "first");
		final Thread other = new Thread(() -> {
			ClipBoard.set(ClipboardList.CLIPBOARD_STD, "set elsewhere");
			ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "selected elsewhere");
		}, "other");
		final int before = sdl.calls;
		other.start();
		join(other);
		assertEquals(before, sdl.calls, "SDL is not called from another thread");
		assertTrue(this.wakes > 0, "the loop of the window is woken");
		assertEquals("first", sdl.clipboard, "queued until the window's thread runs");
		// the loop's own turn
		this.installed.flush();
		assertEquals("set elsewhere", sdl.clipboard);
		assertEquals("selected elsewhere", sdl.primary);
		assertEquals("set elsewhere", ClipBoard.get(ClipboardList.CLIPBOARD_STD));
	}

	@Test
	void aReadOnTheWindowThreadSeesTheWriteQueuedBeforeIt() {
		final FakeSdl sdl = install();
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "older");
		final Thread other = new Thread(() -> ClipBoard.set(ClipboardList.CLIPBOARD_STD, "newer"), "other");
		other.start();
		join(other);
		assertEquals("older", sdl.clipboard);
		assertEquals("newer", ClipBoard.get(ClipboardList.CLIPBOARD_STD), "SDL's older text is not read after the newer write");
		assertEquals("newer", sdl.clipboard);
	}

	@Test
	void aWriteOnTheWindowThreadSupersedesTheQueuedOne() {
		final FakeSdl sdl = install();
		final Thread other = new Thread(() -> ClipBoard.set(ClipboardList.CLIPBOARD_STD, "queued"), "other");
		other.start();
		join(other);
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "latest");
		this.installed.flush();
		assertEquals("latest", sdl.clipboard);
	}

	@Test
	void aRequestDoesNotReadTheSystem() {
		final FakeSdl sdl = install();
		ClipBoard.request(ClipboardList.CLIPBOARD_SELECTION);
		assertEquals(0, sdl.calls, "the text is read once, when the widget gets it");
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
		final SdlClipboard other = new SdlClipboard(Thread.currentThread(), new FakeSdl(), () -> {
		});
		ClipBoard.remove(other);
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "still on SDL");
		assertEquals("still on SDL", sdl.clipboard);
		ClipBoard.remove(this.installed);
		ClipBoard.set(ClipboardList.CLIPBOARD_STD, "process only");
		assertEquals("still on SDL", sdl.clipboard);
	}
}
