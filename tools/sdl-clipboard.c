/*
 * Another program on the X display, for tools/sdl-x11-input-check.sh (lot S5.1): it reads or sets the clipboard through SDL3, as
 * any application would, so that what the SDL window of gale puts there (and takes from there) is seen from outside the process.
 *
 *   sdl-clipboard get clipboard|primary            prints the text, then exits
 *   sdl-clipboard set clipboard|primary TEXT SECS  sets the text, prints "ready", serves the requests for SECS seconds
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <SDL3/SDL.h>

int main(int argc, char **argv) {
	if (argc < 3 || (strcmp(argv[1], "get") != 0 && strcmp(argv[1], "set") != 0)
			|| (strcmp(argv[2], "clipboard") != 0 && strcmp(argv[2], "primary") != 0)) {
		fprintf(stderr, "usage: %s get|set clipboard|primary [TEXT SECONDS]\n", argv[0]);
		return 2;
	}
	const int primary = strcmp(argv[2], "primary") == 0;
	SDL_SetHint(SDL_HINT_VIDEO_DRIVER, "x11");
	if (!SDL_Init(SDL_INIT_VIDEO)) {
		fprintf(stderr, "SDL_Init: %s\n", SDL_GetError());
		return 1;
	}
	int status = 0;
	if (strcmp(argv[1], "get") == 0) {
		// SDL learns what the owner of the clipboard offers from the events of the server (XFixes): they are read before asking
		for (int turn = 0; turn < 30; turn++) {
			SDL_PumpEvents();
			SDL_Delay(10);
		}
		char *text = primary ? SDL_GetPrimarySelectionText() : SDL_GetClipboardText();
		printf("%s", text == NULL ? "" : text);
		SDL_free(text);
	} else {
		if (argc != 5) {
			fprintf(stderr, "set needs TEXT and SECONDS\n");
			SDL_Quit();
			return 2;
		}
		const bool done = primary ? SDL_SetPrimarySelectionText(argv[3]) : SDL_SetClipboardText(argv[3]);
		if (!done) {
			fprintf(stderr, "set failed: %s\n", SDL_GetError());
			status = 1;
		} else {
			printf("ready\n");
			fflush(stdout);
			const Uint64 end = SDL_GetTicks() + (Uint64) (atof(argv[4]) * 1000.0);
			while (SDL_GetTicks() < end) {
				SDL_PumpEvents();
				SDL_Delay(10);
			}
		}
	}
	SDL_Quit();
	return status;
}
