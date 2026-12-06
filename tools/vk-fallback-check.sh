#!/usr/bin/env bash
# The choice and the fallback of the render backend (doc/RENDER_VULKAN.md sections 2 and 9, lot R6.8), with the real providers
# and the real Vulkan probe (RenderBackendProvider.unavailable), through VkFallbackRun (test sources). Needs a build of the module
# with its test classes (mvn -o test-compile). Light: no shader, no frame, no window; run it under `lourd -c`.
#
# Never on a real GPU (V6; an ICD file that is not lavapipe's is refused unless GALE_VK_ALLOW_GPU=1): only lavapipe is loaded (VK_DRIVER_FILES; the NVIDIA driver is not even opened), or a file that does
# not exist (no driver at all), the implicit layers are off. No X server: OpenGL cannot open a window here, so the implicit cases
# check the choice only (Vulkan made preferred as R6bis will do), the announcement is the line the log prints.
#   A. lavapipe, Vulkan preferred, nothing asked          -> vulkan, no announcement
#   A2. same, no window asked either                      -> vulkan in the sdl window when SDL3 loads and its video initialises (lot R6.7;
#                                                            the probe makes SDL_Init(VIDEO) then quits it: here on SDL's offscreen
#                                                            driver, never on the display of the machine), else gl announced
#   A3. same, SDL's x11 driver without DISPLAY (a machine without display, over SSH)
#                                                         -> gl, announced with the reason of the sdl window (its video does not initialise)
#   B. VK_DRIVER_FILES -> a missing file, -Dgale.backend=vulkan (Gale.run, headless)
#                                                         -> GaleStartException naming the reason, exit status 1
#   C. same, nothing asked                                -> gl, the announcement once, exit status 0
#   D. lavapipe, -Dgale.vk.device=nvidia, -Dgale.backend=vulkan -> the same refusal, the reason names the device asked for
#   E. same, nothing asked                                -> gl, the announcement once
# Exit status 0 when all passed, 1 when one failed, 2 for a missing package or build.
set -u
cd "$(dirname "$0")/.." || exit 2
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
	|| { echo "vk-fallback-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
[ -f "$LAVAPIPE" ] || { echo "vk-fallback-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
# never a GPU driver (V6): an ICD file that is not lavapipe's is refused, like the device of vk-device-check.sh
case "$(basename "$LAVAPIPE")" in
	lvp_icd*.json) ;;
	*) [ "${GALE_VK_ALLOW_GPU:-}" = 1 ] \
		|| { echo "vk-fallback-check: GALE_VK_ICD=$LAVAPIPE is not lavapipe (lvp_icd*.json): refused, it would load a GPU driver (GALE_VK_ALLOW_GPU=1 to allow)" >&2; exit 2; } ;;
esac
[ -d target/test-classes/org/atriasoft/gale/render/vk ] || { echo "vk-fallback-check: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
OUT=${OUTDIR:-target/vk-fallback-check}
mkdir -p "$OUT"
if [ ! -f target/cp-test.txt ] || [ pom.xml -nt target/cp-test.txt ]; then
	MAVEN_OPTS="-Xmx512m" /usr/bin/mvn -o -q dependency:build-classpath -Dmdep.outputFile=target/cp-test.txt -Dmdep.includeScope=test \
		|| { echo "vk-fallback-check: the classpath could not be written" >&2; exit 2; }
fi
unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
# Nothing of the session of the user (no session bus, no input method), the screensaver allowed: SDL talks to D-Bus for the screensaver
# and the input methods. A runtime directory of its own, empty (the bus is also found at $XDG_RUNTIME_DIR/bus), and an address to a
# socket that does not exist, so that libdbus launches nothing (an unset address lets it autolaunch a dbus-daemon that may outlive the run).
unset DBUS_SESSION_BUS_ADDRESS XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
export SDL_VIDEO_ALLOW_SCREENSAVER=1
mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && export XDG_RUNTIME_DIR="$(cd "$OUT/xdg" && pwd)"
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus"
export VK_LOADER_LAYERS_DISABLE='~implicit~'
# the probe of the sdl window initialises SDL's video: never on the display of the machine
export SDL_VIDEO_DRIVER=offscreen
ABSENT="$OUT/no-such-driver.json"
rm -f "$ABSENT"
STATUS=0

# run NAME DRIVER_FILE EXPECTED_STATUS JAVA_ARGS... : runs VkFallbackRun, output in $OUT/NAME.log, then the log is shown
run() {
	local name=$1 driver=$2 expected=$3
	shift 3
	echo "=== $name"
	SDL_VIDEO_DRIVER="${VIDEO:-$SDL_VIDEO_DRIVER}" VK_DRIVER_FILES="$driver" timeout -k 5 60 "$JAVA_HOME/bin/java" -Xmx256m --enable-native-access=ALL-UNNAMED \
		-cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" "$@" > "$OUT/$name.log" 2>&1
	local got=$?
	cat "$OUT/$name.log"
	if [ "$got" -ne "$expected" ]; then
		echo "FAIL $name: exit status $got, expected $expected"
		STATUS=1
	fi
}

# has NAME TEXT : the log holds TEXT; count NAME TEXT N : the log holds TEXT on exactly N lines
has() {
	grep -qF -- "$2" "$OUT/$1.log" || { echo "FAIL $1: the log does not hold '$2'"; STATUS=1; }
}
count() {
	local n
	n=$(grep -cF -- "$2" "$OUT/$1.log")
	[ "$n" -eq "$3" ] || { echo "FAIL $1: '$2' on $n lines, expected $3"; STATUS=1; }
}

run A-available "$LAVAPIPE" 0 org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan
has A-available "SELECTED backend=vulkan window=headless"
count A-available "cannot run" 0

if [ -n "$(ldconfig -p 2> /dev/null | grep 'libSDL3\.so\.0')" ] || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ]; then
	run A2-default-window "$LAVAPIPE" 0 org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan default
	has A2-default-window "SELECTED backend=vulkan window=sdl"
	count A2-default-window "cannot run" 0
else
	run A2-default-window "$LAVAPIPE" 1 org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan default
	has A2-default-window "SELECTED backend=gl window=awt"
	has A2-default-window "'vulkan' (VULKAN) is skipped, no window shows it by default"
fi

if [ -n "$(ldconfig -p 2> /dev/null | grep 'libSDL3\.so\.0')" ] || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ]; then
	VIDEO=x11 run A3-no-display "$LAVAPIPE" 1 org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan default
	has A3-no-display "SELECTED backend=gl window=awt"
	has A3-no-display "'vulkan' (VULKAN) is skipped, no window shows it by default (the window 'sdl' cannot open (SDL3 cannot initialise its video"
	count A3-no-display "is used instead" 1
fi

run B-refused "$ABSENT" 1 -Dgale.backend=vulkan -Dgale.window=headless org.atriasoft.gale.render.vk.VkFallbackRun explicit
has B-refused "REFUSED GaleStartException"
has B-refused "The render backend 'vulkan' (-Dgale.backend) cannot run, and no other is taken in its place"
has B-refused "no Vulkan"
count B-refused "REFUSED" 1

run C-fallback "$ABSENT" 0 org.atriasoft.gale.render.vk.VkFallbackRun implicit gl
has C-fallback "SELECTED backend=gl window=awt"
has C-fallback "the render backend 'vulkan' cannot run (vulkan: no Vulkan"
has C-fallback "the render backend 'gl' (OPENGL) is used instead"
count C-fallback "is used instead" 1

run D-refused-device "$LAVAPIPE" 1 -Dgale.vk.device=nvidia -Dgale.backend=vulkan -Dgale.window=headless org.atriasoft.gale.render.vk.VkFallbackRun explicit
has D-refused-device "REFUSED GaleStartException"
has D-refused-device "no other is taken in its place"
has D-refused-device "no Vulkan device matches gale.vk.device=nvidia"
has D-refused-device "llvmpipe"

run E-fallback-device "$LAVAPIPE" 0 -Dgale.vk.device=nvidia org.atriasoft.gale.render.vk.VkFallbackRun implicit gl
has E-fallback-device "SELECTED backend=gl window=awt"
count E-fallback-device "is used instead" 1

[ "$STATUS" -eq 0 ] && echo "vk-fallback-check: all passed"
exit "$STATUS"
