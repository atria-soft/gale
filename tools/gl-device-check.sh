#!/usr/bin/env bash
# Makes a GlDevice on a real OpenGL context and one object of each kind (GlDeviceSmoke), in the SDL3 window (lot S5.2, doc/SDL_S5.md,
# SDL's x11 video driver): in its own virtual X server (Xvfb) with the software OpenGL of Mesa (llvmpipe), like dementia/tools/reference-images.sh.
# GALE_GL_SAMPLES (default 1, what the check recorded on that server) sets the samples of the window. Needs a build of the
# module with its test classes (mvn -o test-compile). The native sample shader (gale/src/test/resources/.../sample/litShadow.*,
# not in gale's main jar) is built here, into $OUT/shaders, with glslc and spirv-cross. Prints PASS/FAIL per check;
# exit status 0 when all passed, 1 when one failed, 2 for a missing tool. Runs with -Dgale.debug=true: the creations
# check the OpenGL errors and label their objects, which a release run does not, the window asks a debug context and the device sets the
# debug callback (GlDebugOutput): 0 error and 0 high or medium message over the scenes is required, a provoked invalid call must be reported
# with the label of its object, and a negative run (one invalid call hidden in the scenes) must fail that check. Then GlDrawCost prints what a call costs, critical or not,
# and the time to safepoint with a draw critical or not (the numbers behind doc/SDL_S5.md section 3.5), unless GALE_DRAW_COST=0.
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
command -v Xvfb > /dev/null || { echo "gl-device-check: Xvfb is not installed" >&2; exit 2; }
. ../.island/manifest/java-home.sh
OUT=${OUTDIR:-target/gl-device-check}
mkdir -p "$OUT"
gale_classpath gale-gl gl-device-check
# The native sample shader lives in the test resources, so the build of the module did not make its outputs: build it here.
rm -rf "$OUT/shaders"
"$JAVA_HOME/bin/java" -Xmx256m \
	-cp "$CP" org.atriasoft.gale.render.shader.ShaderBuild \
	--sources gale/src/test/resources --out "$OUT/shaders" --work "$OUT/shader-work" \
	|| { echo "gl-device-check: the sample shader could not be built (needs glslc and spirv-cross)" >&2; exit 2; }
DISPLAY_FILE=$(mktemp)
Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
trap 'kill "$XVFB_PID" 2> /dev/null; rm -f "$DISPLAY_FILE"' EXIT
for _ in $(seq 50); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "gl-device-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
export DISPLAY=":$(cat "$DISPLAY_FILE")"
unset WAYLAND_DISPLAY
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}
ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
	|| { echo "gl-device-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
# nothing of the session of the user: no session bus, no input method; an address of its own, to a socket that does not exist,
# so that libdbus launches nothing on this display
unset DBUS_SESSION_BUS_ADDRESS XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && XDG_RUNTIME_DIR="$(cd "$OUT/xdg" && pwd)" && export XDG_RUNTIME_DIR
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus"
export SDL_VIDEO_DRIVER=x11 SDL_VIDEO_ALLOW_SCREENSAVER=1 __GLX_VENDOR_LIBRARY_NAME=mesa
EGL_VENDOR=${EGL_VENDOR_FILE:-/usr/share/glvnd/egl_vendor.d/50_mesa.json}
[ -f "$EGL_VENDOR" ] || { echo "$(basename "$0" .sh): $EGL_VENDOR is missing (package mesa): without it another EGL vendor (NVIDIA) could load a real GPU" >&2; exit 2; }
export __EGL_VENDOR_LIBRARY_FILENAMES="$EGL_VENDOR"
timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx512m -Dgale.debug=true -Dgale.gl.samples="${GALE_GL_SAMPLES:-1}" -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED \
	-cp "$OUT/shaders:$CP" org.atriasoft.gale.render.gl.GlDeviceSmoke
STATUS=$?
[ "$STATUS" -eq 0 ] || exit "$STATUS"
# The debug output on the same scenes (lot S5.9, doc/SDL_S5.md section 3.6): the run above went through the debug context and the callback of
# the device (GlDebugOutput), and its checks required 0 error and 0 high or medium message over the scenes, then one provoked invalid call
# reported with the label of its object. Negative run: the same scenes with one invalid call hidden in them must fail that check, and
# only that one, or the 0 of the run above would prove nothing.
echo "negative run: one invalid call hidden in the scenes (the debug output check must fail, and only it)"
timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx512m -Dgale.debug=true -Dgale.glcheck.provoke=true -Dgale.gl.samples="${GALE_GL_SAMPLES:-1}" -Djava.awt.headless=true \
	--enable-native-access=ALL-UNNAMED -cp "$OUT/shaders:$CP" org.atriasoft.gale.render.gl.GlDeviceSmoke > "$OUT/negative.log" 2>&1
NEGATIVE=$?
FAILED=$(grep -c '^FAIL' "$OUT/negative.log")
if [ "$NEGATIVE" -ne 1 ] || [ "$FAILED" -ne 1 ] || ! grep -q '^FAIL debug output: 0 error' "$OUT/negative.log"; then
	echo "FAIL negative run: exit $NEGATIVE, $FAILED failed checks, expected exit 1 and the one failure 'debug output: 0 error' (see $OUT/negative.log)"
	exit 1
fi
echo "PASS negative run: the provoked invalid call made the debug output check fail"
# The cost of a call and whether a draw may be critical (GlDrawCost, doc/SDL_S5.md section 3.5): numbers, not checks, so a failure to run
# it is the only way it can fail the script. GALE_DRAW_COST=0 skips it. Without -Dgale.debug: a release device, as a game runs.
[ "${GALE_DRAW_COST:-1}" = 0 ] && exit 0
echo "GlDrawCost: the cost of the calls (numbers of this machine, llvmpipe: the call cost, not the raster)"
timeout -k 5 300 "$JAVA_HOME/bin/java" -Xmx512m -Dgale.gl.samples="${GALE_GL_SAMPLES:-1}" -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED \
	-cp "$CP" org.atriasoft.gale.render.gl.GlDrawCost ns || { echo "FAIL GlDrawCost ns"; exit 1; }
# the time the JVM waits for a thread in a draw before it reaches a safepoint, with and without critical, from the safepoint log
for MODE in normal critical; do
	timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx512m -Xlog:safepoint:file="$OUT/safepoint-$MODE.log" -Dgale.gl.samples="${GALE_GL_SAMPLES:-1}" \
		-Djava.awt.headless=true --enable-native-access=ALL-UNNAMED -cp "$CP" org.atriasoft.gale.render.gl.GlDrawCost "ttsp-$MODE" \
		|| { echo "FAIL GlDrawCost ttsp-$MODE"; exit 1; }
	# "Reaching safepoint: N ns" is the time to safepoint of every operation
	awk -v mode="$MODE" '/Reaching safepoint:/ { for (i = 1; i <= NF; i++) if ($i == "safepoint:") { n++; t = $(i + 1); if (t > max) max = t; sum += t } }
		END { printf "ttsp %s: %d safepoints, time to safepoint mean %.0f ns, max %d ns (-Xlog:safepoint, %s)\n", mode, n, n ? sum / n : 0, max, "'"$OUT"'/safepoint-" mode ".log" }' \
		"$OUT/safepoint-$MODE.log"
done
