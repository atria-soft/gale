package org.atriasoft.gale.render.shader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs a command-line tool of the shader chain with a real time limit. The output goes to a temporary file instead
 * of a pipe read to its end: reading a pipe before {@code waitFor} would block as long as the tool lives, whatever
 * the timeout says.
 */
final class ToolProcess {
	/**
	 * What a run gave.
	 * @param timedOut true when the tool was still running after the limit and was killed
	 * @param exit the exit code, -1 when it timed out
	 * @param output standard output and error together
	 */
	record Result(boolean timedOut, int exit, String output) {
	}

	private ToolProcess() {
	}

	/**
	 * Run a command and wait for it at most {@code timeoutSeconds}.
	 *
	 * @param command the command and its arguments
	 * @param directory the working directory, null for the current one
	 * @param timeoutSeconds the time limit
	 * @return what it gave; a tool that outlives the limit is destroyed
	 * @throws IOException when the tool cannot be started
	 * @throws InterruptedException when the thread is interrupted while waiting; the tool is destroyed
	 */
	static Result run(final List<String> command, final Path directory, final long timeoutSeconds) throws IOException, InterruptedException {
		final Path capture = Files.createTempFile("gale-tool", ".out");
		try {
			final ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(capture.toFile());
			if (directory != null) {
				builder.directory(directory.toFile());
			}
			final Process process = builder.start();
			final boolean finished;
			try {
				finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
			} catch (final InterruptedException e) {
				process.destroyForcibly();
				throw e;
			}
			if (!finished) {
				process.destroyForcibly();
				process.waitFor(5, TimeUnit.SECONDS);
				return new Result(true, -1, read(capture));
			}
			return new Result(false, process.exitValue(), read(capture));
		} finally {
			Files.deleteIfExists(capture);
		}
	}

	private static String read(final Path file) throws IOException {
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
	}
}
