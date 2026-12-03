package org.atriasoft.gale.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.render.RenderApi;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * JUnit extension of the tests that run a window context or set the mode of the facade ({@code @ExtendWith}): after each
 * test the facade must follow {@link RenderApi#OPENGL} again, whatever way the test ended (a run abandoned by a timeout, a
 * context that failed to open). The mode is put back first, so that the tests of the classes that follow in the same JVM do not
 * run under the null backend, where every facade call silently does nothing, and then the test fails if it had left it changed.
 */
public final class FacadeModeGuard implements AfterEachCallback {
	@Override
	public void afterEach(final ExtensionContext context) {
		final RenderApi left = FacadeMode.set(RenderApi.OPENGL);
		assertEquals(RenderApi.OPENGL, left, "the facade mode left by " + context.getDisplayName());
	}
}
