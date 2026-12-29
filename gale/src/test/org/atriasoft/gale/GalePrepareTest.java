package org.atriasoft.gale;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceConfigurationError;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.window.WindowBackend;
import org.junit.jupiter.api.Test;

/** {@link Gale#prepare()} is a help: what fails in it never ends its thread with an error, the start says it again. */
class GalePrepareTest {
	/** A backend that notes that it was prepared, or fails at it. */
	private record Prepared(String name, List<String> seen, Error failure) implements RenderBackendProvider {
		@Override
		public int priority() {
			return 0;
		}

		@Override
		public RenderApi api() {
			return RenderApi.NONE;
		}

		@Override
		public void prepare() {
			this.seen.add(this.name);
			if (this.failure != null) {
				throw this.failure;
			}
		}

		@Override
		public RenderDevice create(final WindowBackend window) {
			throw new UnsupportedOperationException("never opened here");
		}
	}

	@Test
	void aProviderBadlyDeclaredIsLeftToTheStart() {
		assertDoesNotThrow(() -> Gale.prepare(() -> {
			throw new ServiceConfigurationError("a provider that is not there");
		}, ""));
	}

	@Test
	void aBackendThatFailsLeavesTheOthersPrepared() {
		final List<String> seen = new ArrayList<>();
		final List<RenderBackendProvider> backends = List.of(new Prepared("one", seen, new UnsatisfiedLinkError("no library")),
				new Prepared("two", seen, null));
		assertDoesNotThrow(() -> Gale.prepare(() -> backends, ""));
		assertEquals(List.of("one", "two"), seen);
		seen.clear();
		Gale.prepare(() -> backends, "TWO");
		assertEquals(List.of("two"), seen, "the one asked for only");
	}
}
