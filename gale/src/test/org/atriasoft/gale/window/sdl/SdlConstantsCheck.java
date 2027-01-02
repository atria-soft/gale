package org.atriasoft.gale.window.sdl;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Not a unit test: the constants and the offsets of the structures that {@link Sdl} and {@link SdlKeys} hold, against what the C
 * compiler reads in the headers of SDL3 (lot S1.2, tools/sdl-input-check.sh; nothing of SDL is loaded). {@code c} writes a C
 * program that prints {@code NAME=value} for each; {@code java} prints the same lines from the Java constants. The two outputs
 * must be equal. The names of {@link SdlKeys} give the C ones ({@code SC_F1} is {@code SDL_SCANCODE_F1}, {@code KMOD_NUM}
 * {@code SDL_KMOD_NUM}); those of {@link Sdl} are listed here.
 */
public final class SdlConstantsCheck {
	/** What {@link SdlKeys} holds that SDL does not name: gale's own combination. */
	private static final List<String> NOT_IN_SDL = List.of("KMOD_TYPING");

	private SdlConstantsCheck() {
	}

	/** The constants of Sdl: Java name to the C expression. */
	private static Map<String, String> sdl() {
		final Map<String, String> map = new TreeMap<>();
		map.put("INIT_VIDEO", "SDL_INIT_VIDEO");
		map.put("WINDOW_HIDDEN", "SDL_WINDOW_HIDDEN");
		map.put("WINDOWPOS_CENTERED_MASK", "SDL_WINDOWPOS_CENTERED_MASK");
		map.put("EVENT_DISPLAY_FIRST", "SDL_EVENT_DISPLAY_FIRST");
		map.put("EVENT_DISPLAY_LAST", "SDL_EVENT_DISPLAY_LAST");
		map.put("EVENT_WINDOW_DISPLAY_CHANGED", "SDL_EVENT_WINDOW_DISPLAY_CHANGED");
		map.put("EVENT_WINDOW_DISPLAY_SCALE_CHANGED", "SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED");
		map.put("WINDOW_RESIZABLE", "SDL_WINDOW_RESIZABLE");
		map.put("WINDOW_MINIMIZED", "SDL_WINDOW_MINIMIZED");
		map.put("WINDOW_MAXIMIZED", "SDL_WINDOW_MAXIMIZED");
		map.put("WINDOW_FULLSCREEN", "SDL_WINDOW_FULLSCREEN");
		map.put("WINDOW_INPUT_FOCUS", "SDL_WINDOW_INPUT_FOCUS");
		map.put("WINDOW_OPENGL", "SDL_WINDOW_OPENGL");
		map.put("WINDOW_VULKAN", "SDL_WINDOW_VULKAN");
		for (final String attribute : new String[] { "RED_SIZE", "GREEN_SIZE", "BLUE_SIZE", "ALPHA_SIZE", "DOUBLEBUFFER", "DEPTH_SIZE", "STENCIL_SIZE",
				"MULTISAMPLEBUFFERS", "MULTISAMPLESAMPLES", "CONTEXT_PROFILE_MASK", "CONTEXT_FLAGS", "CONTEXT_DEBUG_FLAG" }) {
			map.put("GL_" + attribute, "SDL_GL_" + attribute);
		}
		map.put("GL_CONTEXT_PROFILE_COMPATIBILITY", "SDL_GL_CONTEXT_PROFILE_COMPATIBILITY");
		for (final String event : new String[] { "QUIT", "WINDOW_EXPOSED", "WINDOW_MOVED", "WINDOW_PIXEL_SIZE_CHANGED", "WINDOW_MINIMIZED", "WINDOW_MAXIMIZED",
				"WINDOW_RESTORED", "WINDOW_MOUSE_ENTER", "WINDOW_MOUSE_LEAVE", "WINDOW_FOCUS_GAINED", "WINDOW_FOCUS_LOST", "WINDOW_CLOSE_REQUESTED", "WINDOW_ENTER_FULLSCREEN", "WINDOW_LEAVE_FULLSCREEN", "KEY_DOWN",
				"KEY_UP", "KEYMAP_CHANGED", "TEXT_INPUT", "DROP_FILE", "DROP_TEXT", "DROP_BEGIN", "DROP_COMPLETE", "DROP_POSITION", "CLIPBOARD_UPDATE", "MOUSE_MOTION", "MOUSE_BUTTON_DOWN", "MOUSE_BUTTON_UP", "MOUSE_WHEEL" }) {
			map.put("EVENT_" + event, "SDL_EVENT_" + event);
		}
		for (final String cursor : new String[] { "DEFAULT", "TEXT", "WAIT", "CROSSHAIR", "PROGRESS", "NWSE_RESIZE", "NESW_RESIZE", "EW_RESIZE", "NS_RESIZE",
				"MOVE", "NOT_ALLOWED", "POINTER", "NW_RESIZE", "N_RESIZE", "NE_RESIZE", "E_RESIZE", "SE_RESIZE", "S_RESIZE", "SW_RESIZE", "W_RESIZE",
				"COUNT" }) {
			map.put("SYSTEM_CURSOR_" + cursor, "SDL_SYSTEM_CURSOR_" + cursor);
		}
		map.put("RECT_X", "offsetof(SDL_Rect, x)");
		map.put("RECT_Y", "offsetof(SDL_Rect, y)");
		map.put("RECT_W", "offsetof(SDL_Rect, w)");
		map.put("RECT_H", "offsetof(SDL_Rect, h)");
		map.put("RECT_SIZE", "sizeof(SDL_Rect)");
		map.put("EVENT_SIZE", "sizeof(SDL_Event)");
		map.put("EVENT_TYPE", "offsetof(SDL_CommonEvent, type)");
		map.put("DISPLAY_MODE_REFRESH_RATE", "offsetof(SDL_DisplayMode, refresh_rate)");
		map.put("EVENT_TIMESTAMP", "offsetof(SDL_CommonEvent, timestamp)");
		map.put("EVENT_WINDOW_ID", "offsetof(SDL_WindowEvent, windowID)");
		map.put("EVENT_DATA1", "offsetof(SDL_WindowEvent, data1)");
		map.put("EVENT_DATA2", "offsetof(SDL_WindowEvent, data2)");
		map.put("DROP_X", "offsetof(SDL_DropEvent, x)");
		map.put("DROP_Y", "offsetof(SDL_DropEvent, y)");
		map.put("DROP_DATA", "offsetof(SDL_DropEvent, data)");
		map.put("CLIPBOARD_OWNER", "offsetof(SDL_ClipboardEvent, owner)");
		map.put("KEY_SCANCODE", "offsetof(SDL_KeyboardEvent, scancode)");
		map.put("KEY_MOD", "offsetof(SDL_KeyboardEvent, mod)");
		map.put("KEY_DOWN", "offsetof(SDL_KeyboardEvent, down)");
		map.put("KEY_REPEAT", "offsetof(SDL_KeyboardEvent, repeat)");
		map.put("TEXT_TEXT", "offsetof(SDL_TextInputEvent, text)");
		map.put("MOTION_X", "offsetof(SDL_MouseMotionEvent, x)");
		map.put("MOTION_Y", "offsetof(SDL_MouseMotionEvent, y)");
		map.put("MOTION_XREL", "offsetof(SDL_MouseMotionEvent, xrel)");
		map.put("MOTION_YREL", "offsetof(SDL_MouseMotionEvent, yrel)");
		map.put("BUTTON_BUTTON", "offsetof(SDL_MouseButtonEvent, button)");
		map.put("BUTTON_DOWN", "offsetof(SDL_MouseButtonEvent, down)");
		map.put("BUTTON_X", "offsetof(SDL_MouseButtonEvent, x)");
		map.put("BUTTON_Y", "offsetof(SDL_MouseButtonEvent, y)");
		map.put("WHEEL_Y", "offsetof(SDL_MouseWheelEvent, y)");
		map.put("WHEEL_MOUSE_X", "offsetof(SDL_MouseWheelEvent, mouse_x)");
		map.put("WHEEL_MOUSE_Y", "offsetof(SDL_MouseWheelEvent, mouse_y)");
		map.put("INIT_GAMEPAD", "SDL_INIT_GAMEPAD");
		for (final String event : new String[] { "AXIS_MOTION", "BUTTON_DOWN", "BUTTON_UP", "ADDED", "REMOVED" }) {
			map.put("EVENT_GAMEPAD_" + event, "SDL_EVENT_GAMEPAD_" + event);
		}
		map.put("GAMEPAD_WHICH", "offsetof(SDL_GamepadDeviceEvent, which)");
		map.put("GAMEPAD_BUTTON", "offsetof(SDL_GamepadButtonEvent, button)");
		map.put("GAMEPAD_BUTTON_DOWN", "offsetof(SDL_GamepadButtonEvent, down)");
		map.put("GAMEPAD_AXIS", "offsetof(SDL_GamepadAxisEvent, axis)");
		map.put("GAMEPAD_AXIS_VALUE", "offsetof(SDL_GamepadAxisEvent, value)");
		return map;
	}

	/** The windowID is at the same offset in every structure the window reads (one constant serves them all). */
	private static final String[] WINDOW_ID_STRUCTS = { "SDL_KeyboardEvent", "SDL_TextInputEvent", "SDL_DropEvent", "SDL_MouseMotionEvent", "SDL_MouseButtonEvent", "SDL_MouseWheelEvent" };

	private static String cNameOfKeys(final String javaName) {
		if (javaName.startsWith("SC_")) {
			return "SDL_SCANCODE_" + javaName.substring(3);
		}
		if (javaName.startsWith("KMOD_")) {
			return "SDL_" + javaName;
		}
		if (javaName.equals("KEYCODE_SCANCODE_MASK")) {
			return "SDLK_SCANCODE_MASK";
		}
		if (javaName.equals("KEYCODE_EXTENDED_MASK")) {
			return "SDLK_EXTENDED_MASK";
		}
		throw new IllegalStateException("SdlKeys." + javaName + " has no C name here: add its rule");
	}

	private static List<Field> keyFields() {
		final List<Field> fields = new ArrayList<>();
		for (final Field field : SdlKeys.class.getDeclaredFields()) {
			if (Modifier.isPublic(field.getModifiers()) && Modifier.isStatic(field.getModifiers()) && field.getType() == int.class
					&& !SdlConstantsCheck.NOT_IN_SDL.contains(field.getName())) {
				fields.add(field);
			}
		}
		return fields;
	}

	private static String javaValue(final Field field) throws IllegalAccessException {
		field.setAccessible(true);
		final Object value = field.get(null);
		return value instanceof final String text ? text : Long.toString(((Number) value).longValue());
	}

	public static void main(final String[] args) throws Exception {
		if (args.length != 1 || !(args[0].equals("c") || args[0].equals("java"))) {
			System.out.println("usage: SdlConstantsCheck c|java");
			Runtime.getRuntime().halt(2);
		}
		final boolean c = args[0].equals("c");
		if (c) {
			System.out.println("#include <stddef.h>\n#include <stdio.h>\n#include <SDL3/SDL.h>");
			System.out.println("int main(void) {");
		}
		for (final Map.Entry<String, String> entry : sdl().entrySet()) {
			emit(c, "Sdl." + entry.getKey(), entry.getValue(), "%lld", true, javaValue(Sdl.class.getDeclaredField(entry.getKey())));
		}
		for (final String struct : SdlConstantsCheck.WINDOW_ID_STRUCTS) {
			emit(c, "Sdl.EVENT_WINDOW_ID@" + struct, "offsetof(" + struct + ", windowID)", "%lld", true, javaValue(Sdl.class.getDeclaredField("EVENT_WINDOW_ID")));
		}
		for (final String struct : new String[] { "SDL_GamepadButtonEvent", "SDL_GamepadAxisEvent" }) {
			emit(c, "Sdl.GAMEPAD_WHICH@" + struct, "offsetof(" + struct + ", which)", "%lld", true, javaValue(Sdl.class.getDeclaredField("GAMEPAD_WHICH")));
		}
		emit(c, "Sdl.HINT_NO_SIGNAL_HANDLERS", "SDL_HINT_NO_SIGNAL_HANDLERS", "%s", false, javaValue(Sdl.class.getDeclaredField("HINT_NO_SIGNAL_HANDLERS")));
		for (final Field field : keyFields()) {
			emit(c, "SdlKeys." + field.getName(), cNameOfKeys(field.getName()), "%lld", true, javaValue(field));
		}
		if (c) {
			System.out.println("return 0;\n}");
		}
	}

	private static void emit(final boolean c, final String name, final String expression, final String format, final boolean number, final String javaValue) {
		if (c) {
			System.out.println("printf(\"" + name + "=" + format + "\\n\", " + (number ? "(long long)(" + expression + ")" : expression) + ");");
		} else {
			System.out.println(name + "=" + javaValue);
		}
	}
}
