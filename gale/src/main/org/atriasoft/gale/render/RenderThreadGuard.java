package org.atriasoft.gale.render;

/** Checks that a call comes from the render thread (§2.10): IllegalStateException otherwise. */
public final class RenderThreadGuard {
	private volatile Thread renderThread;

	/**
	 * Guard of the thread that makes it (the usual case: the device is made on the render thread).
	 */
	public RenderThreadGuard() {
		this(Thread.currentThread());
	}

	/**
	 * Guard of a given thread.
	 * @param renderThread the render thread
	 */
	public RenderThreadGuard(final Thread renderThread) {
		this.renderThread = renderThread;
	}

	/**
	 * Move the render thread (a window system that renders on another thread).
	 * @param thread the new render thread
	 */
	public void rebind(final Thread thread) {
		this.renderThread = thread;
	}

	/**
	 * Tell if the caller is the render thread.
	 * @return true on the render thread
	 */
	public boolean isRenderThread() {
		return Thread.currentThread() == this.renderThread;
	}

	/**
	 * Refuse a call from another thread.
	 * @param operation name of the call, for the message
	 */
	public void require(final String operation) {
		final Thread expected = this.renderThread;
		if (Thread.currentThread() != expected) {
			throw new IllegalStateException(operation + " must run on the render thread (" + expected.getName() + "), not on "
					+ Thread.currentThread().getName());
		}
	}
}
