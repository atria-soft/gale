#!/usr/bin/env bash
# Runs the generated OpenGL bindings (render.gl.ffi, doc/SDL_S5.md section 3.2) on a real context: GlBindingsRun makes an OpenGL 4.5
# core context with EGL on the surfaceless platform of Mesa (no window, no X server, no Wayland) and links the functions through
# eglGetProcAddress, compiles and links a program, writes and reads back a buffer, draws on a framebuffer and reads the pixels, with
# the critical calls and without, and waits for a fence. Needs a build of the module with its test classes (mvn -o test-compile).
# SOFTWARE ONLY: the script sets LIBGL_ALWAYS_SOFTWARE=1 and GALLIUM_DRIVER=llvmpipe, unsets DISPLAY and WAYLAND_DISPLAY and points the
# EGL loader to the Mesa vendor file; GlBindingsRun refuses to start without them and refuses to draw unless the renderer string
# says llvmpipe, so the real GPU is never used. Prints PASS/FAIL per check; exit status 0 when all passed, 1 when one failed, 2 when
# the run refuses to start (not llvmpipe, no EGL surfaceless display) or a tool is missing.
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
VENDOR=${EGL_VENDOR_FILE:-/usr/share/glvnd/egl_vendor.d/50_mesa.json}
[ -f "$VENDOR" ] || { echo "gl-bindings-check: $VENDOR is missing (package mesa): the EGL loader could pick another vendor" >&2; exit 2; }
gale_classpath gale-gl gl-bindings-check
unset DISPLAY WAYLAND_DISPLAY
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4} __EGL_VENDOR_LIBRARY_FILENAMES="$VENDOR"
timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx256m --enable-native-access=ALL-UNNAMED \
	-cp "$CP" org.atriasoft.gale.render.gl.ffi.GlBindingsRun
