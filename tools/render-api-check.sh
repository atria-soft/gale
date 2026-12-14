#!/usr/bin/env bash
# Draws a grid of features through the render API on the OpenGL device (test/apicheck/RenderApiCheck, with the legacy programs
# of data/apicheck), six frames that must draw the same pixels (the ring growing at the fifth), twice: in its own virtual X server
# (Xvfb) with the software OpenGL of Mesa (llvmpipe), like gl-device-check.sh. Needs a build of the module with its test
# classes (mvn -o test-compile), glslc and spirv-cross (the sample shader and the seven native twins of the check programs
# are built into $OUT/shaders). The pictures of each run go to $OUT/run1 and $OUT/run2 (api.png, api.rgba, diff-*.png when they differ). Then the API mode
# (ApiCheckRun: Gale.run on the same OpenGL, the native twins of the programs, the window read by captureWindow) runs
# twice, into $OUT/mode1 and $OUT/mode2 (api-mode.rgba, api-mode.png), and its picture must equal the api.rgba of the first
# run (the legacy programs), to the pixel.
# With --backend vulkan, the API mode then runs on the Vulkan device of lavapipe, without a window (-Dgale.window=headless:
# the window is the device's own image, read by captureWindow), four times: with 1 sample in the window (the test knob
# -Dgale.vk.windowSamples=1: the GL window of Xvfb has 1) then with the default 4, each under -Dgale.debug=true (validation layer
# with its synchronization validation: 0 message required from the instance to its destruction), then without (the vkCmd*
# functions linked as critical); the pictures go to $OUT/vulkan-s1-true, -s1-false, -s4-true and -s4-false. The 1-sample ones are
# compared to the GL API mode ($OUT/mode1/api-mode.rgba) cell by cell, to the pixel (the alpha of cell 4 aside, see below); the 4-sample
# ones to the 1-sample one with the tolerance of cell 3 (VULKAN_4_SAMPLES); debug and not must be equal at each count. Only
# lavapipe is loaded (VK_DRIVER_FILES, implicit layers off), as in vk-device-check.sh: never a real GPU.
# Everything runs in the SDL3 window with its OpenGL context (lot S5.2, doc/SDL_S5.md: no AWT any more): the legacy grid of
# RenderApiCheck (SdlGlHarness) and the API mode alike, on SDL's x11 video driver on the same Xvfb (the grid stays on x11:
# SDL's offscreen driver, which makes its context by EGL, blends the alpha of cell 4 differently from GLX, 2368 px, S5.0), with nothing of the
# session of the user (no session bus, no input method); the OpenGL backend loads the functions of its context through the window
# itself, never pass LWJGL's explicit initialisation. GALE_GL_SAMPLES (default 1, the samples the AWT canvas of the former grid had
# under Xvfb, which has no multisample visual for it; SDL gets 4 there) sets those of the SDL window: the pictures are the ones
# AWT drew, to the pixel. --window awt (until lot S5.6 removes the AWT window) runs the API mode in the AWT window instead, to compare
# it with the grid of the SDL window.
# Exit status 0 when all passed, 1 when a check failed or the two runs differ, 2 for a missing tool.
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
BACKEND=gl
WINDOW=sdl
while [ $# -gt 0 ]; do
	case "$1" in
		--backend) BACKEND=${2:-}; shift 2 || shift ;;
		--backend=*) BACKEND=${1#--backend=}; shift ;;
		--window) WINDOW=${2:-}; shift 2 || shift ;;
		--window=*) WINDOW=${1#--window=}; shift ;;
		*) echo "render-api-check: unknown argument $1 (only --backend gl|vulkan, --window sdl|awt)" >&2; exit 2 ;;
	esac
done
case "$WINDOW" in
	awt|sdl) ;;
	*) echo "render-api-check: unknown window '$WINDOW' (sdl or awt)" >&2; exit 2 ;;
esac
case "$BACKEND" in
	gl|vulkan) ;;
	*) echo "render-api-check: unknown backend '$BACKEND' (gl or vulkan)" >&2; exit 2 ;;
esac
# The rules of the Vulkan API mode against the GL one (ApiCheckCompare: cell:pixels:largest channel difference, cell:blend for the
# alpha of cell 4); every cell not listed is equal to the pixel:
# - cell 4, the alpha blend: the GL window of Xvfb has no alpha bits (it reads 255), the Vulkan window is BGRA8 and keeps the
#   alpha the blend writes: red, green and blue equal to the pixel, and the alpha expected from the grid's definition (191 in the
#   blended rectangle, 255 elsewhere in the cell).
VULKAN_RULES=(4:blend)
# The 4-sample window against the 1-sample one: only the edges of the wireframe of cell 3 are partly covered once resolved
# (measured 249 px, by at most 128); the rest is equal to the pixel.
VULKAN_4_SAMPLES=(3:260:128)
command -v Xvfb > /dev/null || { echo "render-api-check: Xvfb is not installed" >&2; exit 2; }
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
if [ "$BACKEND" = vulkan ]; then
	ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
		|| { echo "render-api-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
	LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
	[ -f "$LAVAPIPE" ] || { echo "render-api-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
	[ -f /usr/share/vulkan/explicit_layer.d/VkLayer_khronos_validation.json ] \
		|| { echo "render-api-check: the validation layer is missing (package vulkan-validation-layers)" >&2; exit 2; }
fi
OUT=${OUTDIR:-target/render-api-check}
mkdir -p "$OUT"
gale_classpath gale-gl render-api-check
rm -rf "$OUT/shaders" "$OUT/run1" "$OUT/run2" "$OUT/mode1" "$OUT/mode2" "$OUT"/vulkan-s*
"$JAVA_HOME/bin/java" -Xmx256m \
	-cp "$CP" org.atriasoft.gale.render.shader.ShaderBuild \
	--sources gale/src/test/resources --out "$OUT/shaders" --work "$OUT/shader-work" \
	|| { echo "render-api-check: the sample shader and the native twins could not be built (needs glslc and spirv-cross)" >&2; exit 2; }
DISPLAY_FILE=$(mktemp)
Xvfb -displayfd 3 -screen 0 "1280x720x24" -ac +extension GLX +render -noreset 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
trap 'kill "$XVFB_PID" 2> /dev/null; rm -f "$DISPLAY_FILE"' EXIT
for _ in $(seq 50); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "render-api-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
export DISPLAY=":$(cat "$DISPLAY_FILE")"
unset WAYLAND_DISPLAY
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=${LP_NUM_THREADS:-4}
STATUS=0
# lavapipe and llvmpipe on purpose: their advice is an INFO line, not the WARN a player would get (doc/RUNTIME.md, "Diagnostics")
# OpenGL pinned: Vulkan is the default since R6bis, and this mode is the one that compares to the OpenGL grid
ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
	|| { echo "render-api-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
# nothing of the session of the user: no session bus (also found at $XDG_RUNTIME_DIR/bus, and never launched), no input method, the screensaver allowed
unset DBUS_SESSION_BUS_ADDRESS XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && XDG_RUNTIME_DIR="$(cd "$OUT/xdg" && pwd)" && export XDG_RUNTIME_DIR
# An unset address with DISPLAY set lets libdbus autolaunch a dbus-daemon (on this display), which may outlive the run: an address of
# its own, to a socket that does not exist, so that nothing connects and nothing is launched.
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus"
export SDL_VIDEO_DRIVER=x11 SDL_VIDEO_ALLOW_SCREENSAVER=1 __GLX_VENDOR_LIBRARY_NAME=mesa
# SDL may choose EGL: Mesa's vendor file only (the NVIDIA one is installed on this machine)
EGL_VENDOR=${EGL_VENDOR_FILE:-/usr/share/glvnd/egl_vendor.d/50_mesa.json}
[ -f "$EGL_VENDOR" ] || { echo "$(basename "$0" .sh): $EGL_VENDOR is missing (package mesa): without it another EGL vendor (NVIDIA) could load a real GPU" >&2; exit 2; }
export __EGL_VENDOR_LIBRARY_FILENAMES="$EGL_VENDOR"
# the grid: always the SDL window (the checks make a device on its context)
GRID_FLAGS=(-Dgale.gl.samples="${GALE_GL_SAMPLES:-1}" -Djava.awt.headless=true)
MODE_FLAGS=(-Dgale.backend=gl -Dgale.diag.softwareExpected=true)
if [ "$WINDOW" = sdl ]; then
	MODE_FLAGS+=(-Dgale.window=sdl -Dgale.gl.samples="${GALE_GL_SAMPLES:-1}" -Djava.awt.headless=true)
else
	MODE_FLAGS+=(-Dgale.window=awt)
fi
for RUN in run1 run2; do
	echo "== $RUN"
	timeout -k 5 150 "$JAVA_HOME/bin/java" -Xmx512m "${GRID_FLAGS[@]}" --enable-native-access=ALL-UNNAMED \
		-cp "$OUT/shaders:$CP" \
		org.atriasoft.gale.test.apicheck.RenderApiCheck "$OUT/$RUN" || STATUS=1
done
if [ -f "$OUT/run1/api.rgba" ] && [ -f "$OUT/run2/api.rgba" ] && cmp -s "$OUT/run1/api.rgba" "$OUT/run2/api.rgba"; then
	echo "PASS the two runs draw the same pixels"
else
	echo "FAIL the two runs differ (or one did not finish): $OUT/run1/api.rgba, $OUT/run2/api.rgba"
	STATUS=1
fi
# the API mode: what the native twins draw through Gale.run, against what the legacy programs drew in the first run
for RUN in mode1 mode2; do
	echo "== api mode $RUN"
	timeout -k 5 150 "$JAVA_HOME/bin/java" -Xmx512m "${MODE_FLAGS[@]}" --enable-native-access=ALL-UNNAMED \
		-cp "$OUT/shaders:$CP" \
		org.atriasoft.gale.test.apicheck.ApiCheckRun "$OUT/$RUN" > "$OUT/$RUN.log" 2>&1 || STATUS=1
	cat "$OUT/$RUN.log"
	"$JAVA_HOME/bin/java" -Xmx128m -cp "$CP" \
		org.atriasoft.gale.test.apicheck.ApiCheckCompare "$OUT/run1/api.rgba" "$OUT/$RUN/api-mode.rgba" || STATUS=1
done
if [ -f "$OUT/mode1/api-mode.rgba" ] && [ -f "$OUT/mode2/api-mode.rgba" ] && cmp -s "$OUT/mode1/api-mode.rgba" "$OUT/mode2/api-mode.rgba"; then
	echo "PASS the two runs of the API mode draw the same pixels"
else
	echo "FAIL the two runs of the API mode differ (or one did not finish): $OUT/mode1/api-mode.rgba, $OUT/mode2/api-mode.rgba"
	STATUS=1
fi
if [ "$BACKEND" = vulkan ]; then
	# the API mode on lavapipe, no X server: the window is the device's own image
	kill "$XVFB_PID" 2> /dev/null
	unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
	export VK_DRIVER_FILES="$LAVAPIPE"
	export VK_LOADER_LAYERS_DISABLE='~implicit~'
	export VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true
	for SAMPLES in 1 4; do
		for DEBUG in true false; do
			echo "== api mode on Vulkan (lavapipe), $SAMPLES sample(s) in the window, -Dgale.debug=$DEBUG"
			timeout -k 5 150 "$JAVA_HOME/bin/java" -Xmx512m -Dgale.debug=$DEBUG -Dgale.backend=vulkan -Dgale.window=headless -Dgale.vk.device=cpu -Dgale.diag.softwareExpected=true \
				-Dgale.vk.windowSamples=$SAMPLES -Dgale.vk.pipelineCache=off --enable-native-access=ALL-UNNAMED \
				-cp "$OUT/shaders:$CP" \
				org.atriasoft.gale.test.apicheck.ApiCheckRun "$OUT/vulkan-s$SAMPLES-$DEBUG" || STATUS=1
			if [ "$SAMPLES" = 1 ]; then
				REFERENCE="$OUT/mode1/api-mode.rgba"
				RULES=("${VULKAN_RULES[@]}")
			else
				REFERENCE="$OUT/vulkan-s1-$DEBUG/api-mode.rgba"
				RULES=("${VULKAN_4_SAMPLES[@]}")
			fi
			"$JAVA_HOME/bin/java" -Xmx128m -cp "$CP" \
				org.atriasoft.gale.test.apicheck.ApiCheckCompare "$REFERENCE" "$OUT/vulkan-s$SAMPLES-$DEBUG/api-mode.rgba" \
				"${RULES[@]}" || STATUS=1
		done
		if [ -f "$OUT/vulkan-s$SAMPLES-true/api-mode.rgba" ] && [ -f "$OUT/vulkan-s$SAMPLES-false/api-mode.rgba" ] \
			&& cmp -s "$OUT/vulkan-s$SAMPLES-true/api-mode.rgba" "$OUT/vulkan-s$SAMPLES-false/api-mode.rgba"; then
			echo "PASS the two runs on Vulkan with $SAMPLES sample(s) draw the same pixels"
		else
			echo "FAIL the two runs on Vulkan with $SAMPLES sample(s) differ (or one did not finish): $OUT/vulkan-s$SAMPLES-true, $OUT/vulkan-s$SAMPLES-false"
			STATUS=1
		fi
	done
fi
[ "$STATUS" -eq 0 ] && echo "render-api-check: PASS" || echo "render-api-check: FAIL"
exit "$STATUS"
