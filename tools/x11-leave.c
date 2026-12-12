/*
 * Sends a window the LeaveNotify the X server sends when the pointer leaves it (mode NotifyNormal, detail NotifyNonlinear),
 * as a synthetic event (XSendEvent). Used by tools/sdl-x11-input-check.sh: SDL's x11 driver answers such an event by
 * clearing its mouse focus (SDL_SetMouseFocus(NULL)) even in relative mouse mode, and then tags its raw motions with no
 * window (windowID 0). The display is the one of DISPLAY, which the script has checked to be its own Xvfb.
 *
 *   x11-leave WINDOW_ID
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <X11/Xlib.h>

int main(int argc, char **argv) {
	if (argc != 2) {
		fprintf(stderr, "usage: x11-leave WINDOW_ID\n");
		return 2;
	}
	Display *display = XOpenDisplay(NULL);
	if (display == NULL) {
		fprintf(stderr, "x11-leave: cannot open the display\n");
		return 2;
	}
	const Window window = (Window) strtoul(argv[1], NULL, 0);
	XEvent event;
	memset(&event, 0, sizeof(event));
	event.xcrossing.type = LeaveNotify;
	event.xcrossing.display = display;
	event.xcrossing.window = window;
	event.xcrossing.root = DefaultRootWindow(display);
	event.xcrossing.subwindow = None;
	event.xcrossing.time = CurrentTime;
	event.xcrossing.x = -10;
	event.xcrossing.y = -10;
	event.xcrossing.mode = NotifyNormal;
	event.xcrossing.detail = NotifyNonlinear;
	event.xcrossing.same_screen = True;
	event.xcrossing.focus = True;
	const Status sent = XSendEvent(display, window, False, LeaveWindowMask, &event);
	XSync(display, False);
	XCloseDisplay(display);
	return sent ? 0 : 1;
}
