"""
Another program on the X display, for tools/sdl-x11-input-check.sh (lot S5.1): it owns the CLIPBOARD selection with a text, as any
Tk application does, so that the SDL window of gale reads a text that comes from outside its own process. Not SDL on both sides: two
SDL clients (tools/sdl-clipboard.c) do not always see each other's clipboard after one of them owned it (SDL 3.4.20, X11).

    python3 -I x11-clipboard-owner.py TEXT SECONDS     prints "ready" once it owns the clipboard, serves it for SECONDS seconds
"""
import sys
import time
import tkinter

root = tkinter.Tk()
root.withdraw()
root.clipboard_clear()
root.clipboard_append(sys.argv[1])
root.update()
print("ready", flush=True)
end = time.time() + float(sys.argv[2])
while time.time() < end:
    root.update()
    time.sleep(0.01)
