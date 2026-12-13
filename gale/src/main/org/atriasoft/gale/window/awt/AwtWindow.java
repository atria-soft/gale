package org.atriasoft.gale.window.awt;

import java.awt.AWTEvent;
import java.awt.AWTException;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Frame;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InvocationEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.SurfaceListener;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.pick.ChainedScreenPicker;
import org.atriasoft.gale.window.pick.PortalScreenPicker;
import org.atriasoft.gale.window.pick.ScreenPicker;
import org.atriasoft.gale.window.pick.SessionKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The AWT window ({@code -Dgale.window=awt}, RENDER_API.md section 6): a {@link JFrame} that holds the surface the render
 * backend gives for its API ({@link AwtSurfaceFactory}: the OpenGL canvas of {@code render.gl}), listens to its input
 * ({@link TypedCharacters} for the characters) and runs the loop of the application on the event dispatch thread, one frame
 * per {@link SwingUtilities#invokeLater}: the events, a frame drawn through the surface, the events again, then a wait for
 * the rest of the frame time. The event dispatch thread is the GUI thread and the render thread. At the end of the
 * application the window is disposed and the process exits with the code of the application.
 */
public final class AwtWindow implements WindowBackend, MouseListener, MouseMotionListener, KeyListener, MouseWheelListener {
	private static final Logger LOGGER = LoggerFactory.getLogger(AwtWindow.class);
	private static final int MAX_MANAGE_INPUT = 15;
	private static final long NANOS_PER_MS = 1_000_000L;

	private final boolean[] inputIsPressed = new boolean[AwtWindow.MAX_MANAGE_INPUT];
	/** The size of the surface, read before each frame: the pointer positions are given from its bottom-left corner. */
	private Vector2f decoratedWindowsSize = Vector2f.ZERO;
	private Vector2f cursorPos = Vector2f.ZERO;
	private final Vector2f cursorSize = Vector2f.ZERO;
	private final KeySpecial guiKeyBoardMode = new KeySpecial();
	/** The keys held and the releases held back, to send a held key as one press, repeats, then one release. */
	private final KeyRepeats<KeyEvent> keyRepeats = new KeyRepeats<>();
	/** The character of each key, the same from its press to its release (Control does not make it a control code). */
	private final TypedCharacters typedCharacters = new TypedCharacters();
	private JFrame frame;
	/** Whether the frame fills its screen, as {@link #setFullScreen} left it. */
	private boolean fullScreen = false;
	private AwtSurface surface;
	private WindowListener listener;
	/** What draws the frames, given by {@link #run}: the surface calls it back from its first frame on. */
	private volatile FrameDriver driver;
	/** The refresh rate of the display, read again when the window changes display. */
	private final AwtPacing.RefreshRate refreshRate = new AwtPacing.RefreshRate();
	/** Whether the turn of the loop in progress drew a frame (the GUI thread). */
	private boolean frameDrawn;
	/** Not null while the pointer is grabbed. Written on the event dispatch thread, like all the input; read from any thread by {@link #isPointerGrabbed}. */
	private volatile Robot robot = null;
	/** The rule of the first motion of a grabbed pointer (dropped, as under SDL): the jump from the pointer to the centre. */
	private final GrabbedMotion grabbedMotion = new GrabbedMotion();
	/** The shapes of the cursor, made once. */
	private final AwtCursors cursors = new AwtCursors();
	/** The drops of other programs on the surface (files, texts): made when the window opens. */
	private AwtDropTarget dropTarget;
	/** The shape asked last, shown unless the pointer is grabbed. */
	private volatile Cursor cursor = Cursor.arrow;
	/** The ways to pick a color on the screen, in order of preference. */
	private final ScreenPicker screenPicker = new ChainedScreenPicker(List.of(new PortalScreenPicker(),
			new AwtScreenPicker(SessionKind.detect(System.getenv(), System.getProperty("os.name")))));

	@Override
	public String name() {
		return AwtWindowProvider.NAME;
	}

	/** The toolkit of AWT, the refresh rate and the scale of the screen of the window (the Session: line). */
	@Override
	public String describe() {
		final String toolkit = Toolkit.getDefaultToolkit().getClass().getSimpleName();
		if (GraphicsEnvironment.isHeadless()) {
			return AwtWindowProvider.NAME + " (" + toolkit + ", headless)";
		}
		final JFrame shown = this.frame;
		GraphicsConfiguration configuration = shown == null ? null : shown.getGraphicsConfiguration();
		if (configuration == null) {
			configuration = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
		}
		final int hertz = configuration.getDevice().getDisplayMode().getRefreshRate();
		return String.format(Locale.ROOT, "%s (%s), display %s, scale %.2f", AwtWindowProvider.NAME, toolkit,
				hertz > 0 ? hertz + " Hz" : "refresh rate unknown", configuration.getDefaultTransform().getScaleX());
	}

	@Override
	public double displayHertz() {
		if (GraphicsEnvironment.isHeadless()) {
			return 0.0;
		}
		final JFrame shown = this.frame;
		GraphicsConfiguration configuration = shown == null ? null : shown.getGraphicsConfiguration();
		if (configuration == null) {
			configuration = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
		}
		// read again only when the window is on another display (the loop asks once a second)
		final GraphicsConfiguration read = configuration;
		return this.refreshRate.get(read, () -> read.getDevice().getDisplayMode().getRefreshRate());
	}

	@Override
	public RenderSurface surface() {
		return this.surface;
	}

	@Override
	public void open(final WindowConfig config, final RenderApi api, final WindowListener windowListener) {
		if (this.frame != null) {
			throw new IllegalStateException("the AWT window is open already");
		}
		final AwtSurfaceFactory factory = AwtSurfaceFactory.find(api);
		if (factory == null) {
			throw new IllegalArgumentException("the AWT window has no surface for the render API " + api);
		}
		this.listener = Objects.requireNonNull(windowListener, "listener");
		// The size, position and monitor asked by the application are read BEFORE the window is created: no "create at
		// 800x600 then resize" flash.
		// the class of the window is read when its peer is made: set it before the first frame exists
		AwtIdentity.applyClassName(config.applicationName());
		this.frame = new JFrame(config.title());
		AwtIdentity.applyIcons(this.frame, config.icons());
		// Closing the window asks the application (onKillDemand); it ends through stop(), see run().
		this.frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
		this.frame.addWindowListener(new WindowAdapter() {
			@Override
			public void windowClosing(final WindowEvent e) {
				AwtWindow.this.listener.closeRequested();
			}
		});
		this.frame.setLayout(new BorderLayout());
		this.frame.setPreferredSize(new Dimension((int) config.size().x(), (int) config.size().y()));
		this.surface = factory.create(new SurfaceListener() {
			@Override
			public void surfaceCreated() {
				requireDriver().surfaceCreated();
			}

			@Override
			public boolean drawFrame() {
				return AwtWindow.this.drawFrame();
			}
		});
		// before its first render: the swap interval is set when its context is made
		this.surface.setVsync(config.vsync());
		final Component component = this.surface.component();
		this.frame.add(component, BorderLayout.CENTER);
		this.frame.pack();
		// Place the window: explicit position > monitor > centered fallback.
		if (config.position() != null) {
			this.frame.setLocation((int) config.position().x(), (int) config.position().y());
		} else if (config.monitorIndex() >= 0) {
			centerOnMonitor(config.monitorIndex());
		} else {
			this.frame.setLocationRelativeTo(null);
		}
		// Listen for user-initiated resize/move so the application can react and persist them.
		this.frame.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentMoved(final ComponentEvent e) {
				final Point p = AwtWindow.this.frame.getLocation();
				AwtWindow.this.listener.moved(new Vector2f(p.x, p.y));
				final int newMonitor = computeMonitorIndex(AwtWindow.this.frame.getBounds());
				AwtWindow.this.listener.monitorChanged(newMonitor);
			}

			@Override
			public void componentResized(final ComponentEvent e) {
				// The frame of the surface already detects size changes (drawFrame) and reports them.
				// We don't duplicate the call here to avoid reporting the frame size (which includes
				// decorations) instead of the canvas (drawable) size.
			}
		});
		this.frame.setVisible(true);
		// Seed the context's known position from what AWT actually placed us at.
		final Point placed = this.frame.getLocation();
		this.listener.placed(new Vector2f(placed.x, placed.y), computeMonitorIndex(this.frame.getBounds()));
		component.requestFocus();
		component.addMouseListener(this);
		component.addMouseMotionListener(this);
		component.addKeyListener(this);
		component.addMouseWheelListener(this);
		component.addFocusListener(new FocusAdapter() {
			@Override
			public void focusGained(final FocusEvent e) {
				// the focus coming back while grabbed: the pointer is recentred, the jump is not a move of the aim
				AwtWindow.this.grabbedMotion.focusGained();
				AwtWindow.this.listener.focusChanged(true);
			}

			@Override
			public void focusLost(final FocusEvent e) {
				// grabbed without the focus, the pointer is the one of the desktop: its motions are not an aim
				AwtWindow.this.grabbedMotion.focusLost();
				// a release held back is sent now: the press of its pair would have come with it
				AwtWindow.this.sendReleases(AwtWindow.this.keyRepeats.takeAll());
				AwtWindow.this.listener.focusChanged(false);
			}
		});
		this.dropTarget = new AwtDropTarget(component, this.listener);
		deliverFocusTraversalKeys(component);
		this.frame.transferFocus();
	}

	private FrameDriver requireDriver() {
		final FrameDriver current = this.driver;
		if (current == null) {
			throw new IllegalStateException("the surface of the AWT window draws before run()");
		}
		return current;
	}

	/**
	 * A frame of the surface, on the GUI thread with its context current: the size of the surface first (a resize is
	 * reported), then the frame of the application. Nothing at all once the render device could not be made.
	 * @return true when drawn: the surface presents it
	 */
	private boolean drawFrame() {
		final FrameDriver frameDriver = requireDriver();
		if (!frameDriver.canDraw()) {
			// no device: the application stops at the next loop, and its draw needs one (VertexArray, the resources)
			return false;
		}
		// Check for resize
		final Component component = this.surface.component();
		final int w = component.getWidth();
		final int h = component.getHeight();
		if (this.decoratedWindowsSize.x() != w || this.decoratedWindowsSize.y() != h) {
			this.decoratedWindowsSize = new Vector2f(w, h);
			final Rectangle bounds = component.getBounds();
			this.listener.resized(new Vector2f(bounds.width, bounds.height));
		}
		// Draw only if needed
		final boolean drawn = frameDriver.drawFrame();
		this.frameDrawn |= drawn;
		return drawn;
	}

	@Override
	public void grabPointer(final boolean status) {
		if (status) {
			try {
				this.robot = new Robot();
				this.grabbedMotion.grab(true);
				hideCursor();
			} catch (final AWTException e) {
				LOGGER.error("Cannot grab the pointer", e);
			}
		} else {
			this.robot = null;
			this.grabbedMotion.grab(false);
			// the shape asked while the pointer was grabbed shows again
			if (this.frame != null) {
				showCursor();
			}
		}
	}

	@Override
	public boolean isPointerGrabbed() {
		return this.robot != null;
	}

	/**
	 * Show a shape of the cursor over the window: the surface shows it (a cursor of the surface hides the one of its frame),
	 * the frame too for its borders. A grabbed pointer stays hidden: the shape shows again at the release.
	 * @param newCursor the shape
	 */
	@Override
	public void setCursor(final Cursor newCursor) {
		this.cursor = Objects.requireNonNull(newCursor, "cursor");
		if (this.frame != null && this.robot == null) {
			showCursor();
		}
	}

	@Override
	public boolean canPickScreenColor() {
		return this.screenPicker.isSupported();
	}

	/**
	 * The portal of the desktop first (the only way under Wayland), then a {@link Robot} over a capture of the screens
	 * ({@link AwtScreenPicker}; X11, Windows, macOS).
	 */
	@Override
	public ColorPickHandle pickScreenColor(final Consumer<ColorPickResult> onResult) {
		return this.screenPicker.pick(onResult);
	}

	/** The pointer of a drag of another program shows a copy, or a refusal, as the application answered. */
	@Override
	public void acceptDrop(final boolean accept) {
		if (this.dropTarget != null) {
			this.dropTarget.setAccept(accept);
		}
	}

	private void hideCursor() {
		this.cursors.apply(Cursor.none, this.frame, this.surface.component());
	}

	private void showCursor() {
		this.cursors.apply(this.cursor, this.frame, this.surface.component());
	}

	/** The number of the key of an event, its own for each key ({@link TypedCharacters#keyOf}). */
	private static int getUniqueIndex(final KeyEvent e) {
		return TypedCharacters.keyOf(e.getKeyCode(), e.getExtendedKeyCode(), e.getKeyLocation());
	}

	/**
	 * Let Tab and Shift+Tab (Control held or not) reach the key listener of a component as any other key. AWT keeps
	 * them to move its focus from one component to the next: its keyboard focus manager consumes them before any
	 * listener, so the application never saw them (no focus traversal in ewol, no score table on a held Tab). The
	 * surface is the only component of the window: AWT has nothing to move the focus to, the application moves its own.
	 * @param component the component that receives the keys
	 */
	static void deliverFocusTraversalKeys(final Component component) {
		component.setFocusTraversalKeysEnabled(false);
	}

	/**
	 * Move the frame so it is centered on the given monitor index. If the index is invalid,
	 * the call is silently ignored and the system default position is used.
	 */
	private void centerOnMonitor(final int index) {
		final GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
		if (index < 0 || index >= devices.length) {
			this.frame.setLocationRelativeTo(null);
			return;
		}
		final GraphicsConfiguration cfg = devices[index].getDefaultConfiguration();
		final Rectangle b = cfg.getBounds();
		final Dimension fs = this.frame.getSize();
		final int x = b.x + Math.max(0, (b.width - fs.width) / 2);
		final int y = b.y + Math.max(0, (b.height - fs.height) / 2);
		this.frame.setLocation(x, y);
	}

	/**
	 * Determine which monitor index best contains the given window bounds.
	 * Picks the monitor with the largest overlap with the window rectangle.
	 * @return monitor index, or -1 if none matches.
	 */
	private static int computeMonitorIndex(final Rectangle windowBounds) {
		final GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
		int best = -1;
		long bestArea = -1;
		for (int i = 0; i < devices.length; i++) {
			final Rectangle db = devices[i].getDefaultConfiguration().getBounds();
			final Rectangle inter = db.intersection(windowBounds);
			if (inter.isEmpty()) {
				continue;
			}
			final long area = (long) inter.width * (long) inter.height;
			if (area > bestArea) {
				bestArea = area;
				best = i;
			}
		}
		return best;
	}

	/**
	 * Sends a key: a press (flagged as repeat for the auto-repeat of a held key) or a release, never both for one event.
	 */
	private void keyEvent(final KeyEvent e, final boolean pressed, final boolean thisIsAReapeateKey) {
		//LOGGER.info("event " + thisIsAReapeateKey + "   " + e.getKeyCode() + "   " + e);
		boolean find = true;
		KeyKeyboard keyInput = KeyKeyboard.UNKNOWN;
		//LOGGER.error("keyboard input " + e.getWhen() + "  " + e.getKeyCode() + "  " + e.getKeyLocation());
		switch (e.getKeyCode()) {
			//case 328: // keypad
			case KeyEvent.VK_UP:
				keyInput = KeyKeyboard.UP;
				break;
			//case 324: // keypad
			case KeyEvent.VK_LEFT:
				keyInput = KeyKeyboard.LEFT;
				break;
			//case 326: // keypad
			case KeyEvent.VK_RIGHT:
				keyInput = KeyKeyboard.RIGHT;
				break;
			//case 323: // keypad
			case KeyEvent.VK_DOWN:
				keyInput = KeyKeyboard.DOWN;
				break;
			//case 329: // keypad
			case KeyEvent.VK_PAGE_UP:
				keyInput = KeyKeyboard.PAGE_UP;
				break;
			//case 323: // keypad
			case KeyEvent.VK_PAGE_DOWN:
				keyInput = KeyKeyboard.PAGE_DOWN;
				break;
			//case 327: // keypad
			case KeyEvent.VK_HOME:
				keyInput = KeyKeyboard.START;
				break;
			//case 321: // keypad
			case KeyEvent.VK_END:
				keyInput = KeyKeyboard.END;
				break;
			case KeyEvent.VK_PRINTSCREEN:
				keyInput = KeyKeyboard.STOP_DEFIL;
				break;
			case KeyEvent.VK_PAUSE:
				keyInput = KeyKeyboard.WAIT;
				break;
			//case 320: // keypad
			case KeyEvent.VK_INSERT:
				keyInput = KeyKeyboard.INSERT;
				if (!pressed) {
					if (this.guiKeyBoardMode.getInsert()) {
						this.guiKeyBoardMode.setInsert(false);
					} else {
						this.guiKeyBoardMode.setInsert(true);
					}
				}
				break;
			//case 84:  keyInput = KeyboardCenter; break; // Keypad
			case KeyEvent.VK_F1:
				keyInput = KeyKeyboard.F1;
				break;
			case KeyEvent.VK_F2:
				keyInput = KeyKeyboard.F2;
				break;
			case KeyEvent.VK_F3:
				keyInput = KeyKeyboard.F3;
				break;
			case KeyEvent.VK_F4:
				keyInput = KeyKeyboard.F4;
				break;
			case KeyEvent.VK_F5:
				keyInput = KeyKeyboard.F5;
				break;
			case KeyEvent.VK_F6:
				keyInput = KeyKeyboard.F6;
				break;
			case KeyEvent.VK_F7:
				keyInput = KeyKeyboard.F7;
				break;
			case KeyEvent.VK_F8:
				keyInput = KeyKeyboard.F8;
				break;
			case KeyEvent.VK_F9:
				keyInput = KeyKeyboard.F9;
				break;
			case KeyEvent.VK_F10:
				keyInput = KeyKeyboard.F10;
				break;
			case KeyEvent.VK_F11:
				keyInput = KeyKeyboard.F11;
				break;
			case KeyEvent.VK_F12:
				keyInput = KeyKeyboard.F12;
				break;
			case KeyEvent.VK_CAPS_LOCK:
				keyInput = KeyKeyboard.CAP_LOCK;
				this.guiKeyBoardMode.setCapsLock(pressed);
				break;
			case KeyEvent.VK_SHIFT:
				if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_LEFT) {
					keyInput = KeyKeyboard.SHIFT_LEFT;
					this.guiKeyBoardMode.setShiftLeft(pressed);
					break;
				}
				if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT) {
					keyInput = KeyKeyboard.SHIFT_LEFT;
					this.guiKeyBoardMode.setShiftRight(pressed);
					break;
				}
			case KeyEvent.VK_CONTROL:
				if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_LEFT) {
					keyInput = KeyKeyboard.CTRL_LEFT;
					this.guiKeyBoardMode.setCtrlLeft(pressed);
					break;
				}
				if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT) {
					keyInput = KeyKeyboard.CTRL_RIGHT;
					this.guiKeyBoardMode.setCtrlRight(pressed);
					break;
				}
			case KeyEvent.VK_META:
				if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_LEFT) {
					keyInput = KeyKeyboard.META_LEFT;
					this.guiKeyBoardMode.setMetaLeft(pressed);
					break;
				}
				if (e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT) {
					keyInput = KeyKeyboard.META_RIGHT;
					this.guiKeyBoardMode.setMetaRight(pressed);
					break;
				}
			case KeyEvent.VK_ALT:
				keyInput = KeyKeyboard.ALT_LEFT;
				this.guiKeyBoardMode.setAltLeft(pressed);
				break;
			case KeyEvent.VK_ALT_GRAPH:
				keyInput = KeyKeyboard.ALT_RIGHT;
				this.guiKeyBoardMode.setAltRight(pressed);
				break;
			case KeyEvent.VK_CONTEXT_MENU:
				keyInput = KeyKeyboard.CONTEXT_MENU;
				break;
			case KeyEvent.VK_NUM_LOCK:
				keyInput = KeyKeyboard.NUM_LOCK;
				this.guiKeyBoardMode.setNumLock(pressed);
				break;
			case KeyEvent.VK_DELETE: // Suppr on keypad
				find = false;
				if (this.guiKeyBoardMode.getNumLock()) {
					this.listener.keyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
							(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, '.');
				} else {
					this.listener.keyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
							(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, (char) 0x7F);
				}
				break;
			case KeyEvent.VK_TAB: // special case for TAB
				find = false;
				this.listener.keyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
						(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, (char) 0x09);
				break;
			default:
				find = false;
				final char typed = typedCharacter(e, pressed);
				this.listener.keyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
						(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, typed);
		}
		if (find) {
			this.listener.keyboard(this.guiKeyBoardMode, keyInput, (pressed ? KeyStatus.down : KeyStatus.up),
					thisIsAReapeateKey, (char) 0);
		}
	}

	/**
	 * The character of a character key ({@link TypedCharacters}): with Control alone the symbol of the key
	 * rather than a control code, and at its release the one of its press.
	 */
	private char typedCharacter(final KeyEvent e, final boolean pressed) {
		if (pressed) {
			return this.typedCharacters.pressed(e.getKeyChar(), e.getKeyCode(), e.getExtendedKeyCode(),
					e.getKeyLocation(), e.getModifiersEx());
		}
		return this.typedCharacters.released(e.getKeyChar(), e.getKeyCode(), e.getExtendedKeyCode(),
				e.getKeyLocation(), e.getModifiersEx());
	}

	@Override
	public void keyPressed(final KeyEvent e) {
		// A key held already (Windows, macOS) or the press of an X11 pair: a repeat, its release never sent.
		final KeyRepeats.Press<KeyEvent> press = this.keyRepeats.pressed(getUniqueIndex(e), e.getWhen());
		sendReleases(press.releasesFirst());
		keyEvent(e, true, press.repeat());
	}

	@Override
	public void keyReleased(final KeyEvent e) {
		// Held back: on X11 it may be the first half of an auto-repeat (sent by the next key event, frame or focus loss).
		sendReleases(this.keyRepeats.released(getUniqueIndex(e), e.getWhen(), e));
	}

	private void sendReleases(final List<KeyEvent> releases) {
		for (final KeyEvent release : releases) {
			keyEvent(release, false, false);
		}
	}

	/**
	 * Before each frame: the releases held back are sent unless the press of their X11 pair waits in the queue. Posting an
	 * event first moves into the queue the events the toolkit thread has read, so a press read with its release is seen.
	 */
	private void sendDueReleases() {
		if (!this.keyRepeats.holding()) {
			return;
		}
		final EventQueue queue = Toolkit.getDefaultToolkit().getSystemEventQueue();
		queue.postEvent(new InvocationEvent(this, () -> {}));
		final AWTEvent next = queue.peekEvent(KeyEvent.KEY_PRESSED);
		sendReleases(this.keyRepeats.due((key, when) -> next instanceof final KeyEvent press && getUniqueIndex(press) == key
				&& KeyRepeats.pairs(when, press.getWhen())));
	}

	@Override
	public void keyTyped(final KeyEvent e) {
		// not needed with my model ...
		//LOGGER.info(" typed " + e.getKeyChar() + "  " + e);
	}

	@Override
	public void mouseClicked(final MouseEvent e) {
		//		System.out.println(e.getX());
		//		System.out.println(e.getY());
		LOGGER.debug("Mouse clicked: {} {}", e.getX(), e.getY());
	}

	@Override
	public void mouseDragged(final MouseEvent e) {
		//LOGGER.error("mouse drag ... " + e);
		mouseMoved(e);
	}

	@Override
	public void mouseEntered(final MouseEvent e) {
		final Vector2f position = this.grabbedMotion.crossing(new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY()));
		if (position == null) {
			// grabbed: an absolute position would reach the aim as a delta
			return;
		}
		this.cursorPos = position;
		this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.enter, 0, this.cursorPos);
	}

	@Override
	public void mouseExited(final MouseEvent e) {
		final Vector2f position = this.grabbedMotion.crossing(new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY()));
		if (position == null) {
			// grabbed: a fast flick leaves the canvas before the Robot recentres, and the position would reach the aim as a delta
			return;
		}
		this.cursorPos = position;
		this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.leave, 0, this.cursorPos);
	}

	@Override
	public void mouseMoved(final MouseEvent e) {
		LOGGER.trace("Mouse moved: {} {} {}", e.getX(), e.getY(), e);
		final Robot grabbing = this.robot;
		if (grabbing != null) {
			final Rectangle bounds = this.frame.getBounds();
			// one integer centre for the delta, the echo test and the Robot: no half pixel on an odd size
			final int centreX = GrabbedMotion.centre(bounds.x, bounds.width);
			final int centreY = GrabbedMotion.centre(bounds.y, bounds.height);
			final GrabbedMotion.Result result = this.grabbedMotion.motion(e.getXOnScreen(), e.getYOnScreen(), centreX, centreY);
			if (result.recentre()) {
				grabbing.mouseMove(centreX, centreY);
			}
			final Vector2f delta = result.delta();
			if (delta == null) {
				// the echo of the recentring, a window without the focus, or the jump from where the pointer was to the centre
				LOGGER.trace("Motion not sent: {}", result);
				return;
			}
			this.cursorPos = delta;
			LOGGER.debug("delta moved: {}", this.cursorPos);
		} else {
			// TODO use real size ... !!!!
			this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() + (this.cursorSize.y() - e.getY()));
		}
		// For compatibility of the Android system :
		boolean findOne = false;
		for (int iii = 0; iii < AwtWindow.MAX_MANAGE_INPUT; iii++) {
			if (this.inputIsPressed[iii]) {
				//LOGGER.debug("X11 event: bt=" << iii << " " << event.type << " = \"MotionNotify\" (" << m_cursorEventX << "," << m_cursorEventY << ")");
				this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.move, iii, this.cursorPos);
				findOne = true;
			}
		}
		if (!findOne) {
			//X11_DEBUG("X11 event: bt=" << 0 << " " << event.type << " = \"MotionNotify\" (" << m_cursorEventX << "," << m_cursorEventY << ")");
			this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.move, 0, this.cursorPos);
		}
	}

	@Override
	public void mousePressed(final MouseEvent e) {
		LOGGER.debug("Mouse pressed: {} {}", e.getX(), e.getY());
		final int button = e.getButton();
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		if (button < AwtWindow.MAX_MANAGE_INPUT) {
			this.inputIsPressed[button] = true;
		}
		this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.down, button, this.cursorPos);
	}

	@Override
	public void mouseReleased(final MouseEvent e) {
		//LOGGER.info("Mouse release:" + e.getX() + " " + e.getY());
		//		LOGGER.info("mouse value: GLFW_RELEASE" + action + " bt=" + button);
		final int button = e.getButton();
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		if (button < AwtWindow.MAX_MANAGE_INPUT) {
			this.inputIsPressed[button] = false;
		}
		this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.up, button, this.cursorPos);
	}

	@Override
	public void mouseWheelMoved(final MouseWheelEvent e) {
		//LOGGER.info("wheel_event : " + e);
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		if (e.getWheelRotation() < 0) {
			this.inputIsPressed[5] = true;
			this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.down, 5, this.cursorPos);
			this.inputIsPressed[5] = false;
			this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.up, 5, this.cursorPos);
		} else if (e.getWheelRotation() > 0) {
			this.inputIsPressed[4] = true;
			this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.down, 4, this.cursorPos);
			this.inputIsPressed[4] = false;
			this.listener.pointer(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.up, 4, this.cursorPos);
		}
	}

	@Override
	public int run(final FrameDriver frameDriver) {
		this.driver = Objects.requireNonNull(frameDriver, "driver");
		// Main loop: process events then render, with frame rate limiting.
		// Events are processed on the Swing EDT via invokeLater, rendering
		// is triggered by surface.render() which draws through drawFrame().
		final Runnable renderLoop = new Runnable() {
			@Override
			public void run() {
				if (frameDriver.isStopRequested() || !AwtWindow.this.surface.isValid()) {
					shutdownAndExit(frameDriver);
					return;
				}
				try {
					runFrame(frameDriver);
				} catch (final Throwable ex) {
					// The loop must go on: it is the only one to empty the GUI queue, and it ends the application.
					frameDriver.frameFailed(ex);
				}
				// Schedule next frame
				SwingUtilities.invokeLater(this);
			}
		};
		SwingUtilities.invokeLater(renderLoop);
		return 0;
	}

	/** Whether the window is shown and not iconified (true when there is no frame to judge): a swap of a hidden window may return at once. */
	private boolean isOnScreen() {
		final JFrame shown = this.frame;
		return shown == null || shown.isShowing() && (shown.getExtendedState() & Frame.ICONIFIED) == 0;
	}

	private void runFrame(final FrameDriver frameDriver) {
		final long frameStart = System.nanoTime();
		this.frameDrawn = false;

		// 1. Process events while we have time budget (the key releases held back first: they are real by now)
		sendDueReleases();
		frameDriver.processEvents();

		// 2. Render (the frame only draws if a redraw is needed)
		this.surface.render();

		// 3. If more events arrived during render, process them too
		//    (keeps UI responsive without waiting for next frame)
		frameDriver.processEvents();

		// 4. Wait for remaining frame budget, waking instantly on new events.
		//    Uses wait/notify on the message queue instead of polling.
		//    No sleep limiter (the frame limit is off, or follows the display and the swap paces the loop): a frame that drew goes
		//    on at once, except that a display-paced loop keeps a floor of one refresh period (a swap that returns at once must not
		//    free-run the event dispatch thread); a turn that drew nothing, or a window not on screen, waits one frame time.
		final long budget = AwtPacing.holdNanos(frameDriver.paceNanos(), this.frameDrawn, isOnScreen(), frameDriver.followsDisplay(), frameDriver.frameTimeNanos());
		final long deadline = frameStart + budget;
		long remaining = deadline - System.nanoTime();
		while (remaining > AwtWindow.NANOS_PER_MS) {
			frameDriver.waitForEvents(remaining / AwtWindow.NANOS_PER_MS);
			frameDriver.processEvents();
			remaining = deadline - System.nanoTime();
		}
	}

	/**
	 * End of the application, on the GUI thread: the application is closed with the context of the surface current (its
	 * objects are deleted), then the process ends with the exit code given to {@code stop(int)}. The window is not
	 * disposed: the X server destroys it with the connection of the process. Destroyed here, its drop site makes AWT's
	 * toolkit thread read the properties of the dead window while the JVM exits; its BadWindow errors call AWT's handler,
	 * in Java, with the display lock of Xlib held, the call never returns once the JVM is exiting, and libGLX (glvnd)
	 * waits for that lock forever in its exit handler: the process hangs after "Gale exits".
	 */
	private void shutdownAndExit(final FrameDriver frameDriver) {
		try {
			frameDriver.shutdown(this.surface);
		} catch (final Throwable ex) {
			LOGGER.error("Closing the application failed", ex);
		} finally {
			System.exit(frameDriver.finish());
		}
	}

	@Override
	public void close() {
		if (this.frame != null) {
			this.frame.dispose();
		}
	}

	/**
	 * Full screen: the window handed to its screen ({@link AwtFullScreen}), never made undecorated (a shown frame cannot be). The
	 * state reached is reported; a refusal changes nothing and is logged.
	 */
	@Override
	public void setFullScreen(final boolean status) {
		if (this.frame == null || GraphicsEnvironment.isHeadless()) {
			LOGGER.warn("Full screen {} asked of an AWT window that is not shown: nothing changes", status ? "on" : "off");
			return;
		}
		final boolean before = this.fullScreen;
		final boolean now = AwtFullScreen.apply(AwtFullScreen.of(this.frame.getGraphicsConfiguration().getDevice(), this.frame), status);
		if (now != before || now == status) {
			this.fullScreen = now;
			this.listener.fullScreenChanged(now);
		}
	}

	@Override
	public void setTitle(final String title) {
		this.frame.setTitle(title);
	}

	@Override
	public boolean usesIcons() {
		return true;
	}

	@Override
	public void setIcons(final List<BufferedImage> icons) {
		AwtIdentity.applyIcons(this.frame, icons);
	}

	/** The swap interval of the surface, set at its next render. */
	@Override
	public void setVsync(final boolean status) {
		if (this.surface != null) {
			this.surface.setVsync(status);
		}
	}

	@Override
	public void setSize(final Vector2f size) {
		if (size == null || size.x() <= 0 || size.y() <= 0) {
			LOGGER.error("Invalid size requested: {}", size);
			return;
		}
		this.frame.setSize((int) size.x(), (int) size.y());
		// pack() would shrink-to-preferred; we want exact pixel size.
		this.frame.validate();
	}

	@Override
	public void setPosition(final Vector2f position) {
		if (position == null) {
			return;
		}
		this.frame.setLocation((int) position.x(), (int) position.y());
	}

	@Override
	public void setMonitor(final int index) {
		centerOnMonitor(index);
	}

	@Override
	public List<MonitorInfo> monitors() {
		final GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
		final GraphicsDevice primary = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
		final List<MonitorInfo> out = new ArrayList<>(devices.length);
		for (int i = 0; i < devices.length; i++) {
			final Rectangle b = devices[i].getDefaultConfiguration().getBounds();
			out.add(new MonitorInfo(
					i,
					devices[i].getIDstring(),
					new Vector2f(b.x, b.y),
					new Vector2f(b.width, b.height),
					devices[i].equals(primary)));
		}
		return out;
	}
}
