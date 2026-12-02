package org.atriasoft.gale.render;

/** A readback in progress: ready at the end of the frame (at once in GL). */
public interface ReadbackTicket {
	/**
	 * Tell if the pixels are available.
	 * @return true once the frame is over (GL: at once)
	 */
	boolean isReady();

	/**
	 * The pixels.
	 * @return the data, rows top-down
	 * @throws IllegalStateException when not ready and the backend cannot wait (frame still being recorded)
	 */
	PixelData await();
}
