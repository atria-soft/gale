package org.atriasoft.gale.test.apicheck;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderDevice;

/**
 * The API mode of the check: a gale application that draws the grid of {@link RenderApiCheck} through the render API alone,
 * in the frames gale opens ({@link GaleContext#getFrame()}), on whatever backend {@code Gale.run} chose. It makes no call to
 * the facade (cell 7 has no draw of the facade), so it runs on the null backend in a headless window. It draws with the
 * native twins of the programs of the check ({@code data/apicheck/native}: the only ones a Vulkan device loads). The grid is
 * made at the first frame (the AWT window makes its device at its first paint, after onCreate); the readback of each frame is
 * read at the next one, or at the end. It stops itself after its frames; the last one may be captured
 * ({@link Frame#captureWindow}, what {@link ApiCheckRun} writes as {@code api-mode.rgba}).
 */
public final class ApiCheckApplication extends GaleApplication {
	private final int frames;
	private final Consumer<RenderDevice> prepare;
	private final Consumer<PixelData> capture;
	private final Runnable finished;
	private final List<String> lifecycle = new ArrayList<>();
	private GaleContext context;
	private RenderApiCheck.ApiGrid grid;
	private ReadbackTicket pending;
	private int drawn = 0;
	private int readbacks = 0;
	private RuntimeException failure;

	/**
	 * The application.
	 * @param frames the frames to draw before it stops
	 * @param prepare given the device before the grid is made on it (a null device must learn the reflections of the programs)
	 */
	public ApiCheckApplication(final int frames, final Consumer<RenderDevice> prepare) {
		this(frames, prepare, null, null);
	}

	/**
	 * The application.
	 * @param frames the frames to draw before it stops
	 * @param prepare given the device before the grid is made on it (a null device must learn the reflections of the programs)
	 * @param capture given the window as the device holds it at the end of the last frame (rows top-down), null for none
	 * @param finished run at the very end of onDestroy, null for none (an AWT window ends the process itself: {@code Gale.run}
	 *            does not return to the caller)
	 */
	public ApiCheckApplication(final int frames, final Consumer<RenderDevice> prepare, final Consumer<PixelData> capture,
			final Runnable finished) {
		this.frames = frames;
		this.prepare = prepare;
		this.capture = capture;
		this.finished = finished;
		setSize(new Vector2f(RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT));
	}

	@Override
	public void onCreate(final GaleContext created) {
		this.context = created;
		this.lifecycle.add("onCreate");
	}

	@Override
	public void onDraw(final GaleContext drawing) {
		try {
			final Frame frame = drawing.getFrame();
			if (frame == null) {
				throw new IllegalStateException("onDraw without a frame of the device");
			}
			if (this.grid == null) {
				final RenderDevice device = drawing.getRenderDevice();
				this.prepare.accept(device);
				this.grid = new RenderApiCheck.ApiGrid(new RenderApiCheck.Scene(device), device, false, true);
			}
			awaitReadback();
			this.pending = this.grid.record(frame, 0L);
			this.drawn++;
			if (this.capture != null && this.drawn == this.frames) {
				// delivered by the end of the next frame, before onDestroy at the latest: only read it from the verdict
				frame.captureWindow(this.capture);
			}
		} catch (final RuntimeException ex) {
			this.failure = ex;
			throw ex;
		}
		if (this.drawn >= this.frames) {
			drawing.stop();
		} else {
			markDrawingIsNeeded();
		}
	}

	@Override
	public void onDestroy(final GaleContext destroyed) {
		try {
			// the last readback: if it fails, the verdict must still be given, with the failure in it
			awaitReadback();
		} catch (final RuntimeException ex) {
			this.failure = ex;
		} finally {
			this.lifecycle.add("onDestroy");
			if (this.finished != null) {
				this.finished.run();
			}
		}
	}

	/** The readback of the last frame recorded, ready since that frame closed. */
	private void awaitReadback() {
		if (this.pending == null) {
			return;
		}
		final PixelData pixels = this.pending.await();
		this.pending = null;
		if (pixels.width() != RenderApiCheck.CELL || pixels.height() != RenderApiCheck.CELL) {
			throw new IllegalStateException("the readback of cell 5 is " + pixels.width() + "x" + pixels.height());
		}
		this.readbacks++;
	}

	/**
	 * The context given to onCreate.
	 * @return the context, null before
	 */
	public GaleContext context() {
		return this.context;
	}

	/**
	 * The calls of the life cycle seen: onCreate, onDestroy.
	 * @return the calls in order
	 */
	public List<String> lifecycle() {
		return this.lifecycle;
	}

	/**
	 * Frames recorded.
	 * @return the count
	 */
	public int framesDrawn() {
		return this.drawn;
	}

	/**
	 * Readbacks read.
	 * @return the count
	 */
	public int readbacks() {
		return this.readbacks;
	}

	/**
	 * What failed in a draw.
	 * @return the error, null when none
	 */
	public RuntimeException failure() {
		return this.failure;
	}
}
