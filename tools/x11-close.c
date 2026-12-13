/*
 * Sends a window the ClientMessage a window manager sends when the user closes it (WM_PROTOCOLS / WM_DELETE_WINDOW), as a
 * synthetic event (XSendEvent): SDL's x11 driver turns it into SDL_EVENT_WINDOW_CLOSE_REQUESTED, which gale hands to the
 * application as a request to close. Needed on a bare Xvfb, which has no window manager: `xdotool windowquit` asks the window
 * manager (_NET_CLOSE_WINDOW) and `xdotool windowclose` destroys the window without a word to SDL, so neither ends an
 * application there. Used by tools/exit-check.sh to check that an application ends by itself when its window is closed (lot S5.4,
 * doc/SDL_S5.md).
 *
 * The display is a required argument, never $DISPLAY: the caller names the Xvfb it started itself. The tool refuses a display
 * whose root window names a window manager (_NET_SUPPORTING_WM_CHECK): that is a session of somebody, not a bare Xvfb.
 *
 *   cc -o x11-close tools/x11-close.c -lX11 && x11-close DISPLAY WINDOW_ID        (x11-close :7 0x400003)
 *
 * Exit status: 0 when the message was sent, 2 for a wrong use, a display that cannot be opened or is not a bare X server.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <X11/Xatom.h>
#include <X11/Xlib.h>

/* A window that does not exist is an answer (the status 2), not an abort of Xlib. */
static int ignore_error(Display *d, XErrorEvent *e) {
	(void) d;
	(void) e;
	return 0;
}

/* Whether the root window of the display names a window manager. */
static int has_window_manager(Display *d) {
	Atom check = XInternAtom(d, "_NET_SUPPORTING_WM_CHECK", True);
	if (check == None) {
		return 0;
	}
	Atom type;
	int format;
	unsigned long count, after;
	unsigned char *data = NULL;
	int status = XGetWindowProperty(d, DefaultRootWindow(d), check, 0, 1, False, XA_WINDOW, &type, &format, &count, &after, &data);
	int found = status == Success && type == XA_WINDOW && count > 0;
	if (data) {
		XFree(data);
	}
	return found;
}

int main(int argc, char **argv) {
	if (argc != 3 || argv[1][0] != ':') {
		fprintf(stderr, "usage: x11-close DISPLAY WINDOW_ID     (DISPLAY like :7, the Xvfb you started: never $DISPLAY)\n");
		return 2;
	}
	Display *d = XOpenDisplay(argv[1]);
	if (!d) {
		fprintf(stderr, "x11-close: cannot open the display %s\n", argv[1]);
		return 2;
	}
	XSetErrorHandler(ignore_error);
	if (has_window_manager(d)) {
		fprintf(stderr, "x11-close: a window manager runs on %s (_NET_SUPPORTING_WM_CHECK): not a bare Xvfb, refused\n", argv[1]);
		XCloseDisplay(d);
		return 2;
	}
	Window w = (Window) strtoul(argv[2], NULL, 0);
	XWindowAttributes attributes;
	if (w == 0 || !XGetWindowAttributes(d, w, &attributes)) {
		fprintf(stderr, "x11-close: %s is not a window of %s\n", argv[2], argv[1]);
		XCloseDisplay(d);
		return 2;
	}
	XEvent e;
	memset(&e, 0, sizeof e);
	e.xclient.type = ClientMessage;
	e.xclient.window = w;
	e.xclient.message_type = XInternAtom(d, "WM_PROTOCOLS", False);
	e.xclient.format = 32;
	e.xclient.data.l[0] = XInternAtom(d, "WM_DELETE_WINDOW", False);
	e.xclient.data.l[1] = CurrentTime;
	XSendEvent(d, w, False, NoEventMask, &e);
	XFlush(d);
	XCloseDisplay(d);
	return 0;
}
