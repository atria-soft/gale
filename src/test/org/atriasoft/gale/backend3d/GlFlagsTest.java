package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.OpenGL.StateFlag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The flags asked for and the flags applied, which {@link OpenGL#lock()} treats differently: a frame asks for its
 * flags again, but what the previous frame left enabled in OpenGL is still enabled. No context: the writer
 * records what would be sent to OpenGL.
 */
class GlFlagsTest {
	private static Map<Flag, StateFlag> flags() {
		final Map<Flag, StateFlag> states = new EnumMap<>(Flag.class);
		for (final Flag flag : Flag.values()) {
			states.put(flag, new StateFlag());
		}
		return states;
	}

	private static List<String> apply(final Map<Flag, StateFlag> states) {
		final List<String> calls = new ArrayList<>();
		OpenGL.applyFlags(states, (flag, enabled) -> calls.add(flag + "=" + enabled));
		return calls;
	}

	@AfterEach
	void forgetTheFlags() {
		for (final StateFlag state : OpenGL.flagStates().values()) {
			state.current = false;
		}
		OpenGL.resetFlagState();
	}

	@Test
	void onlyWhatDiffersIsWritten() {
		final Map<Flag, StateFlag> states = flags();
		states.get(Flag.flag_blend).mustBeSet = true;
		states.get(Flag.flag_depthTest).mustBeSet = true;
		states.get(Flag.flag_depthTest).current = true;
		assertEquals(List.of(Flag.flag_blend + "=true"), apply(states));
		assertTrue(states.get(Flag.flag_blend).current);
		assertEquals(List.of(), apply(states));
	}

	@Test
	void resetForgetsWhatWasAskedForNotWhatWasApplied() {
		final Map<Flag, StateFlag> states = flags();
		states.get(Flag.flag_depthTest).mustBeSet = true;
		states.get(Flag.flag_blend).mustBeSet = true;
		apply(states);
		OpenGL.resetRequestedFlags(states);
		assertTrue(states.get(Flag.flag_depthTest).current);
		assertFalse(states.get(Flag.flag_depthTest).mustBeSet);
		// The next draw disables what the frame did not ask for again, and nothing else.
		assertEquals(List.of(Flag.flag_blend + "=false", Flag.flag_depthTest + "=false"),
				apply(states).stream().sorted().toList());
		assertEquals(List.of(), apply(states));
	}

	@Test
	void aFlagAskedForAgainIsNotWrittenAgain() {
		final Map<Flag, StateFlag> states = flags();
		states.get(Flag.flag_cullFace).mustBeSet = true;
		apply(states);
		OpenGL.resetRequestedFlags(states);
		states.get(Flag.flag_cullFace).mustBeSet = true;
		assertEquals(List.of(), apply(states));
	}

	@Test
	void lockForgetsTheRequestedFlagsAndKeepsTheAppliedOnes() {
		// What the previous frame left enabled in OpenGL.
		OpenGL.flagStates().get(Flag.flag_depthTest).current = true;
		OpenGL.enable(Flag.flag_depthTest);
		OpenGL.enable(Flag.flag_blend);
		assertTrue(OpenGL.isEnabled(Flag.flag_blend));

		OpenGL.lock();

		assertFalse(OpenGL.isEnabled(Flag.flag_depthTest));
		assertFalse(OpenGL.isEnabled(Flag.flag_blend));
		assertTrue(OpenGL.isFlagApplied(Flag.flag_depthTest));
		assertFalse(OpenGL.isFlagApplied(Flag.flag_blend));
		// A state taken now does not ask for the flag the frame left enabled: restoring it enables nothing.
		assertFalse(OpenGL.captureState().isEnabled(Flag.flag_depthTest));
		assertEquals(List.of(Flag.flag_depthTest + "=false"), apply(OpenGL.flagStates()));
		assertFalse(OpenGL.isFlagApplied(Flag.flag_depthTest));
	}

	@Test
	void theFacadeTracksWhatIsAskedFor() {
		OpenGL.enable(Flag.flag_scissorTest);
		assertTrue(OpenGL.isEnabled(Flag.flag_scissorTest));
		assertTrue(OpenGL.flagStates().get(Flag.flag_scissorTest).mustBeSet);
		assertFalse(OpenGL.isFlagApplied(Flag.flag_scissorTest));
		OpenGL.disable(Flag.flag_scissorTest);
		assertFalse(OpenGL.isEnabled(Flag.flag_scissorTest));
		assertFalse(OpenGL.flagStates().get(Flag.flag_scissorTest).mustBeSet);
	}
}
