package org.atriasoft.gale;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.window.WindowIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** What an application may ask of {@link GaleApplication} before {@link Gale#run}: it is remembered or ignored, never a failure. */
class GaleApplicationBeforeRunTest {
	@AfterEach
	void forget() {
		WindowIdentity.clear();
	}

	@Test
	void theCursorTheOrientationAndTheIconAreRememberedBeforeTheRun() {
		Assumptions.assumeTrue(Gale.getContext() == null, "another test left a context");
		final GaleApplication application = new GaleApplication();
		final Uri icon = new Uri("DATA", "icon.svg", "gale");
		assertDoesNotThrow(() -> application.setCursor(Cursor.text));
		assertDoesNotThrow(() -> application.setOrientation(Orientation.screenLandscape));
		assertDoesNotThrow(() -> application.setIcon(icon));
		assertEquals(Cursor.text, application.getCursor());
		assertEquals(Orientation.screenLandscape, application.getOrientation());
		assertEquals(icon, application.getIcon());
		assertEquals(icon, WindowIdentity.icon(), "the window opens with it");
	}

	@Test
	void thePreferredWindowIsRememberedByTheApplicationOrByAMainThatHasNone() {
		Assumptions.assumeTrue(Gale.getContext() == null, "another test left a context");
		final GaleApplication application = new GaleApplication();
		assertNull(application.getPreferredWindow(), "an application that asks nothing (the editors) keeps the default window");
		application.setPreferredWindow(" sdl ");
		assertEquals("sdl", application.getPreferredWindow());
		application.setPreferredWindow("  ");
		assertNull(application.getPreferredWindow());
		assertNull(WindowIdentity.preferredWindow());
		Gale.setPreferredWindow(" sdl ");
		assertEquals("sdl", WindowIdentity.preferredWindow());
		WindowIdentity.clear();
		assertNull(WindowIdentity.preferredWindow(), "it lasts for one run");
	}

	@Test
	void theScreenSaverIsAllowedUnlessTheApplicationSaysNo() {
		final GaleApplication application = new GaleApplication();
		assertTrue(application.isScreenSaverAllowed(), "the default: the screen saver may start");
		application.setScreenSaverAllowed(false);
		assertFalse(application.isScreenSaverAllowed());
		application.setScreenSaverAllowed(true);
		assertTrue(application.isScreenSaverAllowed());
	}

	@Test
	void aMainWithoutAnApplicationStopsTheScreenSaverThroughGale() {
		Gale.setScreenSaverAllowed(false);
		assertFalse(WindowIdentity.screenSaverAllowed());
		WindowIdentity.clear();
		assertTrue(WindowIdentity.screenSaverAllowed(), "it lasts for one run");
	}

	@Test
	void exitWithoutARunningContextIsIgnored() {
		Assumptions.assumeTrue(Gale.getContext() == null, "another test left a context");
		assertDoesNotThrow(() -> new GaleApplication().exit(3));
		assertNull(GaleContext.getContext());
	}

	@Test
	void aNullCursorIsRefusedAndKeepsTheLastOne() {
		Assumptions.assumeTrue(Gale.getContext() == null, "another test left a context");
		final GaleApplication application = new GaleApplication();
		application.setCursor(Cursor.text);
		application.setCursor(null);
		assertEquals(Cursor.text, application.getCursor());
	}
}
