package org.atriasoft.gale;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * {@link Gale#run} never returns silently when no window can be made: a {@code main} that ignores the result must end with
 * a failure.
 */
@ExtendWith(FacadeModeGuard.class)
class GaleRunTest {
	private static void restore(final String key, final String value) {
		if (value == null) {
			System.clearProperty(key);
		} else {
			System.setProperty(key, value);
		}
	}

	@Test
	void anUnknownBackendThrowsInsteadOfReturning() {
		final String backend = System.getProperty(Backends.BACKEND_PROPERTY);
		try {
			System.setProperty(Backends.BACKEND_PROPERTY, "metal");
			final GaleStartException ex = assertThrows(GaleStartException.class, () -> Gale.run(new GaleApplication() {
			}, new String[0]));
			assertTrue(ex.getMessage().contains("'metal'") && ex.getMessage().contains("gl, vulkan, null"), ex.getMessage());
			assertInstanceOf(IllegalArgumentException.class, ex.getCause());
		} finally {
			GaleRunTest.restore(Backends.BACKEND_PROPERTY, backend);
		}
	}

	@Test
	void anUnknownWindowThrowsInsteadOfReturning() {
		final String window = System.getProperty(Backends.WINDOW_PROPERTY);
		try {
			System.setProperty(Backends.WINDOW_PROPERTY, "sdl3");
			final GaleStartException ex = assertThrows(GaleStartException.class, () -> Gale.run(new GaleApplication() {
			}, new String[0]));
			assertTrue(ex.getMessage().contains("'sdl3'"), ex.getMessage());
		} finally {
			GaleRunTest.restore(Backends.WINDOW_PROPERTY, window);
		}
	}
}
