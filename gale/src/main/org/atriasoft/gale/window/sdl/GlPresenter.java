package org.atriasoft.gale.window.sdl;

import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What an OpenGL window adds around the frames of the application (doc/SDL_S1.md section 2.9): the swap interval before a frame
 * when the vertical sync setting changed, and the swap of the buffers after a frame that drew. A {@link FrameDriver} that hands
 * every call to the real one, so that {@link SdlLoop} stays the same under Vulkan, where the device presents.
 * <p>
 * The swap interval is a best effort: an OpenGL context that cannot set it (Xvfb has no swap control) keeps the default of its
 * driver, said once per value at {@code DEBUG}, never more; the pacing of {@link SdlLoop} holds the frame rate when it fails.
 */
final class GlPresenter implements FrameDriver {
	private static final Logger LOGGER = LoggerFactory.getLogger(GlPresenter.class);
	/** The interval of the context, not set yet. */
	private static final int UNSET = -1;

	private final FrameDriver driver;
	private final BooleanSupplier vsync;
	private final IntPredicate setInterval;
	private final IntSupplier currentInterval;
	private final Runnable swap;
	private int interval = GlPresenter.UNSET;
	/** The swap waits for the vertical blank: the driver took the interval of 1 and says so when asked. */
	private volatile boolean blocking;

	/**
	 * @param driver the real driver
	 * @param vsync whether the window waits for the vertical blank now
	 * @param setInterval sets the swap interval (0 or 1) of the current context, false when it cannot
	 * @param currentInterval the swap interval the current context really has ({@code SDL_GL_GetSwapInterval}), read after a successful set
	 * @param swap swaps the buffers of the window
	 */
	GlPresenter(final FrameDriver driver, final BooleanSupplier vsync, final IntPredicate setInterval, final IntSupplier currentInterval,
			final Runnable swap) {
		this.driver = driver;
		this.vsync = vsync;
		this.setInterval = setInterval;
		this.currentInterval = currentInterval;
		this.swap = swap;
	}

	/**
	 * Whether the swap paces the loop: only when the driver took an interval of 1 and the context confirms it. Under Xvfb the interval
	 * is unsupported, this stays false and the loop paces itself. Any thread.
	 * @return true when the swap waits for the vertical blank
	 */
	boolean blocking() {
		return this.blocking;
	}

	/** Set the interval the window asks when it is not the one set on the context: tried once per value. */
	private void applyInterval() {
		final int wanted = this.vsync.getAsBoolean() ? 1 : 0;
		if (wanted == this.interval) {
			return;
		}
		this.interval = wanted;
		if (this.setInterval.test(wanted)) {
			final int real = this.currentInterval.getAsInt();
			this.blocking = real == 1;
			GlPresenter.LOGGER.debug("OpenGL swap interval {} (the context says {})", wanted, real);
		} else {
			GlPresenter.LOGGER.debug("The OpenGL swap interval cannot be set to {}: the driver's default stays", wanted);
		}
	}

	@Override
	public void surfaceCreated() {
		// a new context starts with the default of its driver
		this.interval = GlPresenter.UNSET;
		this.blocking = false;
		this.driver.surfaceCreated();
	}

	@Override
	public boolean canDraw() {
		return this.driver.canDraw();
	}

	@Override
	public boolean drawFrame() {
		if (!this.driver.canDraw()) {
			return this.driver.drawFrame();
		}
		this.applyInterval();
		final boolean drawn = this.driver.drawFrame();
		if (drawn) {
			// the swap blocks on the vertical blank or on the GPU: the time of the frame spent waiting (Perf: lines)
			final long start = System.nanoTime();
			this.swap.run();
			Diagnostics.perf().gpuWait(System.nanoTime() - start);
		}
		return drawn;
	}

	@Override
	public void processEvents() {
		this.driver.processEvents();
	}

	@Override
	public void waitForEvents(final long timeoutMs) {
		this.driver.waitForEvents(timeoutMs);
	}

	@Override
	public long frameTimeMs() {
		return this.driver.frameTimeMs();
	}

	@Override
	public long frameTimeNanos() {
		return this.driver.frameTimeNanos();
	}

	@Override
	public long paceNanos() {
		return this.driver.paceNanos();
	}

	@Override
	public boolean followsDisplay() {
		return this.driver.followsDisplay();
	}

	@Override
	public boolean isStopRequested() {
		return this.driver.isStopRequested();
	}

	@Override
	public void frameFailed(final Throwable error) {
		this.driver.frameFailed(error);
	}

	@Override
	public void shutdown(final RenderSurface surface) {
		this.driver.shutdown(surface);
	}

	@Override
	public int finish() {
		return this.driver.finish();
	}
}
