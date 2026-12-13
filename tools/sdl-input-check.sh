#!/usr/bin/env bash
# The inputs of the SDL3 window without X (doc/SDL_S1.md sections 2.1 and 3.2, lot S1.2). Needs a build of the module with its
# test classes (mvn -o test-compile); run it under `lourd -c`. Three checks, none needs a display, a real GPU or a keyboard:
#   1. the constants and the offsets of the structures of SDL that Sdl and SdlKeys hold (the event types, the scancodes, the key
#      modifiers, where the key, the text, the motion, the button and the wheel events keep their fields), against the headers
#      of SDL3 as the C compiler reads them (SdlConstantsCheck writes a C program and prints the Java values; the two must be
#      equal; nothing of SDL is loaded). Needs cc and the headers (package sdl3).
#   2. SdlInputRun in the sdl window under SDL's `offscreen` video driver and Vulkan on lavapipe only (implicit layers off, never
#      the NVIDIA driver, as vk-swapchain-check.sh): the application pushes real SDL structures into the queue (SDL_PushEvent: keys,
#      text, motion, buttons, wheel, enter, leave, focus), one step per frame, and compares what Gale.run gives its onKeyboard and
#      onPointer with what AWT gave: the layout character, release with the character of the press, repeat as a downRepeat (never
#      a release), Ctrl and a letter, Enter 0x0A, the keypad, text mode (a character once), the pointer in pixels from the bottom, the
#      buttons 1 2 3 6 7, the wheel 5 and 4, the grab (relative mouse, when the driver grants it: the offscreen driver does not),
#      losing and regaining the focus; the delay of the inputs inside gale (SDL's stamp to the end of onPointer / onKeyboard, printed).
#   3. SdlPaceRun, the same window and driver (lot S1.3): the loop keeps to the frame budget (at most 60 images a second, vsync off), and
#      an action posted to the GUI queue from another thread wakes the idle loop at once (median under 2 ms, instead of the 10 ms of
#      the idle wait).
#   4. SdlParityRun, the same window and driver (lot S5.1, doc/SDL_S5.md section 2): what the window gives besides the inputs, as an
#      application gets it: the cursor shapes, ... Each step is one frame, its result read from SDL itself. The disposition (AZERTY), the dead keys and the relative mouse are proven by
#      sdl-x11-input-check.sh, which has a keyboard.
# Exit status 0 when all passed, 1 when one failed, 2 for a missing package or build.
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
ldconfig -p 2> /dev/null | grep -q 'libvulkan\.so\.1' || [ -e /usr/lib/libvulkan.so.1 ] || [ -e /usr/lib64/libvulkan.so.1 ] \
	|| { echo "sdl-input-check: libvulkan.so.1 is missing (package vulkan-icd-loader)" >&2; exit 2; }
ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
	|| { echo "sdl-input-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
command -v cc > /dev/null || { echo "sdl-input-check: no C compiler (cc)" >&2; exit 2; }
[ -f "${SDL_INCLUDE:-/usr/include}/SDL3/SDL.h" ] || { echo "sdl-input-check: SDL3/SDL.h is missing (package sdl3)" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
[ -f "$LAVAPIPE" ] || { echo "sdl-input-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
case "$(basename "$LAVAPIPE")" in
	lvp_icd*.json) ;;
	*) [ "${GALE_VK_ALLOW_GPU:-}" = 1 ] \
		|| { echo "sdl-input-check: GALE_VK_ICD=$LAVAPIPE is not lavapipe (lvp_icd*.json): refused (GALE_VK_ALLOW_GPU=1 to allow)" >&2; exit 2; } ;;
esac
gale_has_test_class org.atriasoft.gale.window.sdl.SdlInputRun || { echo "sdl-input-check: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
OUT=${OUTDIR:-target/sdl-input-check}
rm -rf "$OUT"
mkdir -p "$OUT"
gale_classpath gale-vk sdl-input-check
STATUS=0

echo "=== constants and offsets against the headers of SDL3"
"$JAVA_HOME/bin/java" -Xmx128m -cp "$CP" org.atriasoft.gale.window.sdl.SdlConstantsCheck c 2> /dev/null > "$OUT/constants.c" \
	&& cc -I"${SDL_INCLUDE:-/usr/include}" -o "$OUT/constants" "$OUT/constants.c" 2> "$OUT/cc.log" \
	&& "$OUT/constants" | sort > "$OUT/constants.c.txt" \
	&& "$JAVA_HOME/bin/java" -Xmx128m -cp "$CP" org.atriasoft.gale.window.sdl.SdlConstantsCheck java 2> /dev/null | sort > "$OUT/constants.java.txt" \
	|| { echo "FAIL the constants program could not be built or run (see $OUT/cc.log)"; STATUS=1; }
if [ -s "$OUT/constants.c.txt" ] && diff "$OUT/constants.c.txt" "$OUT/constants.java.txt" > "$OUT/constants.diff"; then
	echo "ok   $(wc -l < "$OUT/constants.java.txt") constants and offsets equal to the headers"
else
	echo "FAIL the constants of Sdl or SdlKeys differ from the headers (< the C compiler, > Java):"
	head -20 "$OUT/constants.diff"
	STATUS=1
fi

echo "=== the pushed events, through the sdl window of Gale.run (offscreen video driver, Vulkan on lavapipe)"
unset DISPLAY WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
# Nothing of the session of the user (no session bus, no input method), the screensaver allowed, Mesa's software GL
unset DBUS_SESSION_BUS_ADDRESS XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
export SDL_VIDEO_ALLOW_SCREENSAVER=1
# the session bus is also found at $XDG_RUNTIME_DIR/bus: a runtime directory of its own, empty
mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && export XDG_RUNTIME_DIR="$(cd "$OUT/xdg" && pwd)"
# An unset address with DISPLAY set lets libdbus autolaunch a dbus-daemon (on this display), which may outlive the run: an address of
# its own, to a socket that does not exist, so that nothing connects and nothing is launched.
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus"
export LIBGL_ALWAYS_SOFTWARE=1
export __GLX_VENDOR_LIBRARY_NAME=mesa
export SDL_VIDEO_DRIVER=offscreen
export VK_DRIVER_FILES="$LAVAPIPE"
export VK_LOADER_LAYERS_DISABLE='~implicit~'
export LP_NUM_THREADS=${LP_NUM_THREADS:-4}
timeout -k 5 180 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off -Dgale.backend=vulkan \
	--enable-native-access=ALL-UNNAMED -cp "$CP" org.atriasoft.gale.window.sdl.SdlInputRun push "$OUT/events.log" > "$OUT/push.log" 2>&1
GOT=$?
grep -E "^(ok|FAIL|skip|sdl-input-run|  )" "$OUT/push.log"
grep -E "^I " "$OUT/events.log" | sed 's/^/     /'
grep -q "on the video driver 'offscreen'" "$OUT/push.log" || { echo "FAIL not the offscreen video driver of SDL"; STATUS=1; }
if [ "$GOT" -ne 0 ]; then
	echo "FAIL SdlInputRun: exit status $GOT (log: $OUT/push.log)"
	STATUS=1
fi

echo "=== the loop of the window: the frame budget and the wake-up (offscreen video driver, Vulkan on lavapipe, vsync off)"
timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off -Dgale.backend=vulkan \
	--enable-native-access=ALL-UNNAMED -cp "$CP" org.atriasoft.gale.window.sdl.SdlPaceRun > "$OUT/pace.log" 2>&1
GOT=$?
grep -E "^(ok|FAIL|     |sdl-pace-run)" "$OUT/pace.log"
if [ "$GOT" -ne 0 ]; then
	echo "FAIL SdlPaceRun: exit status $GOT (log: $OUT/pace.log)"
	STATUS=1
fi

echo "=== what the window gives besides the inputs: cursors, drops, eyedropper, monitors, screensaver, clipboard (offscreen video driver, Vulkan on lavapipe)"
# SDL's own hint is 0 here (its default): the screen saver the run sees is allowed only by the call of the window
SDL_VIDEO_ALLOW_SCREENSAVER=0 timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off -Dgale.backend=vulkan \
	--enable-native-access=ALL-UNNAMED -cp "$CP" org.atriasoft.gale.window.sdl.SdlParityRun offscreen > "$OUT/parity.log" 2>&1
GOT=$?
grep -E "^(ok|skip|FAIL|     |sdl-parity-run)" "$OUT/parity.log"
grep -q "on the video driver 'offscreen'" "$OUT/parity.log" || { echo "FAIL not the offscreen video driver of SDL (parity)"; STATUS=1; }
if [ "$GOT" -ne 0 ]; then
	echo "FAIL SdlParityRun: exit status $GOT (log: $OUT/parity.log)"
	STATUS=1
fi
# The same run with the application that stops the screen saver (SDL's hint is 1 here: only the call of the window can stop it), and the
# eyedropper on a private session bus (never the bus of the user): a dbus-daemon of its own, without service directories, so that no
# portal is started; the window is offered the pick (a bus is there) and the portal that is not there ends it unsupported.
if [ -x /usr/bin/dbus-daemon ]; then
	echo "=== the eyedropper on a private session bus without a portal"
	# the socket of the bus is in the output directory of this run (an absolute path), whatever XDG_RUNTIME_DIR is: two runs with their own
	# OUTDIR never share it
	BUS_SOCKET="$(cd "$OUT" && pwd)/private-bus"
	cat > "$OUT/bus.conf" <<EOF
<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
<busconfig><type>session</type><listen>unix:path=$BUS_SOCKET</listen><auth>EXTERNAL</auth><policy context="default"><allow send_destination="*" eavesdrop="true"/><allow eavesdrop="true"/><allow own="*"/></policy></busconfig>
EOF
	/usr/bin/dbus-daemon --config-file="$OUT/bus.conf" --nofork --print-address > "$OUT/bus.address" 2> "$OUT/bus.log" &
	BUS_PID=$!
	for _ in $(seq 50); do
		[ -s "$OUT/bus.address" ] && break
		sleep 0.1
	done
	DBUS_SESSION_BUS_ADDRESS=$(head -1 "$OUT/bus.address") timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx256m -Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off \
		-Dgale.backend=vulkan -Dparity.screensaver=false -Dparity.nohalt=true --enable-native-access=ALL-UNNAMED -cp "$CP" org.atriasoft.gale.window.sdl.SdlParityRun offscreen bus > "$OUT/parity-bus.log" 2>&1
	GOT=$?
	kill "$BUS_PID" 2> /dev/null
	# -Dparity.nohalt: main returns, nothing halts the JVM: it ended alone (a status 124 would be the timeout) as an editor's main does
	grep -E "^(ok|skip|FAIL|     |sdl-parity-run)" "$OUT/parity-bus.log" | grep -E "eyedropper|sdl-parity-run|FAIL"
	if [ "$GOT" -ne 0 ]; then
		echo "FAIL SdlParityRun on a private bus: exit status $GOT (log: $OUT/parity-bus.log)"
		STATUS=1
	fi
else
	echo "skip the eyedropper on a private session bus (no /usr/bin/dbus-daemon)"
fi
[ "$STATUS" -eq 0 ] && echo "sdl-input-check: all passed"
exit "$STATUS"
