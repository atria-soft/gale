package org.atriasoft.gale.render.vk;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * A VkPipeline asked for ahead of its first draw ({@link VkPipelines#prepare}), compiled by another thread. The render thread
 * ends it, in one of two ways: {@link #take} when a draw needs it, that compiles it at once when no thread began, so that a
 * draw never waits for a turn; {@link #abandon} when its program goes. Either way the handle has one owner. Pure.
 */
final class VkPipelineJob {
	/** Threads that compile at once: half of the processors, for the others to go on with the start of the program. */
	private static final int THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
	private static final long IDLE_SECONDS = 5;

	/**
	 * What a compilation gives.
	 * @param handle the VkPipeline
	 * @param feedbackFlags the flags of its VkPipelineCreationFeedback
	 * @param duration how long the driver says it took, in nanoseconds
	 */
	record Made(long handle, int feedbackFlags, long duration) {
	}

	private final Supplier<Made> compilation;
	private final AtomicBoolean begun = new AtomicBoolean();
	private final CompletableFuture<Made> made = new CompletableFuture<>();

	VkPipelineJob(final Supplier<Made> compilation) {
		this.compilation = compilation;
	}

	/** Threads that end when idle, made at the first job. */
	private static final class Workers {
		private static final ThreadPoolExecutor POOL = Workers.pool();

		private static ThreadPoolExecutor pool() {
			final ThreadPoolExecutor out = new ThreadPoolExecutor(VkPipelineJob.THREADS, VkPipelineJob.THREADS, VkPipelineJob.IDLE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
				final Thread thread = new Thread(task, "gale-vk-pipelines");
				thread.setDaemon(true);
				return thread;
			});
			out.allowCoreThreadTimeOut(true);
			return out;
		}
	}

	/** Have it compiled by another thread. */
	void start() {
		Workers.POOL.execute(this::run);
	}

	/** Compile it here, unless someone began. */
	void run() {
		if (!this.begun.compareAndSet(false, true)) {
			return;
		}
		try {
			this.made.complete(this.compilation.get());
		} catch (final RuntimeException | Error e) {
			this.made.completeExceptionally(e);
		}
	}

	/** @return whether {@link #take} answers without a wait */
	boolean isDone() {
		return this.made.isDone();
	}

	/**
	 * The pipeline, compiled here when no thread began, waited for when one did.
	 * @return the pipeline, now the caller's
	 * @throws org.atriasoft.gale.render.RenderException when the driver refused it
	 */
	Made take() {
		this.run();
		try {
			return this.made.join();
		} catch (final CompletionException e) {
			if (e.getCause() instanceof final RuntimeException cause) {
				throw cause;
			}
			if (e.getCause() instanceof final Error cause) {
				throw cause;
			}
			throw e;
		}
	}

	/**
	 * Give it up: not compiled when no thread began, waited for when one did.
	 * @return the handle to destroy, 0 when there is none
	 */
	long abandon() {
		if (this.begun.compareAndSet(false, true)) {
			return 0;
		}
		try {
			return this.made.join().handle();
		} catch (final CompletionException _) {
			return 0;
		}
	}
}
