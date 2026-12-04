package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The cleanup of a constructor that fails half way (RENDER_VULKAN.md section 9.1), without Vulkan. */
class CleanupStackTest {
	@Test
	void destroysInTheReverseOrderOfCreation() {
		final List<String> log = new ArrayList<>();
		final CleanupStack cleanup = new CleanupStack();
		cleanup.push("arena", () -> log.add("arena"));
		cleanup.push("device", () -> log.add("device"));
		cleanup.push("pool", () -> log.add("pool"));
		assertEquals(3, cleanup.size());
		cleanup.unwind(new RuntimeException("later step failed"));
		assertEquals(List.of("pool", "device", "arena"), log);
		assertEquals(0, cleanup.size());
	}

	@Test
	void aDestroyerThatThrowsDoesNotStopTheOthersAndIsAttachedToTheFailure() {
		final List<String> log = new ArrayList<>();
		final CleanupStack cleanup = new CleanupStack();
		cleanup.push("arena", () -> log.add("arena"));
		cleanup.push("device", () -> {
			throw new IllegalArgumentException("boom");
		});
		cleanup.push("pool", () -> log.add("pool"));
		final RuntimeException failure = new RuntimeException("later step failed");
		cleanup.unwind(failure);
		assertEquals(List.of("pool", "arena"), log);
		assertEquals(1, failure.getSuppressed().length);
		assertEquals("cleanup of device failed", failure.getSuppressed()[0].getMessage());
		assertEquals("boom", failure.getSuppressed()[0].getCause().getMessage());
	}

	@Test
	void theFailureOfAConstructorStepRunsTheDestroyersAndKeepsTheFailure() {
		final List<String> log = new ArrayList<>();
		final RuntimeException original = new RuntimeException("step 3");
		final RuntimeException thrown = assertThrows(RuntimeException.class, () -> {
			final CleanupStack cleanup = new CleanupStack();
			try {
				cleanup.push("one", () -> log.add("one"));
				cleanup.push("two", () -> log.add("two"));
				throw original;
			} catch (final RuntimeException e) {
				cleanup.unwind(e);
				throw e;
			}
		});
		assertSame(original, thrown);
		assertEquals(List.of("two", "one"), log);
	}
}
