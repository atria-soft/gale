package org.atriasoft.gale.render.gl.ffi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.RenderException;
import org.junit.jupiter.api.Test;

/**
 * The generated table of OpenGL functions and its loading through a {@link GlProcAddress}, on fake providers: no OpenGL library
 * is loaded and no context exists. The calls that go through a handle land in upcall stubs written in Java, which proves the
 * order and the kind of the arguments and of the result against the C calling convention.
 */
class GlFunctionsTest {
	private static final MemorySegment SOMEWHERE = MemorySegment.ofAddress(0x1000);

	/** A provider that knows every name but the given ones, and notes what it was asked. */
	private static final class Recording implements GlProcAddress {
		private final Set<String> unknown;
		final List<String> asked = new ArrayList<>();

		Recording(final String... unknown) {
			this.unknown = Set.of(unknown);
		}

		@Override
		public MemorySegment procAddress(final String name) {
			this.asked.add(name);
			return this.unknown.contains(name) ? MemorySegment.NULL : GlFunctionsTest.SOMEWHERE;
		}
	}

	static int errorCode() {
		return 0x0502;
	}

	static int clientWait(final MemorySegment sync, final int flags, final long timeout) {
		return sync.address() == 0x42 && flags == 1 && timeout == 0x1_0000_0002L ? Gl.GL_TIMEOUT_EXPIRED : 0;
	}

	static void polygonOffsetClamp(final float factor, final float units, final float clamp) {
		GlFunctionsTest.clampSeen = new float[] { factor, units, clamp };
	}

	static MemorySegment getString(final int name) {
		return GlFunctionsTest.STRING;
	}

	static float[] clampSeen;
	static final MemorySegment STRING = MemorySegment.ofAddress(0xCAFE);

	private static MemorySegment stub(final String method, final MethodType type, final FunctionDescriptor descriptor, final Arena arena) throws ReflectiveOperationException {
		return Linker.nativeLinker().upcallStub(MethodHandles.lookup().findStatic(GlFunctionsTest.class, method, type), descriptor, arena);
	}

	@Test
	void theConstructorLinksTheRequiredFunctionsAndNoOtherOne() {
		final Recording provider = new Recording();
		final GlFunctions functions = new GlFunctions(provider, true);
		assertTrue(functions.missing().isEmpty());
		assertTrue(provider.asked.contains("glDrawArrays") && provider.asked.contains("glGetStringi") && provider.asked.contains("glDebugMessageCallback"));
		assertFalse(provider.asked.contains("glPolygonOffsetClamp"), "OpenGL 4.6: not before the version is known");
		assertEquals(provider.asked.stream().distinct().count(), provider.asked.size(), "each name once");
	}

	@Test
	void theRequiredFunctionsTheLoaderDoesNotKnowAreListedInOrder() {
		final GlFunctions functions = new GlFunctions(new Recording("glViewport", "glClear", "glCreateTextures"), false);
		assertEquals(List.of("glClear", "glCreateTextures", "glViewport"), functions.missing());
		assertThrows(NullPointerException.class, () -> functions.glClear(0), "a function listed as missing cannot be called");
	}

	@Test
	void aFunctionOfOpenGL46IsLinkedWhenTheVersionOrTheExtensionSaysSo() {
		final Recording below = new Recording();
		final GlFunctions old = new GlFunctions(below, false);
		below.asked.clear();
		assertTrue(old.linkOptional(45, Set.of(Gl.GL_KHR_DEBUG_EXTENSION_NAME)).isEmpty());
		assertTrue(below.asked.isEmpty(), "nothing to link on a 4.5 context without the extension: " + below.asked);
		final RenderException error = assertThrows(RenderException.class, () -> old.glPolygonOffsetClamp(1f, 2f, 3f));
		assertTrue(error.getMessage().contains("glPolygonOffsetClamp"), error.getMessage());

		final Recording current = new Recording();
		final GlFunctions modern = new GlFunctions(current, false);
		current.asked.clear();
		assertTrue(modern.linkOptional(46, Set.of()).isEmpty());
		assertEquals(List.of("glPolygonOffsetClamp"), current.asked);

		final Recording extension = new Recording();
		final GlFunctions withExtension = new GlFunctions(extension, false);
		extension.asked.clear();
		assertTrue(withExtension.linkOptional(45, Set.of(Gl.GL_ARB_POLYGON_OFFSET_CLAMP_EXTENSION_NAME)).isEmpty());
		assertEquals(List.of("glPolygonOffsetClamp"), extension.asked);
	}

	@Test
	void anOptionalFunctionTheLoaderDoesNotKnowIsReportedAndStaysUnavailable() {
		final GlFunctions functions = new GlFunctions(new Recording("glPolygonOffsetClamp"), false);
		assertEquals(List.of("glPolygonOffsetClamp"), functions.linkOptional(46, Set.of()));
		assertThrows(RenderException.class, () -> functions.glPolygonOffsetClamp(0f, 0f, 0f));
	}

	static void debugCallback(final MemorySegment callback, final MemorySegment userParam) {
		GlFunctionsTest.callbackSeen = callback.address() == 0x77 && userParam.address() == 0x88;
	}

	static boolean callbackSeen;

	@Test
	void aDebugCallbackIsRefusedOnATableOfCriticalCallsAndAcceptedOtherwise() throws ReflectiveOperationException {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment stub = GlFunctionsTest.stub("debugCallback", MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class),
					FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS), arena);
			final GlProcAddress provider = name -> "glDebugMessageCallback".equals(name) ? stub : GlFunctionsTest.SOMEWHERE;
			final MemorySegment callback = MemorySegment.ofAddress(0x77);
			final MemorySegment user = MemorySegment.ofAddress(0x88);
			final GlFunctions critical = new GlFunctions(provider, true);
			final IllegalStateException error = assertThrows(IllegalStateException.class, () -> critical.glDebugMessageCallback(callback, user));
			assertTrue(error.getMessage().contains("criticalCalls=false"), error.getMessage());
			critical.glDebugMessageCallback(MemorySegment.NULL, MemorySegment.NULL);
			assertFalse(GlFunctionsTest.callbackSeen, "a null callback (removal) goes through");
			new GlFunctions(provider, false).glDebugMessageCallback(callback, user);
			assertTrue(GlFunctionsTest.callbackSeen, "a table without critical calls takes a callback");
		}
	}

	@Test
	void aCallReachesTheNativeFunctionWithTheArgumentsInOrderAndTheKindOfEach() throws ReflectiveOperationException {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment getError = GlFunctionsTest.stub("errorCode", MethodType.methodType(int.class), FunctionDescriptor.of(ValueLayout.JAVA_INT), arena);
			final MemorySegment clientWait = GlFunctionsTest.stub("clientWait", MethodType.methodType(int.class, MemorySegment.class, int.class, long.class),
					FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG), arena);
			final MemorySegment clamp = GlFunctionsTest.stub("polygonOffsetClamp", MethodType.methodType(void.class, float.class, float.class, float.class),
					FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT), arena);
			final MemorySegment string = GlFunctionsTest.stub("getString", MethodType.methodType(MemorySegment.class, int.class),
					FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT), arena);
			final GlProcAddress provider = name -> switch (name) {
				case "glGetError" -> getError;
				case "glClientWaitSync" -> clientWait;
				case "glPolygonOffsetClamp" -> clamp;
				case "glGetString" -> string;
				default -> GlFunctionsTest.SOMEWHERE;
			};
			// not critical: a critical call must not call back into Java, and these stubs do
			final GlFunctions functions = new GlFunctions(provider, false);
			functions.linkOptional(46, Set.of());
			assertEquals(0x0502, functions.glGetError());
			assertEquals(Gl.GL_TIMEOUT_EXPIRED, functions.glClientWaitSync(MemorySegment.ofAddress(0x42), 1, 0x1_0000_0002L));
			functions.glPolygonOffsetClamp(1.5f, -2f, 0.25f);
			assertEquals(List.of(1.5f, -2f, 0.25f), List.of(GlFunctionsTest.clampSeen[0], GlFunctionsTest.clampSeen[1], GlFunctionsTest.clampSeen[2]));
			assertEquals(0xCAFE, functions.glGetString(Gl.GL_VERSION).address());
		}
	}

	@Test
	void aCallThatThrowsKeepsItsUncheckedException() {
		assertEquals(RuntimeException.class, Gl.rethrow(new RuntimeException()).getClass());
		assertEquals(IllegalStateException.class, Gl.rethrow(new Exception("checked")).getClass());
		assertThrows(StackOverflowError.class, () -> {
			throw Gl.rethrow(new StackOverflowError());
		});
	}

	@Test
	void theConstantsAreTheOnesOfTheHeader() {
		assertEquals(0x1F02, Gl.GL_VERSION);
		assertEquals(0x4000, Gl.GL_COLOR_BUFFER_BIT);
		assertEquals(-1L, Gl.GL_TIMEOUT_IGNORED);
		assertEquals("GL_KHR_debug", Gl.GL_KHR_DEBUG_EXTENSION_NAME);
		assertEquals("GL_EXT_texture_filter_anisotropic", Gl.GL_EXT_TEXTURE_FILTER_ANISOTROPIC_EXTENSION_NAME);
		assertEquals(45, Gl.REQUIRED_VERSION);
	}
}
