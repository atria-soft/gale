#!/usr/bin/env bash
# The swapchain of the Vulkan backend in the SDL3 window (doc/RENDER_VULKAN.md sections 5, 7 and 9, lot R6.7), through
# VkSwapchainRun (test sources). Needs a build of the module with its test classes (mvn -o test-compile); run it under `lourd -c`.
#
# No X server, no display, never a real GPU (V6; an ICD file that is not lavapipe's is refused unless GALE_VK_ALLOW_GPU=1): SDL's
# `offscreen` video driver (SDL_VIDEO_DRIVER=offscreen) gives its window a VK_EXT_headless_surface, only lavapipe is loaded
# (VK_DRIVER_FILES; the NVIDIA driver is not even opened), the implicit layers are off, the validation layer checks the
# synchronization too. Each run is Gale.run under -Dgale.backend=vulkan, 300 frames:
#   present   (no -Dgale.window: the sdl window, the default of Vulkan): three resizes, a minimisation (the events pushed: the
#             offscreen driver cannot minimise, nothing is presented while minimised), the vertical sync turned on once at run time
#             (MAILBOX, then FIFO), 0 validation message, the last frame captured;
#   offscreen (-Dgale.window=headless, no swapchain): the same frames, the capture to compare.
#   present-1sample (the sdl window, -Dgale.vk.windowSamples=1, a test knob): the colour of the window is copied into the image
#             instead of resolved (the barrier of the acquisition, the copy, the layout of the presentation), the same checks.
# Both with -Dgale.debug=true, then the present run again without debug. The captures must be equal to the byte.
# Exit status 0 when all passed, 1 when one failed, 2 for a missing package or build.
set -u
cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
	|| { echo "vk-swapchain-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
	|| { echo "vk-swapchain-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
[ -f "$LAVAPIPE" ] || { echo "vk-swapchain-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
case "$(basename "$LAVAPIPE")" in
	lvp_icd*.json) ;;
	*) [ "${GALE_VK_ALLOW_GPU:-}" = 1 ] \
		|| { echo "vk-swapchain-check: GALE_VK_ICD=$LAVAPIPE is not lavapipe (lvp_icd*.json): refused, it would load a GPU driver (GALE_VK_ALLOW_GPU=1 to allow)" >&2; exit 2; } ;;
esac
[ -f /usr/share/vulkan/explicit_layer.d/VkLayer_khronos_validation.json ] \
	|| { echo "vk-swapchain-check: the validation layer is missing (package vulkan-validation-layers)" >&2; exit 2; }
[ -f target/test-classes/org/atriasoft/gale/render/vk/VkSwapchainRun.class ] || { echo "vk-swapchain-check: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
OUT=${OUTDIR:-target/vk-swapchain-check}
mkdir -p "$OUT"
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt -Dmdep.includeScope=test \
		|| { echo "vk-swapchain-check: the classpath could not be written" >&2; exit 2; }
fi
unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
# Nothing of the session of the user (no session bus, no input method), the screensaver allowed: SDL talks to D-Bus for the screensaver
# and the input methods. A runtime directory of its own, empty (the bus is also found at $XDG_RUNTIME_DIR/bus), and an address to a
# socket that does not exist, so that libdbus launches nothing (an unset address lets it autolaunch a dbus-daemon that may outlive the run).
unset DBUS_SESSION_BUS_ADDRESS XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
export SDL_VIDEO_ALLOW_SCREENSAVER=1
mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && export XDG_RUNTIME_DIR="$(cd "$OUT/xdg" && pwd)"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus"
export SDL_VIDEO_DRIVER=offscreen
export VK_DRIVER_FILES="$LAVAPIPE"
export VK_LOADER_LAYERS_DISABLE='~implicit~'
export VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true
export LP_NUM_THREADS=${LP_NUM_THREADS:-4}
STATUS=0

# run NAME MODE DEBUG JAVA_ARGS... : VkSwapchainRun, its log in $OUT/NAME.log, its capture in $OUT/NAME.rgba
run() {
	local name=$1 mode=$2 debug=$3
	shift 3
	echo "=== $name ($mode, -Dgale.debug=$debug)"
	rm -f "$OUT/$name.rgba"
	timeout -k 5 180 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.debug="$debug" -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off -Dgale.backend=vulkan "$@" \
		--enable-native-access=ALL-UNNAMED -cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.vk.VkSwapchainRun \
		"$OUT/$name.rgba" "$mode" > "$OUT/$name.log" 2>&1
	local got=$?
	grep -E "^(frame |swapchain:|capture |0 validation|FAIL|vk-swapchain-run)|SDL window|Vulkan swapchain|Vulkan on|ERROR|WARN" "$OUT/$name.log" \
		| grep -vF "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'"
	if [ "$got" -ne 0 ]; then
		echo "FAIL $name: exit status $got (log: $OUT/$name.log)"
		STATUS=1
	fi
}

run present-debug present true
grep -q "SDL window .* on the video driver 'offscreen'" "$OUT/present-debug.log" || { echo "FAIL present-debug: not the sdl window on the offscreen driver"; STATUS=1; }
run offscreen-debug offscreen true -Dgale.window=headless
run present present false
run present-1sample-debug present true -Dgale.vk.windowSamples=1
for NAME in present-debug present present-1sample-debug; do
	if [ -f "$OUT/$NAME.rgba" ] && [ -f "$OUT/offscreen-debug.rgba" ] && cmp -s "$OUT/$NAME.rgba" "$OUT/offscreen-debug.rgba"; then
		echo "capture of $NAME equal to the off-screen one ($(stat -c %s "$OUT/$NAME.rgba") bytes)"
	else
		echo "FAIL the capture of $NAME differs from the off-screen one (or is missing)"
		STATUS=1
	fi
done
[ "$STATUS" -eq 0 ] && echo "vk-swapchain-check: all passed"
exit "$STATUS"
