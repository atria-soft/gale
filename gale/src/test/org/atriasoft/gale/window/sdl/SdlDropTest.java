package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.window.WindowListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The drops of SDL as the sequences of events it sends, without SDL (lot S5.1, doc/SDL_S5.md section 2.2). */
class SdlDropTest {
	private record Drag(DragStatus status, Vector2f position, DropData data) {
	}

	private static final class Recorder implements WindowListener {
		final List<Drag> drags = new ArrayList<>();

		@Override
		public void drag(final DragStatus status, final Vector2f position, final DropData data) {
			this.drags.add(new Drag(status, position, data));
		}

		@Override
		public void resized(final Vector2f size) {
		}

		@Override
		public void placed(final Vector2f position, final int monitorIndex) {
		}

		@Override
		public void moved(final Vector2f position) {
		}

		@Override
		public void monitorChanged(final int monitorIndex) {
		}

		@Override
		public void closeRequested() {
		}

		@Override
		public void focusChanged(final boolean focused) {
		}

		@Override
		public void fullScreenChanged(final boolean fullScreen) {
		}

		@Override
		public void exposed() {
		}

		@Override
		public void pointer(final KeySpecial special, final KeyType type, final KeyStatus status, final int pointerId, final Vector2f position) {
		}

		@Override
		public void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat, final char character) {
		}
	}

	private Recorder recorder;
	private SdlDrop drop;

	@BeforeEach
	void setUp() {
		this.recorder = new Recorder();
		this.drop = new SdlDrop(this.recorder);
		this.drop.surface(100.0f, 1.0f);
	}

	@Test
	void aDropOfFilesIsAnEnterOversAndADrop() {
		this.drop.begin();
		this.drop.position(10.0f, 20.0f);
		this.drop.position(11.0f, 22.0f);
		this.drop.file("/tmp/a.txt");
		this.drop.file("/tmp/b.png");
		this.drop.complete(11.0f, 22.0f);
		assertEquals(3, this.recorder.drags.size());
		assertEquals(DragStatus.ENTER, this.recorder.drags.get(0).status());
		assertEquals(new Vector2f(10.0f, 80.0f), this.recorder.drags.get(0).position());
		assertEquals(DropData.Kind.UNKNOWN, this.recorder.drags.get(0).data().kind());
		assertEquals(DragStatus.OVER, this.recorder.drags.get(1).status());
		assertEquals(new Vector2f(11.0f, 78.0f), this.recorder.drags.get(1).position());
		final Drag dropped = this.recorder.drags.get(2);
		assertEquals(DragStatus.DROP, dropped.status());
		assertEquals(new Vector2f(11.0f, 78.0f), dropped.position());
		assertEquals(List.of(Path.of("/tmp/a.txt"), Path.of("/tmp/b.png")), dropped.data().files());
		assertTrue(dropped.data().isFiles());
	}

	@Test
	void theLinesOfATextAreJoined() {
		this.drop.begin();
		this.drop.position(1.0f, 1.0f);
		this.drop.text("first");
		this.drop.text("second");
		this.drop.complete(1.0f, 1.0f);
		final Drag dropped = this.recorder.drags.get(1);
		assertEquals(DragStatus.DROP, dropped.status());
		assertTrue(dropped.data().isText());
		assertEquals("first\nsecond", dropped.data().text());
	}

	@Test
	void aDragThatLeavesIsALeaveWithoutData() {
		this.drop.begin();
		this.drop.position(5.0f, 5.0f);
		this.drop.complete(5.0f, 5.0f);
		assertEquals(List.of(DragStatus.ENTER, DragStatus.LEAVE), this.recorder.drags.stream().map(Drag::status).toList());
	}

	@Test
	void aCompleteBeforeAnyPositionTellsNothing() {
		this.drop.begin();
		this.drop.complete(0.0f, 0.0f);
		assertTrue(this.recorder.drags.isEmpty());
	}

	@Test
	void aDropWithoutPositionIsStillADrop() {
		this.drop.begin();
		this.drop.file("/tmp/c");
		this.drop.complete(3.0f, 4.0f);
		assertEquals(1, this.recorder.drags.size());
		assertEquals(DragStatus.DROP, this.recorder.drags.get(0).status());
	}

	@Test
	void filesWinOverTextAndTheNextDropStartsClean() {
		this.drop.begin();
		this.drop.position(0.0f, 0.0f);
		this.drop.text("t");
		this.drop.file("/tmp/f");
		this.drop.complete(0.0f, 0.0f);
		assertTrue(this.recorder.drags.get(1).data().isFiles());
		this.drop.begin();
		this.drop.position(0.0f, 0.0f);
		this.drop.complete(0.0f, 0.0f);
		assertEquals(DragStatus.ENTER, this.recorder.drags.get(2).status());
		assertEquals(DragStatus.LEAVE, this.recorder.drags.get(3).status());
	}

	@Test
	void thePositionsFollowTheDensityAndTheHeightOfTheSurface() {
		this.drop.surface(300.0f, 2.0f);
		this.drop.begin();
		this.drop.position(10.0f, 20.0f);
		assertEquals(new Vector2f(20.0f, 260.0f), this.recorder.drags.get(0).position());
	}

	@Test
	void aNewSurfaceMovesTheNextDragsAndNotTheOnesBefore() {
		this.drop.begin();
		this.drop.position(10.0f, 20.0f);
		// the window was resized (or its density changed): the next positions are placed on the new surface
		this.drop.surface(160.0f, 1.5f);
		this.drop.position(10.0f, 20.0f);
		assertEquals(new Vector2f(10.0f, 80.0f), this.recorder.drags.get(0).position());
		assertEquals(new Vector2f(15.0f, 130.0f), this.recorder.drags.get(1).position());
	}

	@Test
	void aPathWithABadCharacterIsSkipped() {
		this.drop.begin();
		this.drop.position(0.0f, 0.0f);
		this.drop.file("/tmp/bad\u0000name");
		this.drop.complete(0.0f, 0.0f);
		assertEquals(DragStatus.LEAVE, this.recorder.drags.get(1).status());
	}
}
