#!/usr/bin/env bash
# The choice and the fallback of the render backend (doc/RENDER_VULKAN.md sections 2 and 9, lot R6.8), with the real providers
# and the real Vulkan probe (RenderBackendProvider.unavailable), through VkFallbackRun (test sources). Needs a build of the module
# with its test classes (mvn -o test-compile). Light: no shader, no frame, no window; run it under `lourd -c`.
#
# Never on a real GPU (V6; an ICD file that is not lavapipe's is refused unless GALE_VK_ALLOW_GPU=1): only lavapipe is loaded (VK_DRIVER_FILES; the NVIDIA driver is not even opened), or a file that does
# not exist (no driver at all), the implicit layers are off. No X server: OpenGL cannot open a window here, so the implicit cases
# check the choice only (the real providers: Vulkan above OpenGL since R6bis), the announcement is the line the log prints.
# The default never lands on a software device when OpenGL could be used (R6bis): lavapipe is accepted with -Dgale.vk.device=cpu
# (asked for) or when no window but headless is asked (OpenGL cannot show it), and passed over for OpenGL otherwise (A4).
#   A. lavapipe, -Dgale.vk.device=cpu, nothing else asked -> vulkan, no announcement
#   A2. same, no window asked either                      -> vulkan in the sdl window when SDL3 loads and its video initialises (lot R6.7;
#                                                            the probe makes SDL_Init(VIDEO) then quits it: here on SDL's offscreen
#                                                            driver, never on the display of the machine), else (S5.4) no window is a default for any API: refused, naming SDL3
#                                                            and the way out (the AWT window is removed since lot S5.6: -Dgale.window=headless draws Vulkan off screen)
#   A3. same, SDL's x11 driver without DISPLAY (a machine without display, over SSH)
#                                                         -> refused (the SDL3 window is the only one), the reason names the sdl window (its video does not initialise)
#   A4. lavapipe, no -Dgale.vk.device, nothing asked      -> gl, announced once: the render backend 'vulkan' is not taken by default (the only
#                                                            Vulkan device is a software one); with -Dgale.window=headless (which OpenGL
#                                                            cannot show): vulkan, taken after all (the one line says OpenGL cannot show it)
#   B. VK_DRIVER_FILES -> a missing file, -Dgale.backend=vulkan (Gale.run, headless)
#                                                         -> GaleStartException naming the reason, exit status 1
#   C. same, nothing asked                                -> gl, the announcement once, exit status 0
#   D. lavapipe, -Dgale.vk.device=nvidia, -Dgale.backend=vulkan -> the same refusal, the reason names the device asked for
#   E. same, nothing asked                                -> gl, the announcement once
# A4, C and E expect gl in the sdl window where SDL3 is installed, like A2 and A3 they expect the refusal naming SDL3 where it is not.
# Exit status 0 when all passed, 1 when one failed, 2 for a missing package or build.
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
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
gale_has_test_class org.atriasoft.gale.render.vk.VkFallbackRun || { echo "vk-fallback-check: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
OUT=${OUTDIR:-target/vk-fallback-check}
mkdir -p "$OUT"
gale_classpath gale-gl vk-fallback-check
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
# SDL3 is the default window of every API since lot S5.4: where it is not installed the default choice has no window at all and is
# refused (naming SDL3), so the cases that expect "gl in the sdl window" expect that refusal there
if [ -n "$(ldconfig -p 2> /dev/null | grep 'libSDL3\.so\.0')" ] || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ]; then
	SDL3=1
else
	SDL3=
fi

# run NAME DRIVER_FILE EXPECTED_STATUS JAVA_ARGS... : runs VkFallbackRun, output in $OUT/NAME.log, then the log is shown
run() {
	local name=$1 driver=$2 expected=$3
	shift 3
	echo "=== $name"
	SDL_VIDEO_DRIVER="${VIDEO:-$SDL_VIDEO_DRIVER}" VK_DRIVER_FILES="$driver" timeout -k 5 60 "$JAVA_HOME/bin/java" -Xmx256m --enable-native-access=ALL-UNNAMED \
		-cp "$CP" "$@" > "$OUT/$name.log" 2>&1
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
# no_default_window NAME DRIVER_FILE EXPECTED_STATUS JAVA_ARGS... : where SDL3 is not installed, the default choice has no window for any API:
# refused, the refusal names SDL3 and the way out (the window of the Vulkan and OpenGL backends alike)
no_default_window() {
	run "$@"
	has "$1" "NO-WINDOW No window opens by default for the render backends 'vulkan' (VULKAN), 'gl' (OPENGL)"
	has "$1" "SDL3"
	has "$1" "-Dgale.window=headless draws Vulkan off screen"
	count "$1" "SELECTED" 0
}

run A-available "$LAVAPIPE" 0 -Dgale.vk.device=cpu org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan
has A-available "SELECTED backend=vulkan window=headless"
count A-available "cannot run" 0
count A-available "is used instead" 0

# the default never lands on lavapipe when OpenGL could be used
if [ -n "$SDL3" ]; then
	run A4-software-default "$LAVAPIPE" 0 org.atriasoft.gale.render.vk.VkFallbackRun implicit gl default
	has A4-software-default "SELECTED backend=gl window=sdl"
	has A4-software-default "the render backend 'vulkan' is not taken by default (the Vulkan device it would take is a software one (llvmpipe"
	has A4-software-default "the render backend 'gl' (OPENGL) is used instead"
	count A4-software-default "is used instead" 1
else
	no_default_window A4-software-default "$LAVAPIPE" 1 org.atriasoft.gale.render.vk.VkFallbackRun implicit gl default
fi
# ... unless nothing else can show the window that was asked for
run A4b-software-headless "$LAVAPIPE" 0 org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan headless
has A4b-software-headless "SELECTED backend=vulkan window=headless"
count A4b-software-headless "not taken by default" 0
count A4b-software-headless "is used instead" 0
count A4b-software-headless "WARN" 0

if [ -n "$SDL3" ]; then
	run A2-default-window "$LAVAPIPE" 0 -Dgale.vk.device=cpu org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan default
	has A2-default-window "SELECTED backend=vulkan window=sdl"
	count A2-default-window "cannot run" 0
else
	no_default_window A2-default-window "$LAVAPIPE" 1 -Dgale.vk.device=cpu org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan default
fi

if [ -n "$SDL3" ]; then
	VIDEO=x11 run A3-no-display "$LAVAPIPE" 1 -Dgale.vk.device=cpu org.atriasoft.gale.render.vk.VkFallbackRun implicit vulkan default
	has A3-no-display "NO-WINDOW No window opens by default for the render backends 'vulkan' (VULKAN), 'gl' (OPENGL)"
	has A3-no-display "the window 'sdl' cannot open (SDL3 cannot initialise its video"
	has A3-no-display "-Dgale.window=headless draws Vulkan off screen"
	count A3-no-display "SELECTED" 0
fi

run B-refused "$ABSENT" 1 -Dgale.backend=vulkan -Dgale.window=headless org.atriasoft.gale.render.vk.VkFallbackRun explicit
has B-refused "REFUSED GaleStartException"
has B-refused "The render backend 'vulkan' (-Dgale.backend) cannot run, and no other is taken in its place"
has B-refused "no Vulkan"
count B-refused "REFUSED" 1

if [ -n "$SDL3" ]; then
	run C-fallback "$ABSENT" 0 org.atriasoft.gale.render.vk.VkFallbackRun implicit gl
	has C-fallback "SELECTED backend=gl window=sdl"
	has C-fallback "the render backend 'vulkan' cannot run (vulkan: no Vulkan"
	has C-fallback "the render backend 'gl' (OPENGL) is used instead"
	count C-fallback "is used instead" 1
else
	no_default_window C-fallback "$ABSENT" 1 org.atriasoft.gale.render.vk.VkFallbackRun implicit gl
fi

run D-refused-device "$LAVAPIPE" 1 -Dgale.vk.device=nvidia -Dgale.backend=vulkan -Dgale.window=headless org.atriasoft.gale.render.vk.VkFallbackRun explicit
has D-refused-device "REFUSED GaleStartException"
has D-refused-device "no other is taken in its place"
has D-refused-device "no Vulkan device matches gale.vk.device=nvidia"
has D-refused-device "llvmpipe"

if [ -n "$SDL3" ]; then
	run E-fallback-device "$LAVAPIPE" 0 -Dgale.vk.device=nvidia org.atriasoft.gale.render.vk.VkFallbackRun implicit gl
	has E-fallback-device "SELECTED backend=gl window=sdl"
	count E-fallback-device "is used instead" 1
else
	no_default_window E-fallback-device "$LAVAPIPE" 1 -Dgale.vk.device=nvidia org.atriasoft.gale.render.vk.VkFallbackRun implicit gl
fi

[ "$STATUS" -eq 0 ] && echo "vk-fallback-check: all passed"
exit "$STATUS"
