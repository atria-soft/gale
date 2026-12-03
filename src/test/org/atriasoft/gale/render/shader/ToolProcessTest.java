package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The runner of the shader tools: the time limit applies even to a tool that never answers. */
class ToolProcessTest {
	private static boolean hasSh() {
		return Files.isExecutable(Path.of("/bin/sh"));
	}

	@Test
	void aToolThatOutlivesTheLimitIsKilledAndReported() throws IOException, InterruptedException {
		assumeTrue(hasSh(), "no /bin/sh");
		final long start = System.nanoTime();
		final ToolProcess.Result result = ToolProcess.run(List.of("/bin/sh", "-c", "echo started; sleep 30"), null, 1);
		final long seconds = (System.nanoTime() - start) / 1_000_000_000L;
		assertTrue(result.timedOut());
		assertTrue(seconds < 15, "returned after " + seconds + " s, the limit is not applied");
		assertTrue(result.output().contains("started"), "what the tool wrote before the kill is kept");
	}

	@Test
	void aToolThatWritesALotBeforeEndingIsNotBlocked() throws IOException, InterruptedException {
		assumeTrue(hasSh(), "no /bin/sh");
		final ToolProcess.Result result = ToolProcess.run(List.of("/bin/sh", "-c", "head -c 3000000 /dev/zero | tr '\\0' x; echo done >&2; exit 3"), null, 20);
		assertFalse(result.timedOut());
		assertEquals(3, result.exit());
		assertTrue(result.output().endsWith("done\n"));
	}

	@Test
	void aToolThatDoesNotExistIsAnIoError() {
		try {
			ToolProcess.run(List.of("/nonexistent/tool"), null, 5);
			throw new AssertionError("no exception");
		} catch (final IOException e) {
			assertTrue(e.getMessage().contains("/nonexistent/tool"), e.getMessage());
		} catch (final InterruptedException e) {
			throw new AssertionError(e);
		}
	}
}
