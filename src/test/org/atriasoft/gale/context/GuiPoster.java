package org.atriasoft.gale.context;

/**
 * Test helper: posts an action to the GUI queue of a context from the calling thread, as the threads of an application do
 * ({@code postActionToGui} is protected: the package of the context sees it).
 */
public final class GuiPoster {
	private GuiPoster() {
	}

	/**
	 * Post an action to the GUI queue.
	 * @param context the context
	 * @param action what the loop of the window runs
	 */
	public static void post(final GaleContext context, final Runnable action) {
		context.postActionToGui(ignored -> action.run());
	}
}
