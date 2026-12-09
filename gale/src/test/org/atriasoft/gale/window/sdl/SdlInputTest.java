package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.window.WindowListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The translator of SDL's input events into the events of gale, without SDL: what AWT sends, event for event (lot S1.1,
 * doc/SDL_S1.md sections 1.2, 2.2 to 2.4 and the S1.0 facts). The layout is a table of an AZERTY keyboard, the scancodes those of
 * SDL's headers.
 */
class SdlInputTest {

	private static final int NONE = 0;
	private static final int SHIFT = SdlKeys.KMOD_LSHIFT;
	private static final int CTRL = SdlKeys.KMOD_LCTRL;
	private static final int ALTGR = SdlKeys.KMOD_MODE;
	private static final int SC_A = 4;
	private static final int SC_D = 7;
	private static final int SC_E = 8;
	private static final int SC_Q = 20;
	private static final int SC_S = 22;
	private static final int SC_W = 26;
	private static final int SC_1 = 30;
	private static final int SC_2 = 31;
	private static final int SC_3 = 32;
	private static final int SC_0 = 39;
	private static final int SC_EQUALS = 46;
	private static final int SC_DEAD_CIRCUMFLEX = 47;
	private static final int SC_SPACE = 44;

	/** An AZERTY keyboard: the key code of a scancode under the modifiers that matter (what SDL_GetKeyFromScancode(sc, mod, false) gives). */
	private static final class Azerty implements KeyLayout {
		private final Map<Integer, String> table = new HashMap<>();

		Azerty() {
			// the digit row: plain, Shift, AltGr
			final String plain = "&é\"'(-è_çà";
			final String shifted = "1234567890";
			final String altGr = "\u0000~#{[|`\\^@";
			for (int index = 0; index < 10; index++) {
				this.table.put(SC_1 + index, "" + plain.charAt(index) + shifted.charAt(index) + altGr.charAt(index));
			}
			// the letters of the first row differ from QWERTY: Q is on the key A, W on the key Z
			this.table.put(SC_A, "qQ\u0000");
			this.table.put(SC_Q, "aA\u0000");
			this.table.put(SC_W, "zZ\u0000");
			this.table.put(SC_S, "sS\u0000");
			this.table.put(SC_D, "dD\u0000");
			this.table.put(SC_E, "eE€");
			this.table.put(SC_EQUALS, "=+}");
			this.table.put(SC_SPACE, "  \u0000");
			this.table.put(9, "fF\u0000");
			this.table.put(6, "cC¢");
		}

		@Override
		public int keyCode(final int scancode, final int mod) {
			if (scancode == SC_DEAD_CIRCUMFLEX) {
				return 0x4000002f;
			}
			final String keys = this.table.get(scancode);
			if (keys == null) {
				return 0;
			}
			final boolean caps = (mod & SdlKeys.KMOD_CAPS) != 0;
			final boolean shift = (mod & SdlKeys.KMOD_SHIFT) != 0;
			final char typed;
			if ((mod & SdlKeys.KMOD_MODE) != 0) {
				typed = keys.charAt(2);
			} else if (shift || caps && Character.isLetter(keys.charAt(0))) {
				typed = keys.charAt(1);
			} else {
				typed = keys.charAt(0);
			}
			return typed;
		}
	}

	/** What the window got, one line per event, the keys held written at the event. */
	private static final class Recorder implements WindowListener {
		final List<String> keys = new ArrayList<>();
		final List<String> pointers = new ArrayList<>();
		final List<KeySpecial> specials = new ArrayList<>();
		final List<KeySpecial> pointerSpecials = new ArrayList<>();

		@Override
		public void placed(final Vector2f position, final int monitorIndex) {
		}

		@Override
		public void resized(final Vector2f size) {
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
		public void pointer(final KeySpecial special, final KeyType type, final KeyStatus status, final int pointerId, final Vector2f position) {
			assertEquals(KeyType.mouse, type);
			this.pointerSpecials.add(new KeySpecial(special));
			this.pointers.add(status + " " + pointerId + " " + position.x() + "," + position.y());
		}

		@Override
		public void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat, final char character) {
			this.specials.add(new KeySpecial(special));
			if (key == KeyKeyboard.CHARACTER) {
				this.keys.add(status + (repeat ? " repeat " : " ") + "'" + (character == '\n' ? "\\n" : "" + character) + "'");
			} else {
				this.keys.add(status + (repeat ? " repeat " : " ") + key);
				assertEquals(0, character, "a key without character carries none");
			}
		}

		void clear() {
			this.keys.clear();
			this.pointers.clear();
			this.specials.clear();
			this.pointerSpecials.clear();
		}
	}

	private Recorder recorder;
	private SdlInput input;

	@BeforeEach
	void setUp() {
		this.recorder = new Recorder();
		this.input = new SdlInput(this.recorder, new Azerty());
		this.input.surface(600.0f, 1.0f);
	}

	/** A press then a release of a key held alone. */
	private void tap(final int scancode, final int mod) {
		this.input.key(scancode, mod, true, false);
		this.input.key(scancode, mod, false, false);
	}

	// ---- keyboard: the layout characters

	@Test
	void theWeaponRowOfAnAzertyKeyboardIsTheCharactersOfTheLayout() {
		// The keycode of the event would say 1 2 3 ... (SDL's french_numbers): the translator asks the layout.
		final String expected = "&é\"'(-è_çà";
		for (int index = 0; index < 10; index++) {
			this.recorder.clear();
			tap(SC_1 + index, NONE);
			final char key = expected.charAt(index);
			assertEquals(List.of("down '" + key + "'", "up '" + key + "'"), this.recorder.keys, "key " + index);
		}
	}

	@Test
	void theLettersAreTheOnesOfTheLayoutNotOfTheScancode() {
		// the physical key W types z on an AZERTY keyboard: dementia binds "zqsd"
		tap(SC_W, NONE);
		tap(SC_A, NONE);
		tap(SC_S, NONE);
		tap(SC_D, NONE);
		assertEquals(List.of("down 'z'", "up 'z'", "down 'q'", "up 'q'", "down 's'", "up 's'", "down 'd'", "up 'd'"), this.recorder.keys);
	}

	@Test
	void shiftTypesTheDigitsAndTheCapitals() {
		tap(SC_1, SHIFT);
		tap(SC_W, SHIFT);
		assertEquals(List.of("down '1'", "up '1'", "down 'Z'", "up 'Z'"), this.recorder.keys);
	}

	@Test
	void theCapsLockCapitalisesTheLetters() {
		tap(SC_W, SdlKeys.KMOD_CAPS);
		assertEquals(List.of("down 'Z'", "up 'Z'"), this.recorder.keys);
	}

	@Test
	void altGrTypesTheThirdSymbolOfAKey() {
		// the S1.0 facts: the event carries SDL_KMOD_MODE, not RALT
		tap(SC_0, ALTGR);
		tap(SC_3, ALTGR);
		tap(SC_E, ALTGR);
		tap(SC_EQUALS, ALTGR);
		assertEquals(List.of("down '@'", "up '@'", "down '#'", "up '#'", "down '€'", "up '€'", "down '}'", "up '}'"), this.recorder.keys);
	}

	@Test
	void theAltGrKeyIsAltRightAndSetsTheKeysHeld() {
		this.input.key(SdlKeys.SC_RALT, ALTGR, true, false);
		this.input.key(SC_0, ALTGR, true, false);
		assertEquals(List.of("down ALT_RIGHT", "down '@'"), this.recorder.keys);
		assertTrue(this.recorder.specials.get(0).getAltRight(), "AltGr is held at its own press");
		assertTrue(this.recorder.specials.get(1).getAltGr());
		assertFalse(this.recorder.specials.get(1).getCtrl());
		this.input.key(SC_0, ALTGR, false, false);
		this.input.key(SdlKeys.SC_RALT, NONE, false, false);
		assertFalse(this.recorder.specials.get(3).getAltRight(), "and no longer at its release");
	}

	@Test
	void controlKeepsTheLetterOfTheLayoutAndShiftMakesItACapital() {
		this.input.key(SdlKeys.SC_LCTRL, CTRL, true, false);
		tap(SC_W, CTRL);
		tap(SC_W, CTRL | SHIFT);
		assertEquals(List.of("down CTRL_LEFT", "down 'z'", "up 'z'", "down 'Z'", "up 'Z'"), this.recorder.keys);
		assertTrue(this.recorder.specials.get(1).getCtrl());
	}

	@Test
	void theKeysWithoutCharacterAreNamed() {
		tap(SdlKeys.SC_UP, NONE);
		tap(SdlKeys.SC_F1 + 4, NONE);
		tap(SdlKeys.SC_HOME, NONE);
		tap(SdlKeys.SC_LSHIFT, SHIFT);
		assertEquals(List.of("down UP", "up UP", "down F5", "up F5", "down START", "up START", "down SHIFT_LEFT", "up SHIFT_LEFT"), this.recorder.keys);
	}

	@Test
	void theControlCharactersAreTheOnesOfAwt() {
		tap(SdlKeys.SC_RETURN, NONE);
		tap(SdlKeys.SC_TAB, NONE);
		tap(SdlKeys.SC_ESCAPE, NONE);
		tap(SdlKeys.SC_BACKSPACE, NONE);
		tap(SdlKeys.SC_DELETE, NONE);
		assertEquals(List.of("down '\\n'", "up '\\n'", "down '\t'", "up '\t'", "down '\u001b'", "up '\u001b'", "down '\b'", "up '\b'",
				"down '\u007f'", "up '\u007f'"), this.recorder.keys);
	}

	@Test
	void aKeyWithNoCharacterSendsNothing() {
		// a dead key outside text mode: the keycode has the mask of a scancode; and an unknown scancode
		tap(SC_DEAD_CIRCUMFLEX, NONE);
		tap(200, NONE);
		assertEquals(List.of(), this.recorder.keys);
	}

	@Test
	void theLockKeysGiveTheStateOfTheLockNotTheKeyHeld() {
		this.input.key(SdlKeys.SC_CAPSLOCK, SdlKeys.KMOD_CAPS, true, false);
		this.input.key(SdlKeys.SC_CAPSLOCK, SdlKeys.KMOD_CAPS, false, false);
		assertEquals(List.of("down CAP_LOCK", "up CAP_LOCK"), this.recorder.keys);
		assertTrue(this.recorder.specials.get(1).getCapsLock(), "the lock stays on after its key is released");
		this.input.key(SdlKeys.SC_CAPSLOCK, NONE, true, false);
		assertFalse(this.recorder.specials.get(2).getCapsLock());
	}

	@Test
	void theInsertKeyTogglesTheModeAtItsRelease() {
		this.input.key(SdlKeys.SC_INSERT, NONE, true, false);
		assertFalse(this.recorder.specials.get(0).getInsert());
		this.input.key(SdlKeys.SC_INSERT, NONE, false, false);
		assertTrue(this.recorder.specials.get(1).getInsert());
		tap(SdlKeys.SC_INSERT, NONE);
		assertFalse(this.recorder.specials.get(3).getInsert());
	}

	// ---- keyboard: release, repeat, focus

	@Test
	void aReleaseCarriesTheCharacterOfItsPress() {
		// Shift pressed, the key 2 pressed (types '2'), Shift released first, then the key: still '2'
		this.input.key(SdlKeys.SC_LSHIFT, SHIFT, true, false);
		this.input.key(SC_2, SHIFT, true, false);
		this.input.key(SdlKeys.SC_LSHIFT, NONE, false, false);
		this.input.key(SC_2, NONE, false, false);
		assertEquals(List.of("down SHIFT_LEFT", "down '2'", "up SHIFT_LEFT", "up '2'"), this.recorder.keys);
	}

	@Test
	void aReleaseWithoutItsPressIsIgnored() {
		this.input.key(SC_W, NONE, false, false);
		assertEquals(List.of(), this.recorder.keys);
	}

	@Test
	void anAutoRepeatIsAPressFlaggedAndNeverARelease() {
		this.input.key(SC_W, NONE, true, false);
		this.input.key(SC_W, NONE, true, true);
		this.input.key(SC_W, NONE, true, true);
		this.input.key(SC_W, NONE, false, false);
		assertEquals(List.of("down 'z'", "down repeat 'z'", "down repeat 'z'", "up 'z'"), this.recorder.keys);
	}

	@Test
	void theRepeatOfAKeyWithoutCharacterIsAFlaggedPressToo() {
		this.input.key(SdlKeys.SC_RIGHT, NONE, true, false);
		this.input.key(SdlKeys.SC_RIGHT, NONE, true, true);
		this.input.key(SdlKeys.SC_RIGHT, NONE, false, false);
		assertEquals(List.of("down RIGHT", "down repeat RIGHT", "up RIGHT"), this.recorder.keys);
	}

	@Test
	void theKeysThatArriveWithoutFocusAreIgnored() {
		this.input.focus(false);
		this.input.key(SC_W, NONE, true, false);
		this.input.key(SC_W, NONE, true, true);
		this.input.key(SdlKeys.SC_LSHIFT, SHIFT, true, false);
		assertEquals(List.of(), this.recorder.keys, "the held key of S1.0 fact 4: repeats keep coming after the focus is lost");
		this.input.focus(true);
		tap(SC_W, NONE);
		assertEquals(List.of("down 'z'", "up 'z'"), this.recorder.keys);
	}

	@Test
	void losingTheFocusReleasesWhatIsHeldOnce() {
		this.input.key(SC_W, NONE, true, false);
		this.input.key(SdlKeys.SC_LSHIFT, SHIFT, true, false);
		this.input.button(1, true, 10, 20);
		this.recorder.clear();
		this.input.focus(false);
		assertEquals(2, this.recorder.keys.size());
		assertTrue(this.recorder.keys.contains("up 'z'"));
		assertTrue(this.recorder.keys.contains("up SHIFT_LEFT"));
		assertEquals(List.of("up 1 10.0,580.0"), this.recorder.pointers);
		// SDL's own releases come too (keys before the loss, the button after it): nothing twice
		this.recorder.clear();
		this.input.button(1, false, 10, 20);
		this.input.key(SC_W, NONE, false, false);
		assertEquals(List.of(), this.recorder.keys);
		assertEquals(List.of(), this.recorder.pointers);
		// the focus is back: the keys are free for the next press
		this.input.focus(true);
		this.input.key(SC_W, NONE, true, false);
		assertEquals(List.of("down 'z'"), this.recorder.keys);
		assertFalse(this.recorder.specials.get(0).getShift(), "Shift does not stay held after the loss");
	}

	// ---- text mode

	@Test
	void inTextModeTheCharactersComeFromTheTextEvents() {
		this.input.textMode(true);
		tap(SC_W, NONE);
		tap(SC_1, SHIFT);
		assertEquals(List.of(), this.recorder.keys, "a character key without chord sends nothing, or it would arrive twice");
		// ^ then e: SDL sends a TEXT_INPUT "e circumflex", no key down for either
		tap(SC_DEAD_CIRCUMFLEX, NONE);
		this.input.text("ê");
		assertEquals(List.of("down 'ê'", "up 'ê'"), this.recorder.keys);
	}

	@Test
	void inTextModeAltGrAndTheKeysWithoutCharacterStillWork() {
		this.input.textMode(true);
		this.input.text("€");
		tap(SdlKeys.SC_RETURN, NONE);
		tap(SdlKeys.SC_BACKSPACE, NONE);
		tap(SdlKeys.SC_LEFT, NONE);
		tap(SC_E, ALTGR);
		assertEquals(List.of("down '€'", "up '€'", "down '\\n'", "up '\\n'", "down '\b'", "up '\b'", "down LEFT", "up LEFT"),
				this.recorder.keys);
	}

	@Test
	void inTextModeAChordWithControlKeepsItsLetterForTheShortcuts() {
		this.input.textMode(true);
		tap(6, CTRL);
		assertEquals(List.of("down 'c'", "up 'c'"), this.recorder.keys, "ctrl+c is a key, SDL sends no text for it");
	}

	@Test
	void inTextModeAKeypadCharacterArrivesOnceThroughTheTextEvent() {
		this.input.textMode(true);
		// SDL sends the key and the text for it: the key says nothing, or "1" would arrive as "11"
		tap(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM);
		this.input.text("1");
		tap(SdlKeys.SC_KP_DIVIDE, NONE);
		this.input.text("/");
		assertEquals(List.of("down '1'", "up '1'", "down '/'", "up '/'"), this.recorder.keys);
	}

	@Test
	void inTextModeTheKeypadKeepsItsControlCharactersAndItsChords() {
		this.input.textMode(true);
		tap(SdlKeys.SC_KP_ENTER, NONE);
		tap(SdlKeys.SC_KP_PERIOD, NONE);
		assertEquals(List.of("down '\\n'", "up '\\n'", "down '\u007f'", "up '\u007f'"), this.recorder.keys, "Enter and Delete are not text");
		this.recorder.clear();
		tap(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM | CTRL);
		assertEquals(List.of("down '1'", "up '1'"), this.recorder.keys, "a chord has no text: the key says it");
	}

	@Test
	void outsideTextModeAKeypadCharacterComesFromItsKey() {
		tap(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM);
		assertEquals(List.of("down '1'", "up '1'"), this.recorder.keys);
	}

	@Test
	void inTextModeTheTextSdlSendsForAMetaChordIsNotTypedAfterTheShortcut() {
		this.input.textMode(true);
		// SDL's x11 driver sends the text of Meta and a letter as well as the key
		this.input.key(SC_Q, SdlKeys.KMOD_LGUI, true, false);
		this.input.text("a");
		this.input.key(SC_Q, SdlKeys.KMOD_LGUI, false, false);
		assertEquals(List.of("down 'a'", "up 'a'"), this.recorder.keys, "the shortcut, once");
		this.recorder.clear();
		this.input.text("a");
		assertEquals(List.of("down 'a'", "up 'a'"), this.recorder.keys, "released: the same text is typed again");
	}

	@Test
	void aTextEventWithSeveralCharactersIsOnePairEach() {
		this.input.textMode(true);
		this.input.text("aé\n\t");
		assertEquals(List.of("down 'a'", "up 'a'", "down 'é'", "up 'é'"), this.recorder.keys, "control characters come from keys");
	}

	@Test
	void outsideTextModeATextEventIsIgnoredAndTheKeysTypeAsAwtDid() {
		this.input.text("x");
		tap(SC_W, NONE);
		assertEquals(List.of("down 'z'", "up 'z'"), this.recorder.keys);
	}

	@Test
	void aKeyPressedBeforeTextModeIsStillReleasedWithItsCharacter() {
		this.input.key(SC_W, NONE, true, false);
		this.input.textMode(true);
		this.input.key(SC_W, NONE, false, false);
		assertEquals(List.of("down 'z'", "up 'z'"), this.recorder.keys);
	}

	@Test
	void stoppingTheTextModeGivesTheKeysTheirCharactersBack() {
		this.input.textMode(true);
		this.input.textMode(false);
		tap(SC_SPACE, NONE);
		assertEquals(List.of("down ' '", "up ' '"), this.recorder.keys);
	}

	// ---- pointer

	@Test
	void aPositionIsInPixelsOfTheSurfaceWithItsOriginAtTheBottomLeft() {
		this.input.motion(100, 50, 3, 3);
		assertEquals(List.of("move 0 100.0,550.0"), this.recorder.pointers);
		this.recorder.clear();
		this.input.surface(1200.0f, 2.0f);
		this.input.motion(100, 50, 3, 3);
		assertEquals(List.of("move 0 200.0,1100.0"), this.recorder.pointers, "pixel density 2");
	}

	@Test
	void theButtonsAreNumberedAsAwtDoesAndMoveEventsFollowTheHeldOnes() {
		this.input.button(1, true, 10, 20);
		this.input.motion(12, 22, 2, 2);
		this.input.button(3, true, 12, 22);
		this.input.motion(14, 24, 2, 2);
		this.input.button(1, false, 14, 24);
		this.input.button(3, false, 14, 24);
		this.input.motion(15, 25, 1, 1);
		assertEquals(List.of("down 1 10.0,580.0", "move 1 12.0,578.0", "down 3 12.0,578.0", "move 1 14.0,576.0", "move 3 14.0,576.0",
				"up 1 14.0,576.0", "up 3 14.0,576.0", "move 0 15.0,575.0"), this.recorder.pointers);
	}

	@Test
	void theMiddleButtonIs2AndTheSideButtonsAre6And7() {
		this.input.button(2, true, 0, 0);
		this.input.button(2, false, 0, 0);
		this.input.button(4, true, 0, 0);
		this.input.button(4, false, 0, 0);
		this.input.button(5, true, 0, 0);
		this.input.button(5, false, 0, 0);
		this.input.button(6, true, 0, 0);
		assertEquals(List.of("down 2 0.0,600.0", "up 2 0.0,600.0", "down 6 0.0,600.0", "up 6 0.0,600.0", "down 7 0.0,600.0", "up 7 0.0,600.0"),
				this.recorder.pointers);
	}

	@Test
	void theWheelIsAPressAndAReleaseAt5AwayFromTheUserAnd4Toward() {
		this.input.wheel(1, 30, 40);
		this.input.wheel(-1, 30, 40);
		assertEquals(List.of("down 5 30.0,560.0", "up 5 30.0,560.0", "down 4 30.0,560.0", "up 4 30.0,560.0"), this.recorder.pointers);
	}

	@Test
	void severalNotchesMakeSeveralPairsAndAFractionWaitsForTheNextEvent() {
		this.input.wheel(2, 0, 0);
		assertEquals(4, this.recorder.pointers.size());
		this.recorder.clear();
		this.input.wheel(0.5f, 0, 0);
		assertEquals(List.of(), this.recorder.pointers);
		this.input.wheel(0.5f, 0, 0);
		assertEquals(List.of("down 5 0.0,600.0", "up 5 0.0,600.0"), this.recorder.pointers);
	}

	@Test
	void aNegativeWheelFractionWaitsAndTheNotchesCountTowardTheUser() {
		this.input.wheel(-0.5f, 0, 0);
		assertEquals(List.of(), this.recorder.pointers);
		this.input.wheel(-0.5f, 0, 0);
		assertEquals(List.of("down 4 0.0,600.0", "up 4 0.0,600.0"), this.recorder.pointers);
		this.recorder.clear();
		this.input.wheel(-1.5f, 0, 0);
		assertEquals(List.of("down 4 0.0,600.0", "up 4 0.0,600.0"), this.recorder.pointers, "one notch, half a notch kept");
		this.recorder.clear();
		this.input.wheel(0.5f, 0, 0);
		assertEquals(List.of(), this.recorder.pointers, "the rest of -0.5 cancels the half notch the other way");
	}

	@Test
	void aWheelDoesNotLeaveAButtonHeld() {
		this.input.wheel(1, 0, 0);
		this.input.motion(1, 1, 1, 1);
		assertEquals("move 0 1.0,599.0", this.recorder.pointers.get(2), "no 5 button is held after the notch");
	}

	@Test
	void theEnterAndLeaveEventsAreOnThePointerZeroAtTheLastPosition() {
		this.input.motion(40, 60, 1, 1);
		this.recorder.clear();
		this.input.leave();
		this.input.enter();
		assertEquals(List.of("leave 0 40.0,540.0", "enter 0 40.0,540.0"), this.recorder.pointers);
	}

	@Test
	void theEnterEventIsAtThePositionSdlGivesNotAtTheOriginBeforeAnyMotion() {
		this.input.enter(120, 90);
		assertEquals(List.of("enter 0 120.0,510.0"), this.recorder.pointers, "the real position, converted as a motion is");
		this.recorder.clear();
		this.input.leave();
		assertEquals(List.of("leave 0 120.0,510.0"), this.recorder.pointers, "and the leave starts from it");
	}

	@Test
	void theEnterEventSaysNothingWhenSdlDoesNotKnowWhereTheFirstMotionPlacesThePointer() {
		this.input.enter();
		this.input.leave();
		assertEquals(List.of(), this.recorder.pointers, "no zero position: the pointer was never seen");
		this.input.motion(40, 60, 1, 1);
		assertEquals(List.of("move 0 40.0,540.0"), this.recorder.pointers);
		this.recorder.clear();
		this.input.enter();
		assertEquals(List.of("enter 0 40.0,540.0"), this.recorder.pointers, "once seen, the last position is sent");
	}

	@Test
	void theEnterEventAtARealPositionSendsNothingUnderTheGrab() {
		this.input.grab(true);
		this.input.enter(120, 90);
		assertEquals(List.of(), this.recorder.pointers);
	}

	@Test
	void underTheGrabTheEnterAndLeaveEventsSendNoPositionSoTheAimDoesNotJump() {
		this.input.motion(1300, 400, 1, 1);
		this.input.grab(true);
		this.input.motion(0, 0, 999, 999); // the recentring
		this.recorder.clear();
		this.input.leave();
		this.input.enter();
		assertEquals(List.of(), this.recorder.pointers, "an absolute position would reach the aim as a delta");
		this.input.motion(0, 0, 2, 3);
		assertEquals(List.of("move 0 -2.0,3.0"), this.recorder.pointers, "the aim still follows the real motion");
		this.input.grab(false);
		this.recorder.clear();
		this.input.leave();
		assertEquals(1, this.recorder.pointers.size(), "released: the events come back");
	}

	@Test
	void theModifiersOfThePointerEventsAreTheKeysHeld() {
		this.input.modifiers(CTRL | SHIFT);
		this.input.button(1, true, 0, 0);
		final KeySpecial seen = this.recorder.pointerSpecials.get(0);
		assertTrue(seen.getCtrl());
		assertTrue(seen.getShift());
		assertFalse(seen.getAlt());
	}

	// ---- the grab

	@Test
	void underTheGrabAMotionIsMinusDxPlusDy() {
		this.input.grab(true);
		this.input.motion(0, 0, 999, 999); // the recentring
		this.recorder.clear();
		this.input.motion(0, 0, 10, 5);
		this.input.motion(0, 0, -7, -3);
		this.input.motion(0, 0, 4, 20);
		// to the right (dx > 0) the aim turns with dx < 0, down (dy > 0) it sends dy > 0: what AWT's Robot gave
		assertEquals(List.of("move 0 -10.0,5.0", "move 0 7.0,-3.0", "move 0 -4.0,20.0"), this.recorder.pointers);
	}

	@Test
	void underTheGrabANullHorizontalMoveIsPositiveZeroNotMinusZero() {
		this.input.grab(true);
		this.input.motion(0, 0, 999, 999); // the recentring
		this.recorder.clear();
		this.input.motion(0, 0, 0, 20);
		assertEquals(List.of("move 0 0.0,20.0"), this.recorder.pointers, "-xrel of 0 would be -0.0, which AWT's integers never gave");
	}

	@Test
	void theFirstMotionAfterTheGrabIsDroppedEachTime() {
		this.input.grab(true);
		this.input.motion(640, 400, 540, 350);
		assertEquals(List.of(), this.recorder.pointers, "the recentring of the pointer");
		this.input.motion(641, 400, 1, 0);
		assertEquals(List.of("move 0 -1.0,0.0"), this.recorder.pointers);
		this.input.grab(false);
		this.recorder.clear();
		this.input.motion(10, 10, 4, 4);
		assertEquals(List.of("move 0 10.0,590.0"), this.recorder.pointers, "released: absolute positions again");
		this.input.grab(true);
		this.recorder.clear();
		this.input.motion(300, 300, 290, 290);
		assertEquals(List.of(), this.recorder.pointers, "dropped again at the next grab");
		assertTrue(this.input.isGrabbed());
	}

	@Test
	void underTheGrabAHeldButtonGivesItsMoves() {
		this.input.grab(true);
		this.input.motion(0, 0, 0, 0);
		this.input.button(1, true, 100, 100);
		this.recorder.clear();
		this.input.motion(100, 100, 2, 3);
		assertEquals(List.of("move 1 -2.0,3.0"), this.recorder.pointers);
	}

	@Test
	void grabbingAgainWhenGrabbedDoesNotDropAMove() {
		this.input.grab(true);
		this.input.motion(0, 0, 540, 350);
		this.input.grab(true);
		this.input.motion(0, 0, 3, 2);
		assertEquals(List.of("move 0 -3.0,2.0"), this.recorder.pointers, "SDL did not recentre again: this one is a real move");
	}

	@Test
	void releasingAgainWhenNotGrabbedChangesNothing() {
		this.input.grab(false);
		this.input.motion(10, 10, 4, 4);
		assertEquals(List.of("move 0 10.0,590.0"), this.recorder.pointers);
	}

	@Test
	void theWarpWithoutMoveThatFollowsTheReleaseIsNotSentButPlacesThePointer() {
		this.input.grab(true);
		this.input.motion(0, 0, 540, 350); // the recentring
		this.input.grab(false);
		this.recorder.clear();
		// SDL puts the pointer back where it believes it is: under Xvfb the centre of the first window, (400, 300)
		this.input.motion(400, 300, 0, 0);
		assertEquals(List.of(), this.recorder.pointers, "nobody moved: ewol would hover the line of the pause under it");
		this.input.leave();
		assertEquals(List.of("leave 0 400.0,300.0"), this.recorder.pointers, "the pointer is there all the same");
		this.recorder.clear();
		this.input.motion(401, 300, 1, 0);
		this.input.motion(401, 300, 0, 0);
		assertEquals(List.of("move 0 401.0,300.0", "move 0 401.0,300.0"), this.recorder.pointers, "one warp dropped, no more");
	}

	@Test
	void aRealMoveRightAfterTheReleaseIsSent() {
		this.input.grab(true);
		this.input.motion(0, 0, 540, 350);
		this.input.grab(false);
		this.recorder.clear();
		this.input.motion(10, 10, 4, 4);
		this.input.motion(10, 10, 0, 0);
		assertEquals(List.of("move 0 10.0,590.0", "move 0 10.0,590.0"), this.recorder.pointers,
				"no warp came: the move and the next one both go through");
	}

	@Test
	void aReleaseWhenNotGrabbedDropsNoWarp() {
		this.input.grab(false);
		this.input.motion(400, 300, 0, 0);
		assertEquals(List.of("move 0 400.0,300.0"), this.recorder.pointers, "nothing was released: SDL did not warp");
	}

	@Test
	void theMotionsOfAGrabbedWindowWithoutFocusAreIgnored() {
		this.input.grab(true);
		this.input.motion(0, 0, 540, 350);
		this.input.focus(false);
		this.recorder.clear();
		this.input.motion(300, 300, 12, 8);
		assertEquals(List.of(), this.recorder.pointers, "SDL suspended the grab: the desktop pointer is not an aim");
	}

	@Test
	void theRecentringThatFollowsTheFocusBackIsDroppedOnAGrab() {
		this.input.grab(true);
		this.input.motion(0, 0, 540, 350);
		this.input.focus(false);
		this.input.focus(true);
		this.input.motion(640, 400, 320, 200);
		assertEquals(List.of(), this.recorder.pointers, "the jump back to the centre is not a move of the aim");
		this.input.motion(0, 0, 5, 1);
		assertEquals(List.of("move 0 -5.0,1.0"), this.recorder.pointers);
	}

	@Test
	void unfocusingGrabbingAndRefocusingDropsOneMotion() {
		this.input.focus(false);
		this.input.grab(true);
		this.input.focus(true);
		this.input.motion(0, 0, 540, 350);
		assertEquals(List.of(), this.recorder.pointers, "the one drop");
		this.input.motion(0, 0, 5, 1);
		assertEquals(List.of("move 0 -5.0,1.0"), this.recorder.pointers, "the second motion is a real one");
	}

	@Test
	void ungrabbingWhileUnfocusedAndRefocusingDropsNothing() {
		this.input.grab(true);
		this.input.motion(0, 0, 540, 350);
		this.input.focus(false);
		this.input.grab(false);
		this.input.focus(true);
		this.input.motion(10, 10, 4, 4);
		assertEquals(List.of("move 0 10.0,590.0"), this.recorder.pointers, "released: an absolute position, nothing dropped");
	}

	@Test
	void theFocusBackWithoutGrabDropsNothing() {
		this.input.focus(false);
		this.input.focus(true);
		this.input.motion(10, 10, 4, 4);
		assertEquals(List.of("move 0 10.0,590.0"), this.recorder.pointers);
	}

	@Test
	void theMotionsWithoutFocusAndWithoutGrabStillFollowThePointer() {
		this.input.focus(false);
		this.input.motion(10, 10, 4, 4);
		assertEquals(List.of("move 0 10.0,590.0"), this.recorder.pointers, "the hover goes on");
	}
}
