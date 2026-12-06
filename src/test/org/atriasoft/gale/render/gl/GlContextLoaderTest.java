package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.GlContextSurface;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.FunctionProvider;

/**
 * What the loader does to LWJGL's bindings around the life of a window that makes its OpenGL context itself (lot S1.4 and its review,
 * doc/SDL_S1.md section 2.9), on a fake of LWJGL: no display, no library of OpenGL. The property of the explicit initialisation is
 * set only for such a window and given back when it closes; the bindings do not keep its functions after it, so that an AWT window
 * later in the same JVM does not get them and a stray call does not jump into a library that was unloaded.
 */
class GlContextLoaderTest {
	/** LWJGL's bindings, as far as the loader uses them, with a journal of what it was asked. */
	private static final class FakeLwjgl implements GlContextLoader.Lwjgl {
		final List<String> journal = new ArrayList<>();
		Boolean explicitInit;
		FunctionProvider provider;
		boolean platformFails;
		/** Whether the capabilities of the thread are made. */
		boolean capabilities;

		@Override
		public Boolean explicitInit() {
			return this.explicitInit;
		}

		@Override
		public void explicitInit(final Boolean value) {
			this.journal.add("explicitInit " + value);
			this.explicitInit = value;
		}

		@Override
		public boolean hasProvider() {
			return this.provider != null;
		}

		@Override
		public void create(final FunctionProvider given) {
			if (this.provider != null) {
				throw new IllegalStateException("OpenGL library has already been loaded.");
			}
			this.journal.add("create window");
			this.provider = given;
		}

		@Override
		public void createPlatform() {
			if (this.platformFails) {
				throw new UnsatisfiedLinkError("no libGL");
			}
			if (this.provider != null) {
				throw new IllegalStateException("OpenGL library has already been loaded.");
			}
			this.journal.add("create platform");
			this.provider = name -> -1L;
		}

		@Override
		public void destroy() {
			this.journal.add("destroy");
			this.provider = null;
		}

		@Override
		public void createCapabilities() {
			if (this.provider == null) {
				throw new IllegalStateException("OpenGL library has not been loaded.");
			}
			this.journal.add("capabilities");
			this.capabilities = true;
		}

		@Override
		public void clearCapabilities() {
			this.journal.add("clear capabilities");
			this.capabilities = false;
		}
	}

	/** A window: it gives the address 42 to every function while open. */
	private static final class FakeWindow implements GlContextSurface {
		final List<Runnable> closeActions = new ArrayList<>();
		boolean open = true;

		@Override
		public RenderApi api() {
			return RenderApi.OPENGL;
		}

		@Override
		public boolean isValid() {
			return this.open;
		}

		@Override
		public void runWithContext(final Runnable work) {
			work.run();
		}

		@Override
		public long procAddress(final String name) {
			return this.open ? 42L : 0L;
		}

		@Override
		public void onClose(final Runnable action) {
			this.closeActions.add(action);
		}

		/** The window closes: what was registered runs, then the context is gone. */
		void close() {
			this.closeActions.forEach(Runnable::run);
			this.open = false;
		}
	}

	private static GlContextLoader loader(final FakeLwjgl lwjgl, final List<String> defaults) {
		return new GlContextLoader(lwjgl, () -> defaults.add("defaults"));
	}

	@Test
	void nothingIsTouchedUntilAWindowThatMakesItsContextItselfLoads() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		GlContextLoaderTest.loader(lwjgl, new ArrayList<>());
		assertTrue(lwjgl.journal.isEmpty(), "building the loader does not touch LWJGL: the AWT window never sets the property");
		assertNull(lwjgl.explicitInit);
	}

	@Test
	void theFirstLoadSetsThePropertyBeforeTheProviderAndMakesTheCapabilitiesAndTheDefaults() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		final List<String> defaults = new ArrayList<>();
		final FakeWindow window = new FakeWindow();
		GlContextLoaderTest.loader(lwjgl, defaults).loadOn(window);
		assertEquals(List.of("explicitInit true", "create window", "capabilities"), lwjgl.journal);
		assertEquals(List.of("defaults"), defaults);
		assertEquals(42L, lwjgl.provider.getFunctionAddress("glClear"), "the functions come from the window");
		assertEquals(1, window.closeActions.size(), "the loader asked to be told when the window closes");
	}

	@Test
	void aSecondDeviceOnTheSameWindowMakesNewCapabilitiesAndNothingElse() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		final FakeWindow window = new FakeWindow();
		final GlContextLoader loader = GlContextLoaderTest.loader(lwjgl, new ArrayList<>());
		loader.loadOn(window);
		lwjgl.journal.clear();
		loader.loadOn(window);
		assertEquals(List.of("capabilities"), lwjgl.journal);
		assertEquals(1, window.closeActions.size(), "told once");
	}

	@Test
	void aLibraryLoadedBeforeIsReplacedByTheWindowsFunctions() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		lwjgl.provider = name -> -1L;
		GlContextLoaderTest.loader(lwjgl, new ArrayList<>()).loadOn(new FakeWindow());
		assertEquals(List.of("explicitInit true", "destroy", "create window", "capabilities"), lwjgl.journal);
	}

	@Test
	void whenTheWindowClosesTheBindingsAreGivenBackAsTheyWereSoAnAwtWindowAfterItFindsTheLibrary() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		final FakeWindow window = new FakeWindow();
		final GlContextLoader loader = GlContextLoaderTest.loader(lwjgl, new ArrayList<>());
		loader.loadOn(window);
		final FunctionProvider ofTheWindow = lwjgl.provider;
		lwjgl.journal.clear();
		window.close();
		assertEquals(List.of("clear capabilities", "destroy", "explicitInit null", "create platform"), lwjgl.journal);
		assertTrue(!lwjgl.capabilities, "a stray OpenGL call has no function to jump to");
		assertNull(lwjgl.explicitInit, "the property is unset again: it is not left behind for an AWT window");
		assertEquals(-1L, lwjgl.provider.getFunctionAddress("glClear"), "the provider is the platform's, not the window's");
		assertEquals(0L, ofTheWindow.getFunctionAddress("glClear"), "what still holds the provider of the closed window gets nothing, not an address into an unloaded library");
	}

	@Test
	void aWindowAfterAWindowLoadsAgainAndAskedToBeToldAgain() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		final GlContextLoader loader = GlContextLoaderTest.loader(lwjgl, new ArrayList<>());
		final FakeWindow first = new FakeWindow();
		loader.loadOn(first);
		first.close();
		lwjgl.journal.clear();
		final FakeWindow second = new FakeWindow();
		loader.loadOn(second);
		assertEquals(List.of("explicitInit true", "destroy", "create window", "capabilities"), lwjgl.journal, "created again (the platform's provider of the first closing is replaced)");
		assertEquals(42L, lwjgl.provider.getFunctionAddress("glClear"));
		assertEquals(1, second.closeActions.size());
		second.close();
		assertNull(lwjgl.explicitInit);
	}

	@Test
	void theWindowThatLoadedFirstClosingWhileAnotherHoldsTheBindingsLeavesThemToIt() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		final GlContextLoader loader = GlContextLoaderTest.loader(lwjgl, new ArrayList<>());
		final FakeWindow first = new FakeWindow();
		final FakeWindow second = new FakeWindow();
		loader.loadOn(first);
		loader.loadOn(second);
		lwjgl.journal.clear();
		first.close();
		assertTrue(lwjgl.journal.isEmpty(), "the second window still draws through the bindings: " + lwjgl.journal);
		assertEquals(Boolean.TRUE, lwjgl.explicitInit);
		second.close();
		assertEquals(List.of("clear capabilities", "destroy", "explicitInit null", "create platform"), lwjgl.journal);
	}

	@Test
	void aPropertyTheApplicationSetItselfIsGivenBackAndTheLibraryIsNotLoadedForIt() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		lwjgl.explicitInit = Boolean.TRUE;
		final FakeWindow window = new FakeWindow();
		GlContextLoaderTest.loader(lwjgl, new ArrayList<>()).loadOn(window);
		lwjgl.journal.clear();
		window.close();
		assertEquals(List.of("clear capabilities", "destroy", "explicitInit true"), lwjgl.journal, "explicit initialisation was the application's own choice: LWJGL stays unloaded as it asked");
		assertEquals(Boolean.TRUE, lwjgl.explicitInit);
	}

	@Test
	void aPlatformWithoutTheLibraryDoesNotFailTheClosing() {
		final FakeLwjgl lwjgl = new FakeLwjgl();
		final FakeWindow window = new FakeWindow();
		GlContextLoaderTest.loader(lwjgl, new ArrayList<>()).loadOn(window);
		lwjgl.platformFails = true;
		window.close();
		assertNull(lwjgl.provider, "nothing loaded, nothing thrown");
		assertNull(lwjgl.explicitInit);
	}
}
