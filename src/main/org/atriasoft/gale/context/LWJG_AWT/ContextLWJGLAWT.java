package org.atriasoft.gale.context.LWJG_AWT;

import java.awt.AWTException;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.MemoryImageSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.DisplayManagerDraw;
import org.atriasoft.gale.Fps;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.gl.GlDevice;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.awt.AWTGLCanvas;
//import org.lwjgl.Version;
//import org.lwjgl.glfw.GLFWErrorCallback;
//import org.lwjgl.glfw.GLFWVidMode;
//import org.lwjgl.opengl.GL;
//import org.lwjgl.system.MemoryStack;
import org.lwjgl.opengl.awt.GLData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ContextLWJGLAWT extends GaleContext
		implements MouseListener, MouseMotionListener, KeyListener, MouseWheelListener {
	static final Logger LOGGER = LoggerFactory.getLogger(ContextLWJGLAWT.class);
	private static final int WIDTH = 800;
	private static final int HEIGHT = 600;
	private static final int MAX_MANAGE_INPUT = 15;
	private static final String TITLE = "Gale basic UI";
	private static long lastFrameTime;
	private static float delta;
	private static double whellOffsetY;
	private static double whellOffsetX;

	private static boolean rightButtonStateDown = false;
	private static boolean leftButtonStateDown = false;

	private static double lastMousePositionX = 0;

	private static double lastMousePositionY = 0;
	private static double currentMousePositionX = 0;
	private static double currentMousePositionY = 0;

	public static GaleContext create(final GaleApplication application, final String[] arg) {
		// TODO Auto-generated method stub
		return new ContextLWJGLAWT(application, arg);
	}

	private static long getCurrentTime() {
		return System.currentTimeMillis();
	}

	public static float getFrameTimeSecconds() {
		return ContextLWJGLAWT.delta;
	}

	private final boolean[] inputIsPressed = new boolean[ContextLWJGLAWT.MAX_MANAGE_INPUT];
	private Vector2f decoratedWindowsSize = Vector2f.ZERO;
	private Vector2f cursorPos = Vector2f.ZERO;

	private final Vector2f cursorSize = Vector2f.ZERO;
	private final Fps fps = new Fps("Main Loop", true);

	private DisplayManagerDraw drawer = null;
	// The window handle
	private final long window = 0;
	private final KeySpecial guiKeyBoardMode = new KeySpecial();
	// Generic UI properties
	private JFrame frame;
	private GLData glData;

	private AWTGLCanvas canvas;

	private Robot robot = null;

	/** Longest time between the release and the press of one auto-repeat of a held key, in milliseconds. */
	private static final long AUTO_REPEAT_PAIR_MS = 2;

	private final List<Integer> pressedKey = new ArrayList<>();
	/** Time of the last release of each key, to tell the auto-repeat of a held key from a key pressed again. */
	private final Map<Integer, Long> releasedAt = new HashMap<>();
	/** The character of each key, the same from its press to its release (Control does not make it a control code). */
	private final TypedCharacters typedCharacters = new TypedCharacters();
	private Boolean isInitialized = false;
	/** First error that ended the GUI loop, handed to the default uncaught exception handler at exit. */
	private Throwable fatalError = null;

	public ContextLWJGLAWT(final GaleApplication application, final String[] args) {
		super(application, args);
		System.out.println("Hello JOGL !");
		initWindows();
		start2ndThreadProcessing();
		this.isInitialized = true;
	}

	/** The number of the key of an event, its own for each key ({@link TypedCharacters#keyOf}). */
	private static int getUniqueIndex(final KeyEvent e) {
		return TypedCharacters.keyOf(e.getKeyCode(), e.getExtendedKeyCode(), e.getKeyLocation());
	}

	@Override
	protected void grabPointerEventsThreadGUI(final boolean status, final Vector2f forcedPosition) {
		if (status) {
			try {
				this.robot = new Robot();
				hideCursor();
			} catch (final AWTException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
		} else {
			this.robot = null;
			showCursor();
		}
	}

	private void hideCursor() {
		final int[] pixels = new int[16 * 16];
		final Image image = Toolkit.getDefaultToolkit().createImage(new MemoryImageSource(16, 16, pixels, 0, 16));
		final Cursor transparentCursor = Toolkit.getDefaultToolkit().createCustomCursor(image, new Point(0, 0),
				"invisiblecursor");
		this.frame.setCursor(transparentCursor);
	}

	/** True once the render device could not be made on the context: nothing is drawn, the application is stopping. */
	private volatile boolean noRenderDevice = false;

	/**
	 * The render device of the canvas, made in its context on the GUI thread, which draws every frame (the render
	 * thread). A context older than OpenGL 4.5 has none: the textures, buffers and programs of the resources of gale
	 * are objects of the device, so the application stops at once with the reason, rather than draw without them.
	 * <p>
	 * The canvas initializes again each time it is added to a window anew (lwjgl3-awt disposes its context when it is
	 * removed): the device of the dead context is abandoned first, as a lost context, so that its listener is removed
	 * and the resources of the dead context are forgotten rather than deleted in the new one.
	 */
	private void makeRenderDevice() {
		if (getRenderDevice() != null) {
			operatingSystemOpenGlContextDestroy();
		}
		try {
			setRenderDevice(new GlDevice());
			this.noRenderDevice = false;
		} catch (final RenderException ex) {
			// the resources of gale are objects of the device (RENDER_API.md, R2.6): without one nothing they hold is drawn,
			// and stop() only acts at the next loop: paintGL draws nothing until then
			this.noRenderDevice = true;
			LOGGER.error("No render device on this OpenGL context, the application stops (gale needs OpenGL 4.5 and 32 texture units;"
					+ " a compatibility profile below 4.5 is refused): {}. OpenGL version '{}' on '{}'",
					ex.getMessage(), GL11C.glGetString(GL11C.GL_VERSION), GL11C.glGetString(GL11C.GL_RENDERER));
			stop(1);
		}
	}

	private void initWindows() {
		// Read startup preferences from the application BEFORE creating the window.
		// This avoids the "create at 800x600 then resize" flash and lets the user pick
		// initial size, position, and monitor via setSize()/setPosition()/setMonitorIndex().
		final GaleApplication appl = getApplication();
		Vector2f initialSize = new Vector2f(WIDTH, HEIGHT);
		Vector2f initialPos = null;
		int initialMonitor = -1;
		if (appl != null) {
			final Vector2f s = appl.getSize();
			if (s != null && s.x() > 0 && s.y() > 0) {
				initialSize = s;
			}
			initialPos = appl.getPosition();
			initialMonitor = appl.getMonitorIndex();
		}

		this.frame = new JFrame("Gale base");
		// Closing the window asks the application (onKillDemand); it ends through stop(), see run().
		this.frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
		this.frame.addWindowListener(new WindowAdapter() {
			@Override
			public void windowClosing(final WindowEvent e) {
				operatingSystemStop();
			}
		});
		this.frame.setLayout(new BorderLayout());
		this.frame.setPreferredSize(new Dimension((int) initialSize.x(), (int) initialSize.y()));
		this.glData = new GLData();
		this.glData.samples = 4;
		this.glData.swapInterval = 0;
		this.frame.add(this.canvas = new AWTGLCanvas(this.glData) {
			@Override
			public void initGL() {
				System.out.println("OpenGL version: " + this.effective.majorVersion + "." + this.effective.minorVersion
						+ " (Profile: " + this.effective.profile + ")");
				GL.createCapabilities();
				OpenGL.clearColor(new Color(0.3f, 0.4f, 0.5f, 1.0f));
				OpenGL.blendFuncAuto();
				makeRenderDevice();
			}

			@Override
			public void paintGL() {
				if (ContextLWJGLAWT.this.noRenderDevice) {
					// no device: the application stops at the next loop, and its draw needs one (VertexArray, the resources)
					return;
				}
				// Check for resize
				final int w = getWidth();
				final int h = getHeight();
				if (ContextLWJGLAWT.this.decoratedWindowsSize.x() != w
						|| ContextLWJGLAWT.this.decoratedWindowsSize.y() != h) {
					ContextLWJGLAWT.this.decoratedWindowsSize = new Vector2f(w, h);
					final Rectangle bounds = ContextLWJGLAWT.this.canvas.getBounds();
					final Vector2f tmpWindowsSize = new Vector2f(bounds.width, bounds.height);
					operatingSystemResize(tmpWindowsSize);
				}
				// Draw only if needed
				final boolean didDraw = operatingSystemDraw(false);
				if (didDraw) {
					swapBuffers();
				}
			}
		}, BorderLayout.CENTER);
		this.frame.pack();
		// Place the window: explicit position > monitor > centered fallback.
		if (initialPos != null) {
			this.frame.setLocation((int) initialPos.x(), (int) initialPos.y());
		} else if (initialMonitor >= 0) {
			centerOnMonitor(initialMonitor);
		} else {
			this.frame.setLocationRelativeTo(null);
		}
		// Listen for user-initiated resize/move so the application can react and persist them.
		this.frame.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentMoved(final ComponentEvent e) {
				final Point p = ContextLWJGLAWT.this.frame.getLocation();
				operatingSystemMove(new Vector2f(p.x, p.y));
				final int newMonitor = computeMonitorIndex(ContextLWJGLAWT.this.frame.getBounds());
				operatingSystemMonitorChange(newMonitor);
			}

			@Override
			public void componentResized(final ComponentEvent e) {
				// The canvas's paintGL() already detects size changes and calls operatingSystemResize.
				// We don't duplicate the call here to avoid reporting the frame size (which includes
				// decorations) instead of the canvas (drawable) size.
			}
		});
		this.frame.setVisible(true);
		// Seed the context's known position from what AWT actually placed us at.
		final Point placed = this.frame.getLocation();
		this.windowsPos = new Vector2f(placed.x, placed.y);
		this.monitorIndex = computeMonitorIndex(this.frame.getBounds());
		this.canvas.requestFocus();
		this.canvas.addMouseListener(this);
		this.canvas.addMouseMotionListener(this);
		this.canvas.addKeyListener(this);
		this.canvas.addMouseWheelListener(this);
		this.frame.transferFocus();

		ContextLWJGLAWT.lastFrameTime = ContextLWJGLAWT.getCurrentTime();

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

	@Override
	public boolean isGrabPointerEvents() {
		return this.robot != null;
	}

	public void keyEvent(final KeyEvent e, final boolean pressed, final boolean thisIsAReapeateKey) {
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
					if (thisIsAReapeateKey) {
						operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
								(!pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, '.');
					}
					operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
							(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, '.');
				} else {
					if (thisIsAReapeateKey) {
						operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
								(!pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, (char) 0x7F);
					}
					operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
							(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, (char) 0x7F);
				}
				break;
			case KeyEvent.VK_TAB: // special case for TAB
				find = false;
				if (thisIsAReapeateKey) {
					operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
							(!pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, (char) 0x09);
				}
				operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
						(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, (char) 0x09);
				break;
			default:
				find = false;
				final char typed = typedCharacter(e, pressed);
				if (thisIsAReapeateKey) {
					operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
							(!pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, typed);
				}
				operatingSystemsetKeyboard(this.guiKeyBoardMode, KeyKeyboard.CHARACTER,
						(pressed ? KeyStatus.down : KeyStatus.up), thisIsAReapeateKey, typed);
		}
		if (find) {
			if (thisIsAReapeateKey) {
				operatingSystemsetKeyboard(this.guiKeyBoardMode, keyInput, (!pressed ? KeyStatus.down : KeyStatus.up),
						thisIsAReapeateKey);
			}
			operatingSystemsetKeyboard(this.guiKeyBoardMode, keyInput, (pressed ? KeyStatus.down : KeyStatus.up),
					thisIsAReapeateKey);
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
		final Integer internalKeyValue = getUniqueIndex(e);
		// Held already: the system repeats the press without any release (Windows, macOS).
		final boolean held = this.pressedKey.contains(internalKeyValue);
		if (!held) {
			this.pressedKey.add(internalKeyValue);
		}
		// X11 repeats a held key as a release and a press that carry the same time.
		final Long released = this.releasedAt.remove(internalKeyValue);
		final boolean pairedWithRelease = released != null && e.getWhen() - released <= AUTO_REPEAT_PAIR_MS;
		keyEvent(e, true, held || pairedWithRelease);
	}

	@Override
	public void keyReleased(final KeyEvent e) {
		final Integer internalKeyValue = getUniqueIndex(e);
		// By value: a key released without its press seen here (focus gained meanwhile) is simply not in the list.
		this.pressedKey.remove(internalKeyValue);
		this.releasedAt.put(internalKeyValue, e.getWhen());
		keyEvent(e, false, false);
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
		// TODO Auto-generated method stub
		//LOGGER.info("Mouse entered:" + e.getX() + " " + e.getY());
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.enter, 0, this.cursorPos);
	}

	@Override
	public void mouseExited(final MouseEvent e) {
		// TODO Auto-generated method stub
		//LOGGER.info("Mouse exited:" + e.getX() + " " + e.getY());
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.leave, 0, this.cursorPos);
		//this.frame.mouseMove(e, 200, 200);
	}

	@Override
	public void mouseMoved(final MouseEvent e) {
		LOGGER.trace("Mouse moved: {} {} {}", e.getX(), e.getY(), e);
		if (this.robot != null) {
			final Rectangle bounds = this.frame.getBounds();
			//LOGGER.error("         " + bounds + " windows=" + windowsSize + " deco= " + decoratedWindowsSize);
			final float refPosX = bounds.x + bounds.width / 2.0f;
			final float refPosY = bounds.y + bounds.height / 2.0f;
			if (e.getXOnScreen() == (int) refPosX && e.getYOnScreen() == (int) refPosY) {
				this.cursorPos = Vector2f.ZERO;
				return;
			}
			//LOGGER.error("         " + bounds + "  windows=" + windowsSize + " deco= " + decoratedWindowsSize);
			this.cursorPos = new Vector2f(-(e.getXOnScreen() - refPosX), (e.getYOnScreen() - refPosY));
			//this.cursorPos = new Vector2f(-(e.getXOnScreen() - refPosX), refPosY);
			this.robot.mouseMove((int) refPosX, (int) refPosY);
			LOGGER.debug("delta moved: {}", this.cursorPos);
		} else {
			// TODO use real size ... !!!!
			this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() + (this.cursorSize.y() - e.getY()));
		}
		// For compatibility of the Android system :
		boolean findOne = false;
		for (int iii = 0; iii < ContextLWJGLAWT.MAX_MANAGE_INPUT; iii++) {
			if (this.inputIsPressed[iii]) {
				//LOGGER.debug("X11 event: bt=" << iii << " " << event.type << " = \"MotionNotify\" (" << m_cursorEventX << "," << m_cursorEventY << ")");
				operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.move, iii, this.cursorPos);
				findOne = true;
			}
		}
		if (!findOne) {
			//X11_DEBUG("X11 event: bt=" << 0 << " " << event.type << " = \"MotionNotify\" (" << m_cursorEventX << "," << m_cursorEventY << ")");
			operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.move, 0, this.cursorPos);
		}
	}

	@Override
	public void mousePressed(final MouseEvent e) {
		LOGGER.debug("Mouse pressed: {} {}", e.getX(), e.getY());
		final int button = e.getButton();
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		if (button < ContextLWJGLAWT.MAX_MANAGE_INPUT) {
			this.inputIsPressed[button] = true;
		}
		operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.down, button, this.cursorPos);
	}

	@Override
	public void mouseReleased(final MouseEvent e) {
		//LOGGER.info("Mouse release:" + e.getX() + " " + e.getY());
		//		LOGGER.info("mouse value: GLFW_RELEASE" + action + " bt=" + button);
		final int button = e.getButton();
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		if (button < ContextLWJGLAWT.MAX_MANAGE_INPUT) {
			this.inputIsPressed[button] = false;
		}
		operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.up, button, this.cursorPos);
	}

	@Override
	public void mouseWheelMoved(final MouseWheelEvent e) {
		//LOGGER.info("wheel_event : " + e);
		this.cursorPos = new Vector2f(e.getX(), this.decoratedWindowsSize.y() - e.getY());
		if (e.getWheelRotation() < 0) {
			this.inputIsPressed[5] = true;
			operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.down, 5, this.cursorPos);
			this.inputIsPressed[5] = false;
			operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.up, 5, this.cursorPos);
		} else if (e.getWheelRotation() > 0) {
			this.inputIsPressed[4] = true;
			operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.down, 4, this.cursorPos);
			this.inputIsPressed[4] = false;
			operatingSystemSetInput(this.guiKeyBoardMode, KeyType.mouse, KeyStatus.up, 4, this.cursorPos);
		}
	}

	@Override
	public int run() {
		// Main loop: process events then render, with frame rate limiting.
		// Events are processed on the Swing EDT via invokeLater, rendering
		// is triggered by canvas.render() which calls paintGL().
		final Runnable renderLoop = new Runnable() {
			@Override
			public void run() {
				if (isStopRequested() || !ContextLWJGLAWT.this.canvas.isValid()) {
					shutdownAndExit();
					return;
				}
				if (ContextLWJGLAWT.this.isInitialized) {
					try {
						runFrame();
					} catch (final Throwable ex) {
						// The loop must go on: it is the only one to empty the GUI queue, and it ends the application.
						// Stop first: logging may fail too (out of memory) and must not skip the stop.
						if (ContextLWJGLAWT.this.fatalError == null) {
							ContextLWJGLAWT.this.fatalError = ex;
						}
						stop(-1);
						LOGGER.error("The GUI loop failed: the application ends", ex);
					}
				}
				// Schedule next frame
				SwingUtilities.invokeLater(this);
			}

			private void runFrame() {
				final long frameStartMs = System.currentTimeMillis();
				final long targetFrameMs = getTargetFrameTimeMs();
				final long frameDeadlineMs = frameStartMs + targetFrameMs;

				// 1. Process events while we have time budget
				processEventsGui();

				// 2. Render (paintGL will only draw if needRedraw)
				ContextLWJGLAWT.this.canvas.render();

				// 3. If more events arrived during render, process them too
				//    (keeps UI responsive without waiting for next frame)
				processEventsGui();

				// 4. Wait for remaining frame budget, waking instantly on new events.
				//    Uses wait/notify on the message queue instead of polling.
				long nowMs = System.currentTimeMillis();
				while (nowMs < frameDeadlineMs - 1) {
					final long remainingMs = frameDeadlineMs - nowMs;
					waitForGuiEvent(remainingMs);
					processEventsGui();
					nowMs = System.currentTimeMillis();
				}
			}
		};
		SwingUtilities.invokeLater(renderLoop);
		return 0;
	}

	/**
	 * End of the application, on the GUI thread: the application is destroyed
	 * with the OpenGL context current (its OpenGL objects are deleted), the
	 * window and its drawing surface are released (dispose), then the process
	 * ends with the exit code given to {@link #stop(int)}.
	 */
	private void shutdownAndExit() {
		try {
			// Its join must not wait under the lock of the drawing surface (the global AWT lock on X11).
			this.periodicThread.threadStop();
			if (this.canvas.isValid()) {
				try {
					this.canvas.runInContext(() -> operatingSystemShutdown(true));
				} catch (final RuntimeException ex) {
					LOGGER.error("Cannot close the application with its OpenGL context", ex);
					operatingSystemShutdown(false);
				}
			} else {
				// The window is gone with its OpenGL context: the application is closed all the same.
				operatingSystemShutdown(false);
			}
			this.frame.dispose();
		} catch (final Throwable ex) {
			LOGGER.error("Closing the application failed", ex);
		} finally {
			final Throwable fatal = this.fatalError;
			final Thread.UncaughtExceptionHandler handler = Thread.getDefaultUncaughtExceptionHandler();
			if (fatal != null && handler != null) {
				// The application is closed: the crash handler of the application (crash report) gets the error.
				try {
					handler.uncaughtException(Thread.currentThread(), fatal);
				} catch (final Throwable ex) {
					LOGGER.error("The uncaught exception handler failed", ex);
				}
			}
			LOGGER.info("Gale exits (code {})", getExitCode());
			System.exit(getExitCode());
		}
	}

	public void setDrawer(final DisplayManagerDraw drawer) {
		this.drawer = drawer;
	}

	@Override
	public void setFullScreenThreadGUI(final boolean status) {
		super.setFullScreen(status);
		if (status) {
			this.frame.setExtendedState(Frame.MAXIMIZED_BOTH);
			this.frame.setUndecorated(true);
		} else {
			this.frame.setExtendedState(Frame.NORMAL);
			this.frame.setUndecorated(false);
		}
	}

	@Override
	public void setIconThreadGUI(final Uri inputFile) {

	}

	/****************************************************************************************/
	@Override
	public void setTitleThreadGUI(final String title) {
		this.frame.setTitle(title);
	}

	@Override
	protected void setSizeThreadGUI(final Vector2f size) {
		if (size == null || size.x() <= 0 || size.y() <= 0) {
			LOGGER.error("Invalid size requested: {}", size);
			return;
		}
		this.frame.setSize((int) size.x(), (int) size.y());
		// pack() would shrink-to-preferred; we want exact pixel size.
		this.frame.validate();
	}

	@Override
	protected void setPosThreadGUI(final Vector2f pos) {
		if (pos == null) {
			return;
		}
		this.frame.setLocation((int) pos.x(), (int) pos.y());
	}

	@Override
	protected void setMonitorThreadGUI(final int index) {
		centerOnMonitor(index);
	}

	@Override
	public java.util.List<MonitorInfo> getMonitors() {
		final GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
		final GraphicsDevice primary = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
		final java.util.List<MonitorInfo> out = new ArrayList<>(devices.length);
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

	private void showCursor() {
		this.frame.setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
	}

	public void unInit() {

	}

}
