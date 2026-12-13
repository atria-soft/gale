/*
 * Sends a window the ClientMessage a window manager sends when the user closes it (WM_PROTOCOLS / WM_DELETE_WINDOW), as a
 * synthetic event (XSendEvent): SDL's x11 driver turns it into SDL_EVENT_WINDOW_CLOSE_REQUESTED, which gale hands to the
 * application as a request to close. Needed on a bare Xvfb, which has no window manager: `xdotool windowquit` asks the window
 * manager (_NET_CLOSE_WINDOW) and `xdotool windowclose` destroys the window without a word to SDL, so neither ends an
 * application there. Used to check that an application ends by itself when its window is closed (lot S5.4, doc/SDL_S5.md).
 * The display is the one of DISPLAY, which the caller has checked to be its own Xvfb.
 *
 *   cc -o x11-close tools/x11-close.c -lX11 && x11-close WINDOW_ID
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <X11/Xlib.h>

int main(int argc, char **argv) {
	if (argc != 2) {
		fprintf(stderr, "usage: x11-close WINDOW_ID\n");
		return 2;
	}
	Display *d = XOpenDisplay(NULL);
	if (!d) {
		return 2;
	}
	Window w = (Window) strtoul(argv[1], NULL, 0);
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
