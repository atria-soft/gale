package org.atriasoft.gale.window.sdl;

import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;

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
	private final Runnable swap;
	private int interval = GlPresenter.UNSET;

	/**
	 * @param driver the real driver
	 * @param vsync whether the window waits for the vertical blank now
	 * @param setInterval sets the swap interval (0 or 1) of the current context, false when it cannot
	 * @param swap swaps the buffers of the window
	 */
	GlPresenter(final FrameDriver driver, final BooleanSupplier vsync, final IntPredicate setInterval, final Runnable swap) {
		this.driver = driver;
		this.vsync = vsync;
		this.setInterval = setInterval;
		this.swap = swap;
	}

	/** Set the interval the window asks when it is not the one set on the context: tried once per value. */
	private void applyInterval() {
		final int wanted = this.vsync.getAsBoolean() ? 1 : 0;
		if (wanted == this.interval) {
			return;
		}
		this.interval = wanted;
		if (this.setInterval.test(wanted)) {
			GlPresenter.LOGGER.debug("OpenGL swap interval {}", wanted);
		} else {
			GlPresenter.LOGGER.debug("The OpenGL swap interval cannot be set to {}: the driver's default stays", wanted);
		}
	}

	@Override
	public void surfaceCreated() {
		// a new context starts with the default of its driver
		this.interval = GlPresenter.UNSET;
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
			this.swap.run();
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
