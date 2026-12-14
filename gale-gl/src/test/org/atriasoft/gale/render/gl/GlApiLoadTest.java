package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.gl.ffi.GlFunctions;
import org.atriasoft.gale.render.gl.ffi.GlProcAddress;
import org.junit.jupiter.api.Test;

/**
 * {@link GlApi#load} on a fake loader: no OpenGL library, no context. The three functions that read the context are upcall stubs, the
 * others point somewhere and are never called.
 */
class GlApiLoadTest {
	private static final MemorySegment SOMEWHERE = MemorySegment.ofAddress(0x1000);
	private static final Arena ARENA = Arena.global();
	private static final MemorySegment VERSION = GlApiLoadTest.ARENA.allocateFrom("4.5 fake");
	private static final MemorySegment RENDERER = GlApiLoadTest.ARENA.allocateFrom("fake renderer");
	private static volatile String versionText = "4.5 fake";
	private static volatile int majorMinor = 45;
	private static volatile int uniformCount;
	private static volatile float uniformFirst;
	private static volatile float uniformLast;

	static MemorySegment getString(final int name) {
		if (name == Gl.GL_VERSION) {
			return GlApiLoadTest.ARENA.allocateFrom(GlApiLoadTest.versionText);
		}
		return name == Gl.GL_RENDERER ? GlApiLoadTest.RENDERER : GlApiLoadTest.VERSION;
	}

	static MemorySegment getStringi(final int name, final int index) {
		return MemorySegment.NULL;
	}

	static void getIntegerv(final int pname, final MemorySegment out) {
		final MemorySegment value = out.reinterpret(4L);
		if (pname == Gl.GL_MAJOR_VERSION) {
			value.set(ValueLayout.JAVA_INT, 0L, GlApiLoadTest.majorMinor / 10);
		} else if (pname == Gl.GL_MINOR_VERSION) {
			value.set(ValueLayout.JAVA_INT, 0L, GlApiLoadTest.majorMinor % 10);
		} else if (pname == Gl.GL_CONTEXT_PROFILE_MASK) {
			value.set(ValueLayout.JAVA_INT, 0L, Gl.GL_CONTEXT_CORE_PROFILE_BIT);
		} else {
			value.set(ValueLayout.JAVA_INT, 0L, 0);
		}
	}

	static void uniform4fv(final int program, final int location, final int count, final MemorySegment values) {
		final MemorySegment data = values.reinterpret(16L * count);
		GlApiLoadTest.uniformCount = count;
		GlApiLoadTest.uniformFirst = data.get(ValueLayout.JAVA_FLOAT, 0L);
		GlApiLoadTest.uniformLast = data.get(ValueLayout.JAVA_FLOAT, 16L * count - 4L);
	}

	private static MemorySegment stub(final String method, final MethodType type, final FunctionDescriptor descriptor) {
		try {
			return Linker.nativeLinker().upcallStub(MethodHandles.lookup().findStatic(GlApiLoadTest.class, method, type), descriptor, GlApiLoadTest.ARENA);
		} catch (final ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A loader that knows every name but the given ones. */
	private static GlProcAddress loader(final String... unknown) {
		final Set<String> without = Set.of(unknown);
		final MemorySegment string = stub("getString", MethodType.methodType(MemorySegment.class, int.class),
				FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
		final MemorySegment stringi = stub("getStringi", MethodType.methodType(MemorySegment.class, int.class, int.class),
				FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
		final MemorySegment integer = stub("getIntegerv", MethodType.methodType(void.class, int.class, MemorySegment.class),
				FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
		final MemorySegment uniform = stub("uniform4fv", MethodType.methodType(void.class, int.class, int.class, int.class, MemorySegment.class),
				FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
		return name -> {
			if (without.contains(name)) {
				return MemorySegment.NULL;
			}
			return switch (name) {
			case "glGetString" -> string;
			case "glGetStringi" -> stringi;
			case "glGetIntegerv" -> integer;
			case "glProgramUniform4fv" -> uniform;
			default -> GlApiLoadTest.SOMEWHERE;
			};
		};
	}

	private static void context(final String version, final int majorMinor) {
		GlApiLoadTest.versionText = version;
		GlApiLoadTest.majorMinor = majorMinor;
	}

	@Test
	void aLoaderWithoutGlGetStringGivesNoContext() {
		final RenderException error = assertThrows(RenderException.class, () -> GlApi.load(loader("glGetString"), false));
		assertTrue(error.getMessage().contains("glGetString"), error.getMessage());
	}

	@Test
	void aMissingRequiredFunctionIsNamed() {
		context("4.5 fake", 45);
		final RenderException error = assertThrows(RenderException.class, () -> GlApi.load(loader("glCreateTextures"), false));
		assertTrue(error.getMessage().contains("glCreateTextures"), error.getMessage());
	}

	@Test
	void aContextOlderThan45IsRefusedWithItsDescription() {
		context("4.3 fake", 43);
		final RenderException error = assertThrows(RenderException.class, () -> GlApi.load(loader(), false));
		assertTrue(error.getMessage().contains("4.5"), error.getMessage());
		context("4.5 fake", 45);
	}

	@Test
	void anOptionalFunctionTheCapsClaimButTheLoaderLacksRefusesTheDevice() {
		context("4.6 fake", 46);
		try {
			final RenderException error = assertThrows(RenderException.class, () -> GlApi.load(loader("glPolygonOffsetClamp"), false));
			assertTrue(error.getMessage().contains("glPolygonOffsetClamp"), error.getMessage());
		} finally {
			context("4.5 fake", 45);
		}
	}

	@Test
	void anOptionalFunctionTheLoaderReturnsNullForThrowsWhenCalledNeverANullDowncall() {
		final GlFunctions functions = new GlFunctions(loader("glPolygonOffsetClamp"), false);
		assertEquals(List.of("glPolygonOffsetClamp"), functions.linkOptional(46, Set.of()));
		assertThrows(RenderException.class, () -> functions.glPolygonOffsetClamp(1f, 1f, 0f));
		// not linked at all below 4.6: calling it throws the same way
		final GlFunctions old = new GlFunctions(loader(), false);
		assertEquals(List.of(), old.linkOptional(45, Set.of()));
		assertThrows(RenderException.class, () -> old.glPolygonOffsetClamp(1f, 1f, 0f));
	}

	/** A loader that answers with the given address for the given names, the fake context for the others. */
	private static GlProcAddress loaderAnswering(final long address, final String... names) {
		final Set<String> odd = Set.of(names);
		final GlProcAddress base = loader();
		return name -> odd.contains(name) ? MemorySegment.ofAddress(address) : base.procAddress(name);
	}

	@Test
	void theSentinelAddressesOfWglGetProcAddressAreAbsentLikeNull() {
		// Windows drivers answer 1, 2, 3 or -1 for an unknown function: a downcall to it would crash the process
		for (final long sentinel : new long[] { 0L, 1L, 2L, 3L, -1L }) {
			final GlFunctions functions = new GlFunctions(loaderAnswering(sentinel, "glPolygonOffsetClamp"), false);
			assertEquals(List.of("glPolygonOffsetClamp"), functions.linkOptional(46, Set.of()), "address " + sentinel);
			assertThrows(RenderException.class, () -> functions.glPolygonOffsetClamp(1f, 1f, 0f), "address " + sentinel);
		}
	}

	@Test
	void aRequiredFunctionAnsweredBySentinelIsNamedAsMissing() {
		context("4.5 fake", 45);
		for (final long sentinel : new long[] { 1L, 2L, 3L, -1L }) {
			final RenderException error = assertThrows(RenderException.class, () -> GlApi.load(loaderAnswering(sentinel, "glCreateTextures"), false));
			assertTrue(error.getMessage().contains("glCreateTextures"), "address " + sentinel + ": " + error.getMessage());
		}
	}

	@Test
	void anAddressNextToTheSentinelsIsAFunction() {
		context("4.6 fake", 46);
		try {
			final GlFunctions functions = new GlFunctions(loaderAnswering(4L, "glPolygonOffsetClamp"), false);
			assertEquals(List.of(), functions.linkOptional(46, Set.of()));
		} finally {
			context("4.5 fake", 45);
		}
	}

	@Test
	void aCompleteLoaderGivesATable() {
		context("4.5 fake", 45);
		final GlApi api = GlApi.load(loader(), false);
		assertEquals(45, api.caps.versionNumber());
	}

	@Test
	void theNullStringIsNull() {
		assertNull(GlApi.cString(MemorySegment.NULL));
		assertNull(GlApi.cString(null));
		assertEquals("hello", GlApi.cString(GlApiLoadTest.ARENA.allocateFrom("hello").asSlice(0, 0)));
	}

	@Test
	void aDefaultBlockArrayLargerThanTheScratchGoesThroughAnArena() {
		context("4.5 fake", 45);
		final GlApi api = GlApi.load(loader(), false);
		final int vectors = 10_000;
		final float[] values = new float[4 * vectors];
		values[0] = 1.5f;
		values[values.length - 1] = 2.5f;
		assertTrue(4L * values.length > api.scratch.remaining());
		GlProgram.uploadFloats(api, 7, 3, UniformType.VEC4, vectors, values);
		assertEquals(vectors, GlApiLoadTest.uniformCount);
		assertEquals(1.5f, GlApiLoadTest.uniformFirst);
		assertEquals(2.5f, GlApiLoadTest.uniformLast);
		assertEquals(0L, api.scratch.used());
	}
}
