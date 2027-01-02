package org.atriasoft.gale.window.sdl;

import java.awt.image.BufferedImage;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The few functions of SDL3 the {@code sdl} window calls (RENDER_VULKAN.md section 7, lot R6.7), bound by hand through the
 * Foreign Function and Memory API: no LWJGL, no new Maven dependency. The library is the one of the system ({@code libSDL3.so.0}
 * on Linux, {@code SDL3.dll} on Windows, {@code libSDL3.0.dylib} on macOS) unless {@code -Dgale.sdl.library} says otherwise (an
 * application that ships its own SDL3 gives its path, see {@link #libraryEntries}), loaded at the first {@link #get()}: nothing is
 * loaded by the pure tests (decision V9). Every function returns what SDL returns; the window turns a failure into an exception with
 * {@link #error()}. The main thread of SDL is the thread that runs the window.
 */
final class Sdl {
	/**
	 * The system property that names the library, {@code ENTRY[:ENTRY...]} (separated by {@code ;} on Windows): an entry with a
	 * slash is the path of a file, any other the name {@code dlopen} looks for. The first that loads and tells a version of 3.2 or
	 * later is the one used.
	 */
	static final String LIBRARY_PROPERTY = "gale.sdl.library";
	/** The oldest SDL3 the window needs, as {@code SDL_GetVersion} numbers it ({@code major * 1000000 + minor * 1000 + micro}). */
	static final int MINIMUM_VERSION = 3_002_000;
	/** {@code SDL_HINT_APP_ID}: the identity of the application for the window manager (the class of an X11 window, the app id of Wayland). */
	static final String HINT_APP_ID = "SDL_APP_ID";
	/** {@code SDL_PIXELFORMAT_ARGB8888}: a pixel is one 32-bit integer, alpha in the high byte (a Java {@code TYPE_INT_ARGB} image). */
	static final int PIXELFORMAT_ARGB8888 = 0x16362004;
	private static final Logger LOGGER = LoggerFactory.getLogger(Sdl.class);
	/** {@code SDL_INIT_VIDEO}. */
	static final int INIT_VIDEO = 0x00000020;
	/** {@code SDL_WINDOW_FULLSCREEN}. */
	static final long WINDOW_FULLSCREEN = 0x0000000000000001L;
	/** {@code SDL_WINDOW_MAXIMIZED}. */
	static final long WINDOW_MAXIMIZED = 0x0000000000000080L;
	/** {@code SDL_WINDOW_RESIZABLE}. */
	static final long WINDOW_RESIZABLE = 0x0000000000000020L;
	/** {@code SDL_WINDOW_HIDDEN}: the window is made, placed, then shown (no jump from the place of the window manager). */
	static final long WINDOW_HIDDEN = 0x0000000000000008L;
	/** {@code SDL_WINDOWPOS_CENTERED_MASK}: with the identifier of a display, the position that centres a window on it. */
	static final int WINDOWPOS_CENTERED_MASK = 0x2FFF0000;
	/** {@code SDL_WINDOW_MINIMIZED}. */
	static final long WINDOW_MINIMIZED = 0x0000000000000040L;
	/** {@code SDL_WINDOW_INPUT_FOCUS}: the window has the keyboard focus. */
	static final long WINDOW_INPUT_FOCUS = 0x0000000000000200L;
	/** {@code SDL_WINDOW_OPENGL}. */
	static final long WINDOW_OPENGL = 0x0000000000000002L;
	/** {@code SDL_WINDOW_VULKAN}. */
	static final long WINDOW_VULKAN = 0x0000000010000000L;
	/** {@code SDL_GL_RED_SIZE}, the first of the attributes of an OpenGL context ({@code SDL_GLAttr}). */
	static final int GL_RED_SIZE = 0;
	/** {@code SDL_GL_GREEN_SIZE}. */
	static final int GL_GREEN_SIZE = 1;
	/** {@code SDL_GL_BLUE_SIZE}. */
	static final int GL_BLUE_SIZE = 2;
	/** {@code SDL_GL_ALPHA_SIZE}. */
	static final int GL_ALPHA_SIZE = 3;
	/** {@code SDL_GL_DOUBLEBUFFER}. */
	static final int GL_DOUBLEBUFFER = 5;
	/** {@code SDL_GL_DEPTH_SIZE}. */
	static final int GL_DEPTH_SIZE = 6;
	/** {@code SDL_GL_STENCIL_SIZE}. */
	static final int GL_STENCIL_SIZE = 7;
	/** {@code SDL_GL_MULTISAMPLEBUFFERS}. */
	static final int GL_MULTISAMPLEBUFFERS = 13;
	/** {@code SDL_GL_MULTISAMPLESAMPLES}. */
	static final int GL_MULTISAMPLESAMPLES = 14;
	/** {@code SDL_GL_CONTEXT_FLAGS}. */
	static final int GL_CONTEXT_FLAGS = 19;
	/** {@code SDL_GL_CONTEXT_DEBUG_FLAG}, a bit of {@link #GL_CONTEXT_FLAGS}: a debug context (KHR_debug messages are then produced). */
	static final int GL_CONTEXT_DEBUG_FLAG = 0x0001;
	/** {@code SDL_GL_CONTEXT_PROFILE_MASK}. */
	static final int GL_CONTEXT_PROFILE_MASK = 20;
	/** {@code SDL_GL_CONTEXT_PROFILE_COMPATIBILITY}. */
	static final int GL_CONTEXT_PROFILE_COMPATIBILITY = 0x0002;
	/** {@code SDL_EVENT_QUIT}. */
	static final int EVENT_QUIT = 0x100;
	/** {@code SDL_EVENT_DISPLAY_ORIENTATION}, the first of the events of the displays ({@code SDL_EVENT_DISPLAY_FIRST}). */
	static final int EVENT_DISPLAY_FIRST = 0x151;
	/** {@code SDL_EVENT_DISPLAY_LAST} ({@code SDL_EVENT_DISPLAY_USABLE_BOUNDS_CHANGED}): the displays added, removed, moved, changed. */
	static final int EVENT_DISPLAY_LAST = 0x158;
	/** {@code SDL_EVENT_WINDOW_DISPLAY_CHANGED}: the window is on another display, whose identifier is {@code data1}. */
	static final int EVENT_WINDOW_DISPLAY_CHANGED = 0x213;
	/** {@code SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED}: the display scale of the window changed (its density with it). */
	static final int EVENT_WINDOW_DISPLAY_SCALE_CHANGED = 0x214;
	/** {@code SDL_EVENT_WINDOW_EXPOSED}. */
	static final int EVENT_WINDOW_EXPOSED = 0x204;
	/** {@code SDL_EVENT_WINDOW_MOVED}: data1, data2 the position. */
	static final int EVENT_WINDOW_MOVED = 0x205;
	/** {@code SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED}: data1, data2 the size in pixels. */
	static final int EVENT_WINDOW_PIXEL_SIZE_CHANGED = 0x207;
	/** {@code SDL_EVENT_WINDOW_MINIMIZED}. */
	static final int EVENT_WINDOW_MINIMIZED = 0x209;
	/** {@code SDL_EVENT_WINDOW_MAXIMIZED}. */
	static final int EVENT_WINDOW_MAXIMIZED = 0x20a;
	/** {@code SDL_EVENT_WINDOW_RESTORED}. */
	static final int EVENT_WINDOW_RESTORED = 0x20b;
	/** {@code SDL_EVENT_WINDOW_MOUSE_ENTER}. */
	static final int EVENT_WINDOW_MOUSE_ENTER = 0x20c;
	/** {@code SDL_EVENT_WINDOW_MOUSE_LEAVE}. */
	static final int EVENT_WINDOW_MOUSE_LEAVE = 0x20d;
	/** {@code SDL_EVENT_WINDOW_FOCUS_GAINED}. */
	static final int EVENT_WINDOW_FOCUS_GAINED = 0x20e;
	/** {@code SDL_EVENT_WINDOW_FOCUS_LOST}. */
	static final int EVENT_WINDOW_FOCUS_LOST = 0x20f;
	/** {@code SDL_EVENT_WINDOW_CLOSE_REQUESTED}. */
	static final int EVENT_WINDOW_CLOSE_REQUESTED = 0x210;
	/** {@code SDL_EVENT_WINDOW_ENTER_FULLSCREEN}. */
	static final int EVENT_WINDOW_ENTER_FULLSCREEN = 0x217;
	/** {@code SDL_EVENT_WINDOW_LEAVE_FULLSCREEN}. */
	static final int EVENT_WINDOW_LEAVE_FULLSCREEN = 0x218;
	/** {@code SDL_EVENT_KEY_DOWN}. */
	static final int EVENT_KEY_DOWN = 0x300;
	/** {@code SDL_EVENT_KEY_UP}. */
	static final int EVENT_KEY_UP = 0x301;
	/** {@code SDL_EVENT_KEYMAP_CHANGED}: the keyboard layout changed (the user switched layouts, or plugged another keyboard). */
	static final int EVENT_KEYMAP_CHANGED = 0x304;
	/** {@code SDL_EVENT_TEXT_INPUT}. */
	static final int EVENT_TEXT_INPUT = 0x303;
	/** {@code SDL_EVENT_CLIPBOARD_UPDATE}: the clipboard changed; no window, {@link #CLIPBOARD_OWNER} says whether it was this process. */
	static final int EVENT_CLIPBOARD_UPDATE = 0x900;
	/** {@code SDL_EVENT_DROP_FILE}: one file of a drop, its path in {@code data}. */
	static final int EVENT_DROP_FILE = 0x1000;
	/** {@code SDL_EVENT_DROP_TEXT}: one line of a text dropped. */
	static final int EVENT_DROP_TEXT = 0x1001;
	/** {@code SDL_EVENT_DROP_BEGIN}: a drag came over a window (no position yet). */
	static final int EVENT_DROP_BEGIN = 0x1002;
	/** {@code SDL_EVENT_DROP_COMPLETE}: the drop is over, or the drag left (no data). */
	static final int EVENT_DROP_COMPLETE = 0x1003;
	/** {@code SDL_EVENT_DROP_POSITION}: the drag moved over the window. */
	static final int EVENT_DROP_POSITION = 0x1004;
	/** {@code SDL_EVENT_MOUSE_MOTION}. */
	static final int EVENT_MOUSE_MOTION = 0x400;
	/** {@code SDL_EVENT_MOUSE_BUTTON_DOWN}. */
	static final int EVENT_MOUSE_BUTTON_DOWN = 0x401;
	/** {@code SDL_EVENT_MOUSE_BUTTON_UP}. */
	static final int EVENT_MOUSE_BUTTON_UP = 0x402;
	/** {@code SDL_EVENT_MOUSE_WHEEL}. */
	static final int EVENT_MOUSE_WHEEL = 0x403;
	/** {@code SDL_SYSTEM_CURSOR_DEFAULT}. */
	static final int SYSTEM_CURSOR_DEFAULT = 0;
	/** {@code SDL_SYSTEM_CURSOR_TEXT}. */
	static final int SYSTEM_CURSOR_TEXT = 1;
	/** {@code SDL_SYSTEM_CURSOR_WAIT}. */
	static final int SYSTEM_CURSOR_WAIT = 2;
	/** {@code SDL_SYSTEM_CURSOR_CROSSHAIR}. */
	static final int SYSTEM_CURSOR_CROSSHAIR = 3;
	/** {@code SDL_SYSTEM_CURSOR_PROGRESS}. */
	static final int SYSTEM_CURSOR_PROGRESS = 4;
	/** {@code SDL_SYSTEM_CURSOR_NWSE_RESIZE}. */
	static final int SYSTEM_CURSOR_NWSE_RESIZE = 5;
	/** {@code SDL_SYSTEM_CURSOR_NESW_RESIZE}. */
	static final int SYSTEM_CURSOR_NESW_RESIZE = 6;
	/** {@code SDL_SYSTEM_CURSOR_EW_RESIZE}. */
	static final int SYSTEM_CURSOR_EW_RESIZE = 7;
	/** {@code SDL_SYSTEM_CURSOR_NS_RESIZE}. */
	static final int SYSTEM_CURSOR_NS_RESIZE = 8;
	/** {@code SDL_SYSTEM_CURSOR_MOVE}. */
	static final int SYSTEM_CURSOR_MOVE = 9;
	/** {@code SDL_SYSTEM_CURSOR_NOT_ALLOWED}. */
	static final int SYSTEM_CURSOR_NOT_ALLOWED = 10;
	/** {@code SDL_SYSTEM_CURSOR_POINTER}. */
	static final int SYSTEM_CURSOR_POINTER = 11;
	/** {@code SDL_SYSTEM_CURSOR_NW_RESIZE}. */
	static final int SYSTEM_CURSOR_NW_RESIZE = 12;
	/** {@code SDL_SYSTEM_CURSOR_N_RESIZE}. */
	static final int SYSTEM_CURSOR_N_RESIZE = 13;
	/** {@code SDL_SYSTEM_CURSOR_NE_RESIZE}. */
	static final int SYSTEM_CURSOR_NE_RESIZE = 14;
	/** {@code SDL_SYSTEM_CURSOR_E_RESIZE}. */
	static final int SYSTEM_CURSOR_E_RESIZE = 15;
	/** {@code SDL_SYSTEM_CURSOR_SE_RESIZE}. */
	static final int SYSTEM_CURSOR_SE_RESIZE = 16;
	/** {@code SDL_SYSTEM_CURSOR_S_RESIZE}. */
	static final int SYSTEM_CURSOR_S_RESIZE = 17;
	/** {@code SDL_SYSTEM_CURSOR_SW_RESIZE}. */
	static final int SYSTEM_CURSOR_SW_RESIZE = 18;
	/** {@code SDL_SYSTEM_CURSOR_W_RESIZE}. */
	static final int SYSTEM_CURSOR_W_RESIZE = 19;
	/** {@code SDL_SYSTEM_CURSOR_COUNT}: the system cursors SDL knows. */
	static final int SYSTEM_CURSOR_COUNT = 20;
	/** {@code SDL_HINT_NO_SIGNAL_HANDLERS}: the JVM keeps its own handlers of SIGINT and SIGTERM. */
	static final String HINT_NO_SIGNAL_HANDLERS = "SDL_NO_SIGNAL_HANDLERS";
	/** Size of {@code SDL_Event} (a union of 128 bytes). */
	static final long EVENT_SIZE = 128;
	/** Offset of {@code type} in {@code SDL_Event}. */
	static final long EVENT_TYPE = 0;
	/** Offset of {@code refresh_rate} (a float, hertz, 0 when unspecified) in {@code SDL_DisplayMode}. */
	static final long DISPLAY_MODE_REFRESH_RATE = 20;
	/** Offset of {@code timestamp} (nanoseconds of {@code SDL_GetTicksNS}) in every {@code SDL_Event}. */
	static final long EVENT_TIMESTAMP = 8;
	/** Offset of {@code x} (a float, in the units of the window) in {@code SDL_DropEvent}. */
	static final long DROP_X = 20;
	/** Offset of {@code y} in {@code SDL_DropEvent}. */
	static final long DROP_Y = 24;
	/** Offset of {@code data} (a {@code char *}: the path of a file, a line of text) in {@code SDL_DropEvent}. */
	static final long DROP_DATA = 40;
	/** Offset of {@code owner} (a bool: the update is this process's own) in {@code SDL_ClipboardEvent}. */
	static final long CLIPBOARD_OWNER = 16;
	/** Offset of {@code x} in {@code SDL_Rect} (four ints: {@code x}, {@code y}, {@code w}, {@code h}). */
	static final long RECT_X = 0;
	/** Offset of {@code y} in {@code SDL_Rect}. */
	static final long RECT_Y = 4;
	/** Offset of {@code w} in {@code SDL_Rect}. */
	static final long RECT_W = 8;
	/** Offset of {@code h} in {@code SDL_Rect}. */
	static final long RECT_H = 12;
	/** Size of {@code SDL_Rect}. */
	static final long RECT_SIZE = 16;
	/** Offset of {@code windowID}, the same in the window, keyboard, text, mouse motion, button and wheel events. */
	static final long EVENT_WINDOW_ID = 16;
	/** Offset of {@code data1} in {@code SDL_WindowEvent}. */
	static final long EVENT_DATA1 = 20;
	/** Offset of {@code data2} in {@code SDL_WindowEvent}. */
	static final long EVENT_DATA2 = 24;
	/** Offset of {@code scancode} in {@code SDL_KeyboardEvent}. */
	static final long KEY_SCANCODE = 24;
	/** Offset of {@code mod} (a u16) in {@code SDL_KeyboardEvent}. */
	static final long KEY_MOD = 32;
	/** Offset of {@code down} in {@code SDL_KeyboardEvent}. */
	static final long KEY_DOWN = 36;
	/** Offset of {@code repeat} in {@code SDL_KeyboardEvent}. */
	static final long KEY_REPEAT = 37;
	/** Offset of {@code text} (a pointer to UTF-8) in {@code SDL_TextInputEvent}. */
	static final long TEXT_TEXT = 24;
	/** Offset of {@code x} in {@code SDL_MouseMotionEvent}. */
	static final long MOTION_X = 28;
	/** Offset of {@code y} in {@code SDL_MouseMotionEvent}. */
	static final long MOTION_Y = 32;
	/** Offset of {@code xrel} in {@code SDL_MouseMotionEvent}. */
	static final long MOTION_XREL = 36;
	/** Offset of {@code yrel} in {@code SDL_MouseMotionEvent}. */
	static final long MOTION_YREL = 40;
	/** Offset of {@code button} (a u8) in {@code SDL_MouseButtonEvent}. */
	static final long BUTTON_BUTTON = 24;
	/** Offset of {@code down} in {@code SDL_MouseButtonEvent}. */
	static final long BUTTON_DOWN = 25;
	/** Offset of {@code x} in {@code SDL_MouseButtonEvent}. */
	static final long BUTTON_X = 28;
	/** Offset of {@code y} in {@code SDL_MouseButtonEvent}. */
	static final long BUTTON_Y = 32;
	/** Offset of {@code y} in {@code SDL_MouseWheelEvent}. */
	static final long WHEEL_Y = 28;
	/** Offset of {@code mouse_x} in {@code SDL_MouseWheelEvent}. */
	static final long WHEEL_MOUSE_X = 36;
	/** Offset of {@code mouse_y} in {@code SDL_MouseWheelEvent}. */
	static final long WHEEL_MOUSE_Y = 40;
	/** {@code SDL_INIT_GAMEPAD} (implies the joystick and events subsystems). */
	static final int INIT_GAMEPAD = 0x00002000;
	/** {@code SDL_EVENT_GAMEPAD_AXIS_MOTION}. */
	static final int EVENT_GAMEPAD_AXIS_MOTION = 0x650;
	/** {@code SDL_EVENT_GAMEPAD_BUTTON_DOWN}. */
	static final int EVENT_GAMEPAD_BUTTON_DOWN = 0x651;
	/** {@code SDL_EVENT_GAMEPAD_BUTTON_UP}. */
	static final int EVENT_GAMEPAD_BUTTON_UP = 0x652;
	/** {@code SDL_EVENT_GAMEPAD_ADDED}. */
	static final int EVENT_GAMEPAD_ADDED = 0x653;
	/** {@code SDL_EVENT_GAMEPAD_REMOVED}. */
	static final int EVENT_GAMEPAD_REMOVED = 0x654;
	/**
	 * Offset of {@code which} (an {@code SDL_JoystickID}, a u32) in {@code SDL_GamepadDeviceEvent}, the same in
	 * {@code SDL_GamepadButtonEvent} and {@code SDL_GamepadAxisEvent} (SDL_events.h, SDL 3.2: lines 624-677).
	 */
	static final long GAMEPAD_WHICH = 16;
	/** Offset of {@code button} (a u8, an {@code SDL_GamepadButton}) in {@code SDL_GamepadButtonEvent}. */
	static final long GAMEPAD_BUTTON = 20;
	/** Offset of {@code down} (a bool) in {@code SDL_GamepadButtonEvent}. */
	static final long GAMEPAD_BUTTON_DOWN = 21;
	/** Offset of {@code axis} (a u8, an {@code SDL_GamepadAxis}) in {@code SDL_GamepadAxisEvent}. */
	static final long GAMEPAD_AXIS = 20;
	/** Offset of {@code value} (an s16, -32768 to 32767) in {@code SDL_GamepadAxisEvent}. */
	static final long GAMEPAD_AXIS_VALUE = 24;

	private static final Object LOCK = new Object();
	private static Sdl loaded;
	private static String failure;
	private static boolean probed;
	private static int openWindows;
	private static String videoFailure;

	private final MethodHandle getVersion;
	private final MethodHandle createSurfaceFrom;
	private final MethodHandle addSurfaceAlternateImage;
	private final MethodHandle destroySurface;
	private final MethodHandle setWindowIcon;
	private final MethodHandle setHint;
	private final MethodHandle init;
	private final MethodHandle quitSubSystem;
	private final MethodHandle quit;
	private final MethodHandle getError;
	private final MethodHandle getCurrentVideoDriver;
	private final MethodHandle createWindow;
	private final MethodHandle destroyWindow;
	private final MethodHandle getWindowId;
	private final MethodHandle getWindowFlags;
	private final MethodHandle getWindowSizeInPixels;
	private final MethodHandle getWindowPosition;
	private final MethodHandle setWindowTitle;
	private final MethodHandle setWindowSize;
	private final MethodHandle setWindowFullscreen;
	private final MethodHandle setWindowPosition;
	private final MethodHandle pollEvent;
	private final MethodHandle waitEventTimeout;
	private final MethodHandle pushEvent;
	private final MethodHandle registerEvents;
	private final MethodHandle getTicksNs;
	private final MethodHandle getKeyFromScancode;
	private final MethodHandle getModState;
	private final MethodHandle getMouseFocus;
	private final MethodHandle getMouseState;
	private final MethodHandle startTextInput;
	private final MethodHandle stopTextInput;
	private final MethodHandle setWindowRelativeMouseMode;
	private final MethodHandle getWindowRelativeMouseMode;
	private final MethodHandle getWindowPixelDensity;
	private final MethodHandle getDisplayForWindow;
	private final MethodHandle getCurrentDisplayMode;
	private final MethodHandle setClipboardText;
	private final MethodHandle getClipboardText;
	private final MethodHandle setPrimarySelectionText;
	private final MethodHandle getPrimarySelectionText;
	private final MethodHandle enableScreenSaver;
	private final MethodHandle disableScreenSaver;
	private final MethodHandle screenSaverEnabled;
	private final MethodHandle free;
	private final MethodHandle getDisplays;
	private final MethodHandle getDisplayName;
	private final MethodHandle getDisplayBounds;
	private final MethodHandle getDisplayUsableBounds;
	private final MethodHandle getWindowBordersSize;
	private final MethodHandle getWindowSize;
	private final MethodHandle getPrimaryDisplay;
	private final MethodHandle showWindow;
	private final MethodHandle createSystemCursor;
	private final MethodHandle createColorCursor;
	private final MethodHandle getDefaultCursor;
	private final MethodHandle setCursor;
	private final MethodHandle destroyCursor;
	private final MethodHandle showCursor;
	private final MethodHandle hideCursor;
	private final MethodHandle vulkanGetInstanceExtensions;
	private final MethodHandle vulkanCreateSurface;
	private final MethodHandle glSetAttribute;
	private final MethodHandle glGetAttribute;
	private final MethodHandle glCreateContext;
	private final MethodHandle glDestroyContext;
	private final MethodHandle glMakeCurrent;
	private final MethodHandle glGetCurrentContext;
	private final MethodHandle glSwapWindow;
	private final MethodHandle glSetSwapInterval;
	private final MethodHandle glGetSwapInterval;
	private final MethodHandle glGetProcAddress;
	private final MethodHandle openGamepad;
	private final MethodHandle closeGamepad;
	private final MethodHandle getGamepadName;

	private Sdl(final SymbolLookup library) {
		final ValueLayout pointer = ValueLayout.ADDRESS;
		final ValueLayout bool = ValueLayout.JAVA_BOOLEAN;
		final ValueLayout int32 = ValueLayout.JAVA_INT;
		final ValueLayout int64 = ValueLayout.JAVA_LONG;
		this.getVersion = Sdl.link(library, "SDL_GetVersion", FunctionDescriptor.of(int32));
		this.createSurfaceFrom = Sdl.link(library, "SDL_CreateSurfaceFrom", FunctionDescriptor.of(pointer, int32, int32, int32, pointer, int32));
		this.addSurfaceAlternateImage = Sdl.link(library, "SDL_AddSurfaceAlternateImage", FunctionDescriptor.of(bool, pointer, pointer));
		this.destroySurface = Sdl.link(library, "SDL_DestroySurface", FunctionDescriptor.ofVoid(pointer));
		this.setWindowIcon = Sdl.link(library, "SDL_SetWindowIcon", FunctionDescriptor.of(bool, pointer, pointer));
		this.setHint = Sdl.link(library, "SDL_SetHint", FunctionDescriptor.of(bool, pointer, pointer));
		this.init = Sdl.link(library, "SDL_Init", FunctionDescriptor.of(bool, int32));
		this.quitSubSystem = Sdl.link(library, "SDL_QuitSubSystem", FunctionDescriptor.ofVoid(int32));
		this.quit = Sdl.link(library, "SDL_Quit", FunctionDescriptor.ofVoid());
		this.getError = Sdl.link(library, "SDL_GetError", FunctionDescriptor.of(pointer));
		this.getCurrentVideoDriver = Sdl.link(library, "SDL_GetCurrentVideoDriver", FunctionDescriptor.of(pointer));
		this.createWindow = Sdl.link(library, "SDL_CreateWindow", FunctionDescriptor.of(pointer, pointer, int32, int32, int64));
		this.destroyWindow = Sdl.link(library, "SDL_DestroyWindow", FunctionDescriptor.ofVoid(pointer));
		this.getWindowId = Sdl.link(library, "SDL_GetWindowID", FunctionDescriptor.of(int32, pointer));
		this.getWindowFlags = Sdl.link(library, "SDL_GetWindowFlags", FunctionDescriptor.of(int64, pointer));
		this.getWindowSizeInPixels = Sdl.link(library, "SDL_GetWindowSizeInPixels", FunctionDescriptor.of(bool, pointer, pointer, pointer));
		this.getWindowPosition = Sdl.link(library, "SDL_GetWindowPosition", FunctionDescriptor.of(bool, pointer, pointer, pointer));
		this.setWindowTitle = Sdl.link(library, "SDL_SetWindowTitle", FunctionDescriptor.of(bool, pointer, pointer));
		this.setWindowSize = Sdl.link(library, "SDL_SetWindowSize", FunctionDescriptor.of(bool, pointer, int32, int32));
		this.setWindowFullscreen = Sdl.link(library, "SDL_SetWindowFullscreen", FunctionDescriptor.of(bool, pointer, bool));
		this.setWindowPosition = Sdl.link(library, "SDL_SetWindowPosition", FunctionDescriptor.of(bool, pointer, int32, int32));
		this.pollEvent = Sdl.link(library, "SDL_PollEvent", FunctionDescriptor.of(bool, pointer));
		this.waitEventTimeout = Sdl.link(library, "SDL_WaitEventTimeout", FunctionDescriptor.of(bool, pointer, int32));
		this.pushEvent = Sdl.link(library, "SDL_PushEvent", FunctionDescriptor.of(bool, pointer));
		this.registerEvents = Sdl.link(library, "SDL_RegisterEvents", FunctionDescriptor.of(int32, int32));
		this.getTicksNs = Sdl.link(library, "SDL_GetTicksNS", FunctionDescriptor.of(int64));
		this.getKeyFromScancode = Sdl.link(library, "SDL_GetKeyFromScancode", FunctionDescriptor.of(int32, int32, ValueLayout.JAVA_SHORT, bool));
		this.getModState = Sdl.link(library, "SDL_GetModState", FunctionDescriptor.of(ValueLayout.JAVA_SHORT));
		this.getMouseFocus = Sdl.link(library, "SDL_GetMouseFocus", FunctionDescriptor.of(pointer));
		this.getMouseState = Sdl.link(library, "SDL_GetMouseState", FunctionDescriptor.of(int32, pointer, pointer));
		this.startTextInput = Sdl.link(library, "SDL_StartTextInput", FunctionDescriptor.of(bool, pointer));
		this.stopTextInput = Sdl.link(library, "SDL_StopTextInput", FunctionDescriptor.of(bool, pointer));
		this.setWindowRelativeMouseMode = Sdl.link(library, "SDL_SetWindowRelativeMouseMode", FunctionDescriptor.of(bool, pointer, bool));
		this.getWindowRelativeMouseMode = Sdl.link(library, "SDL_GetWindowRelativeMouseMode", FunctionDescriptor.of(bool, pointer));
		this.getWindowPixelDensity = Sdl.link(library, "SDL_GetWindowPixelDensity", FunctionDescriptor.of(ValueLayout.JAVA_FLOAT, pointer));
		this.getDisplayForWindow = Sdl.link(library, "SDL_GetDisplayForWindow", FunctionDescriptor.of(ValueLayout.JAVA_INT, pointer));
		this.getCurrentDisplayMode = Sdl.link(library, "SDL_GetCurrentDisplayMode", FunctionDescriptor.of(pointer, ValueLayout.JAVA_INT));
		this.setClipboardText = Sdl.link(library, "SDL_SetClipboardText", FunctionDescriptor.of(bool, pointer));
		this.getClipboardText = Sdl.link(library, "SDL_GetClipboardText", FunctionDescriptor.of(pointer));
		this.setPrimarySelectionText = Sdl.link(library, "SDL_SetPrimarySelectionText", FunctionDescriptor.of(bool, pointer));
		this.getPrimarySelectionText = Sdl.link(library, "SDL_GetPrimarySelectionText", FunctionDescriptor.of(pointer));
		this.enableScreenSaver = Sdl.link(library, "SDL_EnableScreenSaver", FunctionDescriptor.of(bool));
		this.disableScreenSaver = Sdl.link(library, "SDL_DisableScreenSaver", FunctionDescriptor.of(bool));
		this.screenSaverEnabled = Sdl.link(library, "SDL_ScreenSaverEnabled", FunctionDescriptor.of(bool));
		this.free = Sdl.link(library, "SDL_free", FunctionDescriptor.ofVoid(pointer));
		this.getDisplays = Sdl.link(library, "SDL_GetDisplays", FunctionDescriptor.of(pointer, pointer));
		this.getDisplayName = Sdl.link(library, "SDL_GetDisplayName", FunctionDescriptor.of(pointer, int32));
		this.getDisplayBounds = Sdl.link(library, "SDL_GetDisplayBounds", FunctionDescriptor.of(bool, int32, pointer));
		this.getDisplayUsableBounds = Sdl.link(library, "SDL_GetDisplayUsableBounds", FunctionDescriptor.of(bool, int32, pointer));
		this.getWindowSize = Sdl.link(library, "SDL_GetWindowSize", FunctionDescriptor.of(bool, pointer, pointer, pointer));
		this.getWindowBordersSize = Sdl.link(library, "SDL_GetWindowBordersSize", FunctionDescriptor.of(bool, pointer, pointer, pointer, pointer, pointer));
		this.getPrimaryDisplay = Sdl.link(library, "SDL_GetPrimaryDisplay", FunctionDescriptor.of(int32));
		this.showWindow = Sdl.link(library, "SDL_ShowWindow", FunctionDescriptor.of(bool, pointer));
		this.createSystemCursor = Sdl.link(library, "SDL_CreateSystemCursor", FunctionDescriptor.of(pointer, int32));
		this.createColorCursor = Sdl.link(library, "SDL_CreateColorCursor", FunctionDescriptor.of(pointer, pointer, int32, int32));
		this.getDefaultCursor = Sdl.link(library, "SDL_GetDefaultCursor", FunctionDescriptor.of(pointer));
		this.setCursor = Sdl.link(library, "SDL_SetCursor", FunctionDescriptor.of(bool, pointer));
		this.destroyCursor = Sdl.link(library, "SDL_DestroyCursor", FunctionDescriptor.ofVoid(pointer));
		this.showCursor = Sdl.link(library, "SDL_ShowCursor", FunctionDescriptor.of(bool));
		this.hideCursor = Sdl.link(library, "SDL_HideCursor", FunctionDescriptor.of(bool));
		this.vulkanGetInstanceExtensions = Sdl.link(library, "SDL_Vulkan_GetInstanceExtensions", FunctionDescriptor.of(pointer, pointer));
		this.vulkanCreateSurface = Sdl.link(library, "SDL_Vulkan_CreateSurface", FunctionDescriptor.of(bool, pointer, pointer, pointer, pointer));
		this.glSetAttribute = Sdl.link(library, "SDL_GL_SetAttribute", FunctionDescriptor.of(bool, int32, int32));
		this.glGetAttribute = Sdl.link(library, "SDL_GL_GetAttribute", FunctionDescriptor.of(bool, int32, pointer));
		this.glCreateContext = Sdl.link(library, "SDL_GL_CreateContext", FunctionDescriptor.of(pointer, pointer));
		this.glDestroyContext = Sdl.link(library, "SDL_GL_DestroyContext", FunctionDescriptor.of(bool, pointer));
		this.glMakeCurrent = Sdl.link(library, "SDL_GL_MakeCurrent", FunctionDescriptor.of(bool, pointer, pointer));
		this.glGetCurrentContext = Sdl.link(library, "SDL_GL_GetCurrentContext", FunctionDescriptor.of(pointer));
		this.glSwapWindow = Sdl.link(library, "SDL_GL_SwapWindow", FunctionDescriptor.of(bool, pointer));
		this.glSetSwapInterval = Sdl.link(library, "SDL_GL_SetSwapInterval", FunctionDescriptor.of(bool, int32));
		this.glGetSwapInterval = Sdl.link(library, "SDL_GL_GetSwapInterval", FunctionDescriptor.of(bool, pointer));
		this.glGetProcAddress = Sdl.link(library, "SDL_GL_GetProcAddress", FunctionDescriptor.of(pointer, pointer));
		// SDL_gamepad.h: SDL_Gamepad *SDL_OpenGamepad(SDL_JoystickID), void SDL_CloseGamepad(SDL_Gamepad *),
		// const char *SDL_GetGamepadName(SDL_Gamepad *) (all of SDL 3.2.0)
		this.openGamepad = Sdl.link(library, "SDL_OpenGamepad", FunctionDescriptor.of(pointer, int32));
		this.closeGamepad = Sdl.link(library, "SDL_CloseGamepad", FunctionDescriptor.ofVoid(pointer));
		this.getGamepadName = Sdl.link(library, "SDL_GetGamepadName", FunctionDescriptor.of(pointer, pointer));
	}

	/**
	 * The name of the library of the system.
	 * @param osName the value of {@code os.name}
	 * @return the file name the loader looks for
	 */
	static String libraryName(final String osName) {
		final String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		if (os.contains("win")) {
			return "SDL3.dll";
		}
		if (os.contains("mac") || os.contains("darwin")) {
			return "libSDL3.0.dylib";
		}
		return "libSDL3.so.0";
	}

	/**
	 * The libraries to try, in order, for a value of {@value #LIBRARY_PROPERTY}.
	 * @param property the value of the property, null or blank when it is not given
	 * @param osName the value of {@code os.name}
	 * @return its entries (the separator is {@code ;} on Windows, {@code :} elsewhere; empty ones are dropped), the name of the library of
	 *         the system when it is not given
	 */
	static List<String> libraryEntries(final String property, final String osName) {
		final List<String> entries = new ArrayList<>();
		if (property != null && !property.isBlank()) {
			final boolean windows = osName != null && osName.toLowerCase(Locale.ROOT).contains("win");
			for (final String entry : property.split(windows ? ";" : ":")) {
				if (!entry.isBlank()) {
					entries.add(entry.strip());
				}
			}
		}
		if (entries.isEmpty()) {
			entries.add(Sdl.libraryName(osName));
		}
		return entries;
	}

	/**
	 * Whether an entry of {@link #libraryEntries} is the path of a file (it has a slash) rather than a name for {@code dlopen}.
	 * @param entry the entry
	 * @return true for a path
	 */
	static boolean isPath(final String entry) {
		return entry.indexOf('/') >= 0 || entry.indexOf('\\') >= 0;
	}

	/**
	 * {@code SDL_GetVersion} as text.
	 * @param version the number, {@code major * 1000000 + minor * 1000 + micro}
	 * @return for example {@code 3.4.22}
	 */
	static String versionText(final int version) {
		return version / 1_000_000 + "." + version / 1_000 % 1_000 + "." + version % 1_000;
	}

	/**
	 * One candidate of the library, loaded in an arena of its own. When it is rejected (it does not load, lacks a function, or is older
	 * than {@link #MINIMUM_VERSION}) the arena is closed, so the library is unloaded ({@code dlclose}) before the next candidate is tried:
	 * left loaded, a bundled library that is too old would be handed back by {@code dlopen} for the system's name too (the same
	 * {@code SONAME}), and the fallback to the system's SDL3 would never run. An accepted library keeps its arena for the life of the
	 * process.
	 * @param entry an entry of {@link #libraryEntries}
	 * @param arenas makes the arena of the candidate (it must be one that can be closed)
	 * @param reasons receives why the candidate was rejected
	 * @return the functions, null when the candidate is rejected
	 */
	static Sdl load(final String entry, final Supplier<Arena> arenas, final List<String> reasons) {
		final Arena arena = arenas.get();
		boolean accepted = false;
		try {
			final SymbolLookup lookup = Sdl.isPath(entry) ? SymbolLookup.libraryLookup(Path.of(entry), arena) : SymbolLookup.libraryLookup(entry, arena);
			final Sdl sdl = new Sdl(lookup);
			final int version = sdl.version();
			if (version < Sdl.MINIMUM_VERSION) {
				reasons.add(entry + ": SDL " + Sdl.versionText(version) + " is too old (3.2 or later is needed)");
				return null;
			}
			accepted = true;
			return sdl;
		} catch (final IllegalArgumentException | IllegalStateException | UnsatisfiedLinkError e) {
			reasons.add(entry + ": " + e.getMessage());
			return null;
		} finally {
			if (!accepted) {
				arena.close();
			}
		}
	}

	/**
	 * SDL3, loaded and bound at the first call (once: a failure is kept). The entries of {@value #LIBRARY_PROPERTY} are tried in turn
	 * (the library of the system without it); the first that loads and is of version 3.2 or later wins, and the reason each of the
	 * others failed stays in the message of the failure. One {@code INFO} line tells the version and the entry taken.
	 * @return the functions
	 * @throws IllegalStateException when no library can be loaded or lacks a function
	 */
	static Sdl get() {
		synchronized (Sdl.LOCK) {
			if (Sdl.loaded == null && Sdl.failure == null) {
				final List<String> entries = Sdl.libraryEntries(System.getProperty(Sdl.LIBRARY_PROPERTY), System.getProperty("os.name"));
				final List<String> reasons = new ArrayList<>();
				for (final String entry : entries) {
					final Sdl sdl = Sdl.load(entry, Arena::ofShared, reasons);
					if (sdl != null) {
						Sdl.loaded = sdl;
						LOGGER.info("SDL3 {} loaded from {}", Sdl.versionText(sdl.version()), entry);
						break;
					}
				}
				if (Sdl.loaded == null) {
					Sdl.failure = "SDL3 cannot be loaded (" + String.join("; ", reasons) + ")";
				}
			}
			if (Sdl.loaded == null) {
				throw new IllegalStateException(Sdl.failure);
			}
			return Sdl.loaded;
		}
	}

	/**
	 * Why SDL3 cannot be loaded.
	 * @return the reason, null when it is loaded (it is loaded by this call when it was not)
	 */
	static String unavailable() {
		try {
			Sdl.get();
			return null;
		} catch (final IllegalStateException e) {
			return e.getMessage();
		}
	}

	/**
	 * Why SDL3 cannot show a window on this machine: not loaded, or its video does not initialise (no display, a driver of
	 * {@code SDL_VIDEO_DRIVER} that fails). Probed once per process: the library is loaded, then {@code SDL_Init(SDL_INIT_VIDEO)}
	 * and {@code SDL_QuitSubSystem(SDL_INIT_VIDEO)} are called (cheap: a connection to the window system, closed at once).
	 * @return the reason, null when a window can be opened
	 */
	static String videoUnavailable() {
		synchronized (Sdl.LOCK) {
			if (!Sdl.probed) {
				Sdl.probed = true;
				final String library = Sdl.unavailable();
				final String thread = Sdl.mainThreadProblem();
				String initError = null;
				if (library == null && thread == null) {
					final Sdl sdl = Sdl.get();
					sdl.setHint(Sdl.HINT_NO_SIGNAL_HANDLERS, "1");
					if (sdl.init(Sdl.INIT_VIDEO)) {
						sdl.quitSubSystem(Sdl.INIT_VIDEO);
					} else {
						initError = sdl.error();
					}
				}
				Sdl.videoFailure = Sdl.reason(library, thread, initError);
			}
			return Sdl.videoFailure;
		}
	}

	/**
	 * Whether the calling thread breaks the rule of macOS: SDL's video (the windows, the events) must run on the main thread of
	 * the process, the first thread of the program, which a JVM only gives to {@code main} when started with
	 * {@code -XstartOnFirstThread} (else it runs {@code main} on a thread of its own, and Cocoa aborts the process). Other
	 * systems have no such rule.
	 * @return what to do, null when the thread is fine (or no rule applies)
	 */
	static String mainThreadProblem() {
		final String os = System.getProperty("os.name");
		return Sdl.mainThreadProblem(os, Sdl.isMac(os) && Sdl.onMainThread());
	}

	/**
	 * The rule of the main thread, without SDL.
	 * @param osName the value of {@code os.name}
	 * @param onMainThread whether the calling thread is the main thread of the process (only read on macOS)
	 * @return what to do, null when the thread is fine
	 */
	static String mainThreadProblem(final String osName, final boolean onMainThread) {
		if (!Sdl.isMac(osName) || onMainThread) {
			return null;
		}
		return "on macOS SDL's video runs on the main thread of the process only, and Gale.run was called from thread '" + Thread.currentThread().getName()
				+ "': start the JVM with -XstartOnFirstThread and call Gale.run from main";
	}

	private static boolean isMac(final String osName) {
		final String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		return os.contains("mac") || os.contains("darwin");
	}

	/** {@code pthread_main_np()} of the C library of macOS: non zero on the main thread of the process. */
	private static boolean onMainThread() {
		try {
			final MemorySegment address = Linker.nativeLinker().defaultLookup().find("pthread_main_np")
					.orElseThrow(() -> new IllegalStateException("pthread_main_np is missing"));
			final MethodHandle handle = Linker.nativeLinker().downcallHandle(address, FunctionDescriptor.of(ValueLayout.JAVA_INT));
			return (int) handle.invokeExact() != 0;
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * The decision of the probe, without SDL.
	 * @param libraryFailure why the library cannot be loaded, null when it is
	 * @param threadProblem what is wrong with the calling thread ({@link #mainThreadProblem()}), null when nothing
	 * @param initError the error of {@code SDL_Init(SDL_INIT_VIDEO)}, null when it succeeded (or was not tried)
	 * @return the reason a window cannot open, null when it can
	 */
	static String reason(final String libraryFailure, final String threadProblem, final String initError) {
		if (libraryFailure != null) {
			return libraryFailure;
		}
		if (threadProblem != null) {
			return threadProblem;
		}
		if (initError != null) {
			return "SDL3 cannot initialise its video (" + (initError.isBlank() ? "no reason given" : initError)
					+ "): is there a display? SDL_VIDEO_DRIVER=offscreen opens windows without one, -Dgale.window=headless draws off screen";
		}
		return null;
	}

	private static MethodHandle link(final SymbolLookup library, final String name, final FunctionDescriptor descriptor) {
		final MemorySegment address = library.find(name).orElseThrow(() -> new IllegalStateException(name + " is missing from the library (SDL 3.2 or later is needed)"));
		return Linker.nativeLinker().downcallHandle(address, descriptor);
	}

	private static RuntimeException rethrow(final Throwable e) {
		if (e instanceof final RuntimeException runtime) {
			return runtime;
		}
		if (e instanceof final Error error) {
			throw error;
		}
		return new IllegalStateException(e);
	}

	/**
	 * A C string of SDL (UTF-8), copied: SDL frees its own memory at the next event it hands out.
	 * @param pointer the {@code char *}, may be null
	 * @return the text, "" for a null pointer
	 */
	static String utf8(final MemorySegment pointer) {
		return Sdl.string(pointer);
	}

	private static String string(final MemorySegment pointer) {
		return pointer.address() == 0 ? "" : pointer.reinterpret(Long.MAX_VALUE).getString(0);
	}

	/**
	 * A segment for one {@code SDL_Event}.
	 * @param arena where it lives
	 * @return the event, zeroed
	 */
	static MemorySegment allocateEvent(final Arena arena) {
		return arena.allocate(MemoryLayout.paddingLayout(Sdl.EVENT_SIZE).withByteAlignment(8));
	}

	/**
	 * {@code SDL_GetError}.
	 * @return the last error of the thread, "" when none
	 */
	String error() {
		try {
			return Sdl.string((MemorySegment) this.getError.invokeExact());
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetVersion}.
	 * @return the version of the library, {@code major * 1000000 + minor * 1000 + micro}
	 */
	int version() {
		try {
			return (int) this.getVersion.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * Set the icon of a window from images, the first one standing for the 100 % display and the others as alternates for high
	 * density screens ({@code SDL_AddSurfaceAlternateImage}). SDL keeps its own copy: nothing is held after the call.
	 * @param window the window
	 * @param images the images, the first is the base
	 * @return false when SDL refuses (the error is in {@link #error()}); true for no image (nothing to set)
	 */
	boolean setWindowIcon(final MemorySegment window, final List<BufferedImage> images) {
		if (images.isEmpty()) {
			return true;
		}
		try (Arena call = Arena.ofConfined()) {
			final List<MemorySegment> surfaces = new ArrayList<>();
			try {
				for (final BufferedImage image : images) {
					final int width = image.getWidth();
					final int height = image.getHeight();
					final int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
					final MemorySegment memory = call.allocate((long) pixels.length * Integer.BYTES, Integer.BYTES);
					MemorySegment.copy(pixels, 0, memory, ValueLayout.JAVA_INT, 0, pixels.length);
					final MemorySegment surface = (MemorySegment) this.createSurfaceFrom.invokeExact(width, height, Sdl.PIXELFORMAT_ARGB8888, memory,
							width * Integer.BYTES);
					if (surface.address() == 0) {
						return false;
					}
					surfaces.add(surface);
				}
				for (int i = 1; i < surfaces.size(); i++) {
					if (!(boolean) this.addSurfaceAlternateImage.invokeExact(surfaces.get(0), surfaces.get(i))) {
						return false;
					}
				}
				return (boolean) this.setWindowIcon.invokeExact(window, surfaces.get(0));
			} finally {
				// the alternates are referenced by the base one, and destroyed with it
				for (final MemorySegment surface : surfaces) {
					this.destroySurface.invokeExact(surface);
				}
			}
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean setHint(final String name, final String value) {
		try (Arena call = Arena.ofConfined()) {
			return (boolean) this.setHint.invokeExact(call.allocateFrom(name), call.allocateFrom(value));
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean init(final int flags) {
		try {
			return (boolean) this.init.invokeExact(flags);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	void quitSubSystem(final int flags) {
		try {
			this.quitSubSystem.invokeExact(flags);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_OpenGamepad}: a gamepad opened, so that SDL sends its button and axis events.
	 * @param instanceId the {@code SDL_JoystickID} of an {@code SDL_EVENT_GAMEPAD_ADDED}
	 * @return the {@code SDL_Gamepad *}, address 0 when SDL cannot open it ({@link #error()} says why)
	 */
	MemorySegment openGamepad(final int instanceId) {
		try {
			return (MemorySegment) this.openGamepad.invokeExact(instanceId);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_CloseGamepad}.
	 * @param gamepad what {@link #openGamepad} gave
	 */
	void closeGamepad(final MemorySegment gamepad) {
		try {
			this.closeGamepad.invokeExact(gamepad);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetGamepadName}, copied.
	 * @param gamepad what {@link #openGamepad} gave
	 * @return the name, "" when SDL has none
	 */
	String gamepadName(final MemorySegment gamepad) {
		try {
			return Sdl.string((MemorySegment) this.getGamepadName.invokeExact(gamepad));
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_Quit}: everything SDL initialised is shut down (its hints, its video driver). Called by the window that closes
	 * last, after {@link #quitSubSystem}.
	 */
	void quit() {
		try {
			this.quit.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/** One more window opened (SDL_Init made): counted, so that the last to close can call {@link #quit()}. */
	static void windowOpened() {
		synchronized (Sdl.LOCK) {
			Sdl.openWindows++;
		}
	}

	/**
	 * One window closed (its video left): when it was the last one, SDL is quit.
	 * @param sdl the library
	 */
	static void windowClosed(final Sdl sdl) {
		synchronized (Sdl.LOCK) {
			Sdl.openWindows--;
			if (Sdl.openWindows <= 0) {
				Sdl.openWindows = 0;
				sdl.quit();
			}
		}
	}

	String currentVideoDriver() {
		try {
			return Sdl.string((MemorySegment) this.getCurrentVideoDriver.invokeExact());
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	MemorySegment createWindow(final String title, final int width, final int height, final long flags) {
		try (Arena call = Arena.ofConfined()) {
			return (MemorySegment) this.createWindow.invokeExact(call.allocateFrom(title), width, height, flags);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	void destroyWindow(final MemorySegment window) {
		try {
			this.destroyWindow.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	int windowId(final MemorySegment window) {
		try {
			return (int) this.getWindowId.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	long windowFlags(final MemorySegment window) {
		try {
			return (long) this.getWindowFlags.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetWindowSizeInPixels}.
	 * @param window the window
	 * @return width and height, null when SDL fails
	 */
	int[] windowSizeInPixels(final MemorySegment window) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment width = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment height = call.allocate(ValueLayout.JAVA_INT);
			if (!(boolean) this.getWindowSizeInPixels.invokeExact(window, width, height)) {
				return null;
			}
			return new int[] { width.get(ValueLayout.JAVA_INT, 0), height.get(ValueLayout.JAVA_INT, 0) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetWindowPosition}.
	 * @param window the window
	 * @return x and y, null when SDL fails
	 */
	int[] windowPosition(final MemorySegment window) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment x = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment y = call.allocate(ValueLayout.JAVA_INT);
			if (!(boolean) this.getWindowPosition.invokeExact(window, x, y)) {
				return null;
			}
			return new int[] { x.get(ValueLayout.JAVA_INT, 0), y.get(ValueLayout.JAVA_INT, 0) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean setWindowTitle(final MemorySegment window, final String title) {
		try (Arena call = Arena.ofConfined()) {
			return (boolean) this.setWindowTitle.invokeExact(window, call.allocateFrom(title));
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean setWindowSize(final MemorySegment window, final int width, final int height) {
		try {
			return (boolean) this.setWindowSize.invokeExact(window, width, height);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_SetWindowFullscreen}: no fullscreen mode is ever set by gale, so SDL makes the window borderless at the size of the
	 * desktop of its display (no change of the video mode, an Alt+Tab without a flash: what gamescope expects), and puts it back at
	 * its size when it leaves. The request is asynchronous under a window manager: the new size comes as a pixel size event.
	 * @param window the window
	 * @param fullscreen true to enter, false to leave
	 * @return false when SDL refused (its error says why)
	 */
	boolean setWindowFullscreen(final MemorySegment window, final boolean fullscreen) {
		try {
			return (boolean) this.setWindowFullscreen.invokeExact(window, fullscreen);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean setWindowPosition(final MemorySegment window, final int x, final int y) {
		try {
			return (boolean) this.setWindowPosition.invokeExact(window, x, y);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean pollEvent(final MemorySegment event) {
		try {
			return (boolean) this.pollEvent.invokeExact(event);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean waitEventTimeout(final MemorySegment event, final int timeoutMs) {
		try {
			return (boolean) this.waitEventTimeout.invokeExact(event, timeoutMs);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_PushEvent}: put an event in the queue, from any thread (it wakes the wait of the loop).
	 * @param event the event, copied by SDL
	 * @return false when SDL refused it (its queue is not open, the event was filtered)
	 */
	boolean pushEvent(final MemorySegment event) {
		try {
			return (boolean) this.pushEvent.invokeExact(event);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_RegisterEvents}: a type of event of our own.
	 * @param count how many types
	 * @return the first type, 0 when SDL has none left
	 */
	int registerEvents(final int count) {
		try {
			return (int) this.registerEvents.invokeExact(count);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetTicksNS}: the clock of the timestamps of SDL's events.
	 * @return nanoseconds since SDL's initialisation
	 */
	long ticksNs() {
		try {
			return (long) this.getTicksNs.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetKeyFromScancode}: the character a key types, as SDL's layout says it. Called on the thread of the window only.
	 * @param scancode the physical key
	 * @param mod the modifiers to apply ({@code SDL_Keymod})
	 * @param keyEvent false: the options of key codes ({@code french_numbers}) do not apply, the key {@code &} of an AZERTY keyboard stays {@code &}
	 * @return the {@code SDL_Keycode}
	 */
	int keyFromScancode(final int scancode, final int mod, final boolean keyEvent) {
		try {
			return (int) this.getKeyFromScancode.invokeExact(scancode, (short) mod, keyEvent);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetModState}.
	 * @return the modifiers held and the locks, as {@code SDL_Keymod}
	 */
	int modState() {
		try {
			return (short) this.getModState.invokeExact() & 0xFFFF;
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * Where the pointer is in a window, as {@code SDL_GetMouseState} says it, when SDL gives that window the mouse focus
	 * ({@code SDL_GetMouseFocus}): the position SDL keeps for the pointer, which is the real one once the pointer has entered.
	 * @param window the window
	 * @return x and y in coordinates of the window, origin at the top, null when the window does not have the mouse focus
	 */
	float[] mousePosition(final MemorySegment window) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment focus = (MemorySegment) this.getMouseFocus.invokeExact();
			if (focus.equals(MemorySegment.NULL) || focus.address() != window.address()) {
				return null;
			}
			final MemorySegment x = call.allocate(ValueLayout.JAVA_FLOAT);
			final MemorySegment y = call.allocate(ValueLayout.JAVA_FLOAT);
			// the buttons it returns are not needed
			final int ignored = (int) this.getMouseState.invokeExact(x, y);
			return new float[] { x.get(ValueLayout.JAVA_FLOAT, 0), y.get(ValueLayout.JAVA_FLOAT, 0) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean startTextInput(final MemorySegment window) {
		try {
			return (boolean) this.startTextInput.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean stopTextInput(final MemorySegment window) {
		try {
			return (boolean) this.stopTextInput.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean setWindowRelativeMouseMode(final MemorySegment window, final boolean enabled) {
		try {
			return (boolean) this.setWindowRelativeMouseMode.invokeExact(window, enabled);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	boolean windowRelativeMouseMode(final MemorySegment window) {
		try {
			return (boolean) this.getWindowRelativeMouseMode.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetWindowPixelDensity}.
	 * @param window the window
	 * @return the pixels of the surface for one coordinate of the window, 0 when SDL fails
	 */
	float windowPixelDensity(final MemorySegment window) {
		try {
			return (float) this.getWindowPixelDensity.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * The refresh rate of the display the window is on ({@code SDL_GetDisplayForWindow}, {@code SDL_GetCurrentDisplayMode}).
	 * @param window the window
	 * @return hertz, 0 when SDL does not say (no display, a driver without modes such as {@code offscreen} may give 0)
	 */
	float windowRefreshRate(final MemorySegment window) {
		try {
			final int display = (int) this.getDisplayForWindow.invokeExact(window);
			if (display == 0) {
				return 0.0f;
			}
			final MemorySegment mode = (MemorySegment) this.getCurrentDisplayMode.invokeExact(display);
			if (mode.address() == 0) {
				return 0.0f;
			}
			return mode.reinterpret(Sdl.DISPLAY_MODE_REFRESH_RATE + 4).get(ValueLayout.JAVA_FLOAT, Sdl.DISPLAY_MODE_REFRESH_RATE);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_SetClipboardText} or {@code SDL_SetPrimarySelectionText}: the video thread only.
	 * @param primary true for the selection of the middle button, false for the clipboard of copy and paste
	 * @param text the text
	 * @return false when SDL refuses (no primary selection on this video driver)
	 */
	boolean setClipboardText(final boolean primary, final String text) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment value = call.allocateFrom(text);
			return primary ? (boolean) this.setPrimarySelectionText.invokeExact(value) : (boolean) this.setClipboardText.invokeExact(value);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetClipboardText} or {@code SDL_GetPrimarySelectionText}: the video thread only. SDL gives an empty string, to free,
	 * when there is no text.
	 * @param primary true for the selection of the middle button, false for the clipboard of copy and paste
	 * @return the text, "" for none
	 */
	String clipboardText(final boolean primary) {
		try {
			final MemorySegment text = primary ? (MemorySegment) this.getPrimarySelectionText.invokeExact()
					: (MemorySegment) this.getClipboardText.invokeExact();
			if (text.address() == 0) {
				return "";
			}
			try {
				return Sdl.string(text);
			} finally {
				this.free.invokeExact(text);
			}
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_EnableScreenSaver} or {@code SDL_DisableScreenSaver}: SDL stops the screen saver by default once the video starts.
	 * @param allowed true to let it start
	 * @return false when SDL refuses
	 */
	boolean allowScreenSaver(final boolean allowed) {
		try {
			return allowed ? (boolean) this.enableScreenSaver.invokeExact() : (boolean) this.disableScreenSaver.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_ScreenSaverEnabled}.
	 * @return whether the screen saver may start
	 */
	boolean screenSaverEnabled() {
		try {
			return (boolean) this.screenSaverEnabled.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetDisplays}: the identifiers of the displays.
	 * @return the identifiers in SDL's order, null when SDL fails
	 */
	int[] displays() {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment list = (MemorySegment) this.getDisplays.invokeExact(count);
			if (list.address() == 0) {
				return null;
			}
			try {
				final int[] ids = new int[Math.max(0, count.get(ValueLayout.JAVA_INT, 0))];
				final MemorySegment view = list.reinterpret((long) ids.length * Integer.BYTES);
				for (int i = 0; i < ids.length; i++) {
					ids[i] = view.get(ValueLayout.JAVA_INT, (long) i * Integer.BYTES);
				}
				return ids;
			} finally {
				this.free.invokeExact(list);
			}
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetDisplayName}.
	 * @param display the identifier of the display
	 * @return its name, "" when SDL has none
	 */
	String displayName(final int display) {
		try {
			return Sdl.string((MemorySegment) this.getDisplayName.invokeExact(display));
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetDisplayBounds}.
	 * @param display the identifier of the display
	 * @return x, y, width, height in the desktop space, null when SDL fails
	 */
	int[] displayBounds(final int display) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment rect = call.allocate(Sdl.RECT_SIZE, Integer.BYTES);
			if (!(boolean) this.getDisplayBounds.invokeExact(display, rect)) {
				return null;
			}
			return new int[] { rect.get(ValueLayout.JAVA_INT, Sdl.RECT_X), rect.get(ValueLayout.JAVA_INT, Sdl.RECT_Y), rect.get(ValueLayout.JAVA_INT, Sdl.RECT_W),
					rect.get(ValueLayout.JAVA_INT, Sdl.RECT_H) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetDisplayUsableBounds}: the bounds of a display without the taskbar, the dock or the panels.
	 * @param display the identifier of the display
	 * @return x, y, width, height in the desktop space, null when SDL fails
	 */
	int[] displayUsableBounds(final int display) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment rect = call.allocate(Sdl.RECT_SIZE, Integer.BYTES);
			if (!(boolean) this.getDisplayUsableBounds.invokeExact(display, rect)) {
				return null;
			}
			return new int[] { rect.get(ValueLayout.JAVA_INT, Sdl.RECT_X), rect.get(ValueLayout.JAVA_INT, Sdl.RECT_Y), rect.get(ValueLayout.JAVA_INT, Sdl.RECT_W),
					rect.get(ValueLayout.JAVA_INT, Sdl.RECT_H) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetWindowSize}: the size in window coordinates (the unit of {@code SDL_SetWindowSize} and of the position).
	 * @param window the window
	 * @return width and height, null when SDL fails
	 */
	int[] windowSize(final MemorySegment window) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment width = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment height = call.allocate(ValueLayout.JAVA_INT);
			if (!(boolean) this.getWindowSize.invokeExact(window, width, height)) {
				return null;
			}
			return new int[] { width.get(ValueLayout.JAVA_INT, 0), height.get(ValueLayout.JAVA_INT, 0) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetWindowBordersSize}: the decorations around the window (the title bar is the top).
	 * @param window the window
	 * @return top, left, bottom, right, null when SDL cannot say (no decorations known: a window system without borders)
	 */
	int[] windowBordersSize(final MemorySegment window) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment top = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment left = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment bottom = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment right = call.allocate(ValueLayout.JAVA_INT);
			if (!(boolean) this.getWindowBordersSize.invokeExact(window, top, left, bottom, right)) {
				return null;
			}
			return new int[] { top.get(ValueLayout.JAVA_INT, 0), left.get(ValueLayout.JAVA_INT, 0), bottom.get(ValueLayout.JAVA_INT, 0), right.get(ValueLayout.JAVA_INT, 0) };
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetPrimaryDisplay}.
	 * @return the identifier of the primary display, 0 when SDL fails
	 */
	int primaryDisplay() {
		try {
			return (int) this.getPrimaryDisplay.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetDisplayForWindow}.
	 * @param window the window
	 * @return the identifier of the display it is on, 0 when SDL fails
	 */
	int displayForWindow(final MemorySegment window) {
		try {
			return (int) this.getDisplayForWindow.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_ShowWindow}.
	 * @param window the window
	 * @return false when SDL refuses
	 */
	boolean showWindow(final MemorySegment window) {
		try {
			return (boolean) this.showWindow.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_CreateSystemCursor}: a cursor of the theme of the system.
	 * @param id one of the {@code SYSTEM_CURSOR_*} values
	 * @return the cursor (to destroy with {@link #destroyCursor}), a null pointer when SDL cannot make it
	 */
	MemorySegment createSystemCursor(final int id) {
		try {
			return (MemorySegment) this.createSystemCursor.invokeExact(id);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_CreateColorCursor} of an image ({@code SDL_CreateSurfaceFrom}, which SDL copies into the cursor: nothing is held
	 * after the call).
	 * @param image the shape, with its alpha
	 * @param hotX the pixel of the image that points, from its left
	 * @param hotY the pixel of the image that points, from its top
	 * @return the cursor (to destroy with {@link #destroyCursor}), a null pointer when SDL cannot make it
	 */
	MemorySegment createColorCursor(final BufferedImage image, final int hotX, final int hotY) {
		try (Arena call = Arena.ofConfined()) {
			final int width = image.getWidth();
			final int height = image.getHeight();
			final int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
			final MemorySegment memory = call.allocate((long) pixels.length * Integer.BYTES, Integer.BYTES);
			MemorySegment.copy(pixels, 0, memory, ValueLayout.JAVA_INT, 0, pixels.length);
			final MemorySegment surface = (MemorySegment) this.createSurfaceFrom.invokeExact(width, height, Sdl.PIXELFORMAT_ARGB8888, memory,
					width * Integer.BYTES);
			if (surface.address() == 0) {
				return MemorySegment.NULL;
			}
			try {
				return (MemorySegment) this.createColorCursor.invokeExact(surface, hotX, hotY);
			} finally {
				this.destroySurface.invokeExact(surface);
			}
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GetDefaultCursor}.
	 * @return the default cursor of the system (owned by SDL: never destroyed)
	 */
	MemorySegment defaultCursor() {
		try {
			return (MemorySegment) this.getDefaultCursor.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_SetCursor}.
	 * @param cursor the cursor to show, or a null pointer to redraw the current one
	 * @return false when SDL refuses
	 */
	boolean setCursor(final MemorySegment cursor) {
		try {
			return (boolean) this.setCursor.invokeExact(cursor);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_DestroyCursor}.
	 * @param cursor a cursor made by {@link #createSystemCursor} or {@link #createColorCursor}
	 */
	void destroyCursor(final MemorySegment cursor) {
		try {
			this.destroyCursor.invokeExact(cursor);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_ShowCursor} or {@code SDL_HideCursor}.
	 * @param visible true to show the cursor
	 * @return false when SDL refuses
	 */
	boolean setCursorVisible(final boolean visible) {
		try {
			return visible ? (boolean) this.showCursor.invokeExact() : (boolean) this.hideCursor.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_Vulkan_GetInstanceExtensions}: the extensions an instance needs for the surfaces of SDL.
	 * @return their names, null when SDL fails
	 */
	List<String> vulkanInstanceExtensions() {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
			final MemorySegment names = (MemorySegment) this.vulkanGetInstanceExtensions.invokeExact(count);
			if (names.address() == 0) {
				return null;
			}
			final int n = count.get(ValueLayout.JAVA_INT, 0);
			final MemorySegment array = names.reinterpret(ValueLayout.ADDRESS.byteSize() * n);
			final List<String> out = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				out.add(Sdl.string(array.getAtIndex(ValueLayout.ADDRESS, i)));
			}
			return out;
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_Vulkan_CreateSurface}, without allocator.
	 * @param window the window, made with {@link #WINDOW_VULKAN}
	 * @param instance the VkInstance
	 * @return the VkSurfaceKHR, 0 when SDL fails
	 */
	long vulkanCreateSurface(final MemorySegment window, final MemorySegment instance) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment out = call.allocate(ValueLayout.JAVA_LONG);
			if (!(boolean) this.vulkanCreateSurface.invokeExact(window, instance, MemorySegment.NULL, out)) {
				return 0L;
			}
			return out.get(ValueLayout.JAVA_LONG, 0);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_SetAttribute}: an attribute of the next window and context (before {@code SDL_CreateWindow}).
	 * @param attribute an {@code SDL_GLAttr}
	 * @param value its value
	 * @return false when SDL refuses it
	 */
	boolean glSetAttribute(final int attribute, final int value) {
		try {
			return (boolean) this.glSetAttribute.invokeExact(attribute, value);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_GetAttribute}: what the window and context made have of an attribute.
	 * @param attribute an {@code SDL_GLAttr}
	 * @return its value, -1 when SDL cannot say
	 */
	int glAttribute(final int attribute) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment value = call.allocate(ValueLayout.JAVA_INT);
			if (!(boolean) this.glGetAttribute.invokeExact(attribute, value)) {
				return -1;
			}
			return value.get(ValueLayout.JAVA_INT, 0);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_CreateContext}: a context for the window, current on the calling thread.
	 * @param window the window, made with {@link #WINDOW_OPENGL}
	 * @return the context, a null segment when SDL fails
	 */
	MemorySegment glCreateContext(final MemorySegment window) {
		try {
			return (MemorySegment) this.glCreateContext.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_DestroyContext}.
	 * @param context the context
	 * @return false when SDL fails
	 */
	boolean glDestroyContext(final MemorySegment context) {
		try {
			return (boolean) this.glDestroyContext.invokeExact(context);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_MakeCurrent}: the context of the window current on the calling thread.
	 * @param window the window
	 * @param context its context
	 * @return false when SDL fails
	 */
	boolean glMakeCurrent(final MemorySegment window, final MemorySegment context) {
		try {
			return (boolean) this.glMakeCurrent.invokeExact(window, context);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_GetCurrentContext}.
	 * @return the context current on the calling thread, a null segment when none
	 */
	MemorySegment glCurrentContext() {
		try {
			return (MemorySegment) this.glGetCurrentContext.invokeExact();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_SwapWindow}: present what the window drew.
	 * @param window the window
	 * @return false when SDL fails
	 */
	boolean glSwapWindow(final MemorySegment window) {
		try {
			return (boolean) this.glSwapWindow.invokeExact(window);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_SetSwapInterval}: the vertical sync of the current context.
	 * @param interval 0 (no wait) or 1 (the vertical blank)
	 * @return false when the driver cannot (Xvfb has no swap control)
	 */
	boolean glSetSwapInterval(final int interval) {
		try {
			return (boolean) this.glSetSwapInterval.invokeExact(interval);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_GetSwapInterval}: the interval of the current context.
	 * @return 0, 1 or -1 (adaptive), 0 when SDL cannot say
	 */
	int glSwapInterval() {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment value = call.allocate(ValueLayout.JAVA_INT);
			if (!(boolean) this.glGetSwapInterval.invokeExact(value)) {
				return 0;
			}
			return value.get(ValueLayout.JAVA_INT, 0);
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}

	/**
	 * {@code SDL_GL_GetProcAddress}: the address of an OpenGL function of the current context.
	 * @param name the function, e.g. {@code glClear}
	 * @return its address, 0 when the context has none
	 */
	long glProcAddress(final String name) {
		try (Arena call = Arena.ofConfined()) {
			return ((MemorySegment) this.glGetProcAddress.invokeExact(call.allocateFrom(name))).address();
		} catch (final Throwable e) {
			throw Sdl.rethrow(e);
		}
	}
}
