package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

import org.atriasoft.gale.render.gl.ffi.Gl;
import org.junit.jupiter.api.Test;

/**
 * The callback of the OpenGL debug output (lot S5.9) without a context: the driver's call is made through the upcall stub itself, with a
 * downcall handle on it, so the descriptor, the counts, the text, the labels and the safety of the callback are what runs under a driver.
 */
class GlDebugOutputTest {
	private static final FunctionDescriptor CALLBACK = FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
			ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS);

	/** What a driver does: calls the stub with a message, null-terminated or with its length. */
	private static void driverCalls(final GlDebugOutput output, final Arena arena, final int type, final int severity, final String text, final boolean withLength)
			throws Throwable {
		final MemorySegment stub = stubOf(output);
		final MethodHandle call = Linker.nativeLinker().downcallHandle(stub, GlDebugOutputTest.CALLBACK);
		final MemorySegment message = arena.allocateFrom(text);
		call.invokeExact(Gl.GL_DEBUG_SOURCE_API, type, 7, severity, withLength ? text.getBytes(StandardCharsets.UTF_8).length : -1, message,
				MemorySegment.NULL);
	}

	private static MemorySegment stubOf(final GlDebugOutput output) throws ReflectiveOperationException {
		final Field field = GlDebugOutput.class.getDeclaredField("stub");
		field.setAccessible(true);
		return (MemorySegment) field.get(output);
	}

	@Test
	void theCountsFollowTheSeverityAndTheTypeOfEachMessage() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final GlDebugOutput output = new GlDebugOutput(arena);
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_ERROR, Gl.GL_DEBUG_SEVERITY_HIGH, "GL_INVALID_VALUE in glFoo()", true);
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_PERFORMANCE, Gl.GL_DEBUG_SEVERITY_MEDIUM, "slow", false);
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_OTHER, Gl.GL_DEBUG_SEVERITY_LOW, "meh", true);
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_OTHER, Gl.GL_DEBUG_SEVERITY_NOTIFICATION, "Buffer detailed info", true);
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_OTHER, Gl.GL_DEBUG_SEVERITY_NOTIFICATION, "Buffer detailed info", true);
			assertEquals(1, output.highCount());
			assertEquals(1, output.mediumCount());
			assertEquals(1, output.lowCount());
			assertEquals(2, output.notificationCount());
			assertEquals(1, output.errorCount());
			// the low ones and the notifications are kept only when their log level is on (below it, they are only counted)
			assertTrue(output.problems().size() >= 2);
			assertTrue(output.problems().get(0).startsWith("HIGH [api error 7] GL_INVALID_VALUE in glFoo()"), output.problems().get(0));
			assertTrue(output.problems().get(1).startsWith("MEDIUM "));
			assertEquals("OpenGL debug output: 1 high, 1 medium, 1 low, 2 notifications, 1 errors", output.summary());
		}
	}

	@Test
	void aTextWithItsLengthIsReadToThatLength() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final GlDebugOutput output = new GlDebugOutput(arena);
			final MemorySegment stub = stubOf(output);
			final MethodHandle call = Linker.nativeLinker().downcallHandle(stub, GlDebugOutputTest.CALLBACK);
			// no terminator within the length given: only 5 bytes are the message
			call.invokeExact(Gl.GL_DEBUG_SOURCE_API, Gl.GL_DEBUG_TYPE_ERROR, 1, Gl.GL_DEBUG_SEVERITY_HIGH, 5, arena.allocateFrom("abcdefghij"), MemorySegment.NULL);
			assertTrue(output.problems().get(0).endsWith("] abcde"), output.problems().get(0));
		}
	}

	@Test
	void aMessageThatNamesALabelledObjectGetsItsLabel() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final GlDebugOutput output = new GlDebugOutput(arena);
			output.label(Gl.GL_PROGRAM, 3, "ui program");
			output.label(Gl.GL_TEXTURE, 12, "atlas");
			assertEquals("glDraw(program 3 not linked) [program 3 = \"ui program\"]", output.nameObjects("glDraw(program 3 not linked)"));
			assertEquals("texture=12 and Program 3 [texture 12 = \"atlas\"] [program 3 = \"ui program\"]", output.nameObjects("texture=12 and Program 3"));
			// not labelled, or a label of another kind of object: the text as it came
			assertEquals("glDraw(program 4)", output.nameObjects("glDraw(program 4)"));
			assertEquals("buffer 3", output.nameObjects("buffer 3"));
			// a relabel replaces
			output.label(Gl.GL_PROGRAM, 3, "other");
			assertTrue(output.nameObjects("program 3").endsWith("[program 3 = \"other\"]"));
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_ERROR, Gl.GL_DEBUG_SEVERITY_HIGH, "glUseProgram(program 3 not linked)", true);
			assertTrue(output.problems().get(0).endsWith("[program 3 = \"other\"]"), output.problems().get(0));
		}
	}

	@Test
	void theOpenGroupsAreNamedInTheMessage() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final GlDebugOutput output = new GlDebugOutput(arena);
			output.pushGroup("shadow pass");
			output.pushGroup("terrain");
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_ERROR, Gl.GL_DEBUG_SEVERITY_HIGH, "bad", true);
			output.popGroup();
			output.popGroup();
			output.popGroup();
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_ERROR, Gl.GL_DEBUG_SEVERITY_HIGH, "bad", true);
			assertTrue(output.problems().get(0).endsWith("] bad [in debug group shadow pass > terrain]"), output.problems().get(0));
			assertTrue(output.problems().get(1).endsWith("] bad"), output.problems().get(1));
		}
	}

	@Test
	void nothingEscapesTheCallbackAndTheCountStaysRight() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final GlDebugOutput output = new GlDebugOutput(arena);
			// a message in memory that is already freed: reading it throws, the severity is counted nevertheless and the next message goes through
			final MemorySegment gone;
			try (Arena scoped = Arena.ofConfined()) {
				gone = scoped.allocateFrom("gone");
			}
			assertDoesNotThrow(() -> output.callback(Gl.GL_DEBUG_SOURCE_API, Gl.GL_DEBUG_TYPE_ERROR, 1, Gl.GL_DEBUG_SEVERITY_HIGH, 4, gone, MemorySegment.NULL));
			assertEquals(1, output.highCount());
			assertEquals(1, output.errorCount());
			assertDoesNotThrow(() -> output.callback(0, 0, 0, 0, 0, null, null));
			assertEquals(1, output.notificationCount());
			driverCalls(output, arena, Gl.GL_DEBUG_TYPE_ERROR, Gl.GL_DEBUG_SEVERITY_HIGH, "fine", true);
			assertEquals(2, output.highCount());
			assertTrue(output.problems().get(output.problems().size() - 1).endsWith("] fine"));
		}
	}

	@Test
	void aNullMessageIsAnEmptyText() {
		assertEquals("", GlDebugOutput.read(MemorySegment.NULL, 10));
		assertEquals("", GlDebugOutput.read(MemorySegment.NULL, -1));
	}

	@Test
	void theNamesOfTheSourcesAndTheTypesCoverWhatTheDriverSends() {
		assertEquals("api", GlDebugOutput.sourceName(Gl.GL_DEBUG_SOURCE_API));
		assertEquals("shader compiler", GlDebugOutput.sourceName(Gl.GL_DEBUG_SOURCE_SHADER_COMPILER));
		assertEquals("source 0x1", GlDebugOutput.sourceName(1));
		assertEquals("error", GlDebugOutput.typeName(Gl.GL_DEBUG_TYPE_ERROR));
		assertEquals("performance", GlDebugOutput.typeName(Gl.GL_DEBUG_TYPE_PERFORMANCE));
		assertEquals("type 0x2", GlDebugOutput.typeName(2));
	}

	@Test
	void theStubIsFreedOnlyAfterTheCallbackWasResetOnTheRenderThread() {
		assertTrue(GlDevice.mayFreeDebugStub(true, true));
		assertTrue(!GlDevice.mayFreeDebugStub(false, true), "an abandon never frees: the context may live on with its callback");
		assertTrue(!GlDevice.mayFreeDebugStub(false, false));
		assertTrue(!GlDevice.mayFreeDebugStub(true, false), "another thread cannot reset the callback");
	}

	@Test
	void messagesThatDifferOnlyByTheSignOfTheIdOrTheTypeAreNotTheSame() {
		assertTrue(!new GlDebugOutput.MessageKey(Gl.GL_DEBUG_SOURCE_API, 1, 0xFFFFFFFFL).equals(new GlDebugOutput.MessageKey(Gl.GL_DEBUG_SOURCE_API, 1, -1L)));
		assertTrue(!new GlDebugOutput.MessageKey(1, 1, 5L).equals(new GlDebugOutput.MessageKey(1, 2, 5L)));
		assertEquals(new GlDebugOutput.MessageKey(1, 1, -1 & 0xFFFFFFFFL), new GlDebugOutput.MessageKey(1, 1, 0xFFFFFFFFL));
	}

	@Test
	void aTerminatorIncludedInTheLengthIsNotText() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final MemorySegment message = arena.allocateFrom("abc");
			assertEquals("abc", GlDebugOutput.read(message, 4));
			assertEquals("abc", GlDebugOutput.read(message, 3));
		}
	}

	@Test
	void aRepeatedMessageIsCountedButOnlyTheFirstCopiesAreKept() throws Throwable {
		try (Arena arena = Arena.ofShared()) {
			final GlDebugOutput output = new GlDebugOutput(arena);
			for (int i = 0; i < 10; i++) {
				driverCalls(output, arena, Gl.GL_DEBUG_TYPE_ERROR, Gl.GL_DEBUG_SEVERITY_HIGH, "same", true);
			}
			assertEquals(10, output.highCount());
			assertEquals(3, output.problems().size());
		}
	}
}
