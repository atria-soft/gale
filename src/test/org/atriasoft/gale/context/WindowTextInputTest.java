package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The virtual keyboard of ewol ({@code keyboardShow}, {@code keyboardHide}, called when a text field takes and loses the focus)
 * reaches the window as its text input (lot S1.1); a window that does not override it keeps its keys.
 */
@Timeout(30)
@ExtendWith(FacadeModeGuard.class)
class WindowTextInputTest {

	/** The headless window, which tells what it was asked for the text input. */
	private static final class TextWindow implements WindowBackend {
		private final HeadlessWindow headless = new HeadlessWindow();
		private final List<Boolean> textInputs = new ArrayList<>();

		@Override
		public String name() {
			return "text-window";
		}

		@Override
		public void open(final WindowConfig config, final RenderApi api, final WindowListener listener) {
			this.headless.open(config, api, listener);
		}

		@Override
		public RenderSurface surface() {
			return this.headless.surface();
		}

		@Override
		public int run(final FrameDriver driver) {
			return this.headless.run(driver);
		}

		@Override
		public void setTitle(final String title) {
			this.headless.setTitle(title);
		}

		@Override
		public void setSize(final Vector2f size) {
			this.headless.setSize(size);
		}

		@Override
		public void setPosition(final Vector2f position) {
			this.headless.setPosition(position);
		}

		@Override
		public void setMonitor(final int index) {
			this.headless.setMonitor(index);
		}

		@Override
		public void setFullScreen(final boolean status) {
			this.headless.setFullScreen(status);
		}

		@Override
		public void textInput(final boolean status) {
			this.textInputs.add(status);
		}

		@Override
		public void grabPointer(final boolean status) {
			this.headless.grabPointer(status);
		}

		@Override
		public boolean isPointerGrabbed() {
			return this.headless.isPointerGrabbed();
		}

		@Override
		public List<MonitorInfo> monitors() {
			return this.headless.monitors();
		}

		@Override
		public void close() {
			this.headless.close();
		}
	}

	/** Asks for the keyboard at its first frame, gives it up at its second, ends at its third. */
	private static final class FieldApplication extends GaleApplication {
		private int frame = 0;

		FieldApplication() {
			setSize(new Vector2f(16, 16));
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.frame++;
			if (this.frame == 1) {
				keyboardShow();
			} else if (this.frame == 2) {
				keyboardHide();
			} else {
				context.stop(0);
				return;
			}
			markDrawingIsNeeded();
		}
	}

	@Test
	void theKeyboardOfAFieldIsTheTextInputOfTheWindow() {
		final TextWindow window = new TextWindow();
		final FieldApplication application = new FieldApplication();
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of(true, false), window.textInputs);
	}
}
