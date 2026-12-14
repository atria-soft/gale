#!/usr/bin/env bash
# Checks that a gale application ends BY ITSELF, with the status 0, when its window is closed (lot S5.4 of doc/SDL_S5.md: without the
# System.exit of AWT, the process ends when its threads stop). Replayable for any application with a main:
#
#   gale/tools/exit-check.sh [--out DIR] [--wait SECONDS] [--end SECONDS] [--jvm "OPTS"] [--args "ARGS"] CLASSPATH MAIN
#
#   CLASSPATH   the class path of the application (its classes and the jars, the three backends of gale included)
#   MAIN        its main class
#   --out DIR   the logs and the window's folder (default: target/exit-check, relative to gale/); it is emptied first
#   --wait N    seconds the window has to appear (default 60); the close comes 3 s after it is seen
#   --end N     seconds the process has to end after the close (default 30)
#   --jvm OPTS  more options of the JVM, split on blanks (-Dgale.backend=gl, -Dgale.backend=vulkan -Dgale.vk.device=cpu...)
#   --args ARGS the arguments of the main, split on blanks
#
# What it does: its own Xvfb (-displayfd: a free display, never :99 nor :101; the socket is proved to be held by the Xvfb started
# here, with ss), the application on it with lavapipe and llvmpipe forced (VK_DRIVER_FILES to lavapipe's file, the implicit layers
# off, LIBGL_ALWAYS_SOFTWARE, GALLIUM_DRIVER=llvmpipe), SDL's x11 video driver, no session bus; it waits for the window, then closes it
# with tools/x11-close.c (the WM_DELETE_WINDOW message a window manager sends: a bare Xvfb has none, `xdotool windowquit` does nothing
# there and `windowclose` destroys the window without a word to SDL), and requires the process to end alone within --end seconds with
# the status 0, no exception in its log, and a device that is llvmpipe or lavapipe (the "Render:" line of gale; a real GPU fails the check). The display given to
# x11-close is the one of the Xvfb above, never $DISPLAY; x11-close refuses a display that has a window manager.
#
# Examples (from the folder holding the repositories, after their classes are built):
#   gale/tools/exit-check.sh "eMapFactory/target/classes:$(cat eMapFactory/target/cp-exit.txt)" org.atriasoft.emapfactory.EMapFactory
#   gale/tools/exit-check.sh --jvm "-Dgale.backend=gl" "eFlora/lab/target/classes:$(cat eFlora/lab/target/cp.txt)" org.atriasoft.eflora.lab.FloraLab
# (cp.txt is written by eFlora/tools/lab.sh, cp-exit.txt by `mvn -o dependency:build-classpath -Dmdep.outputFile=target/cp-exit.txt`).
# Exit status: 0 when the application ended alone with the status 0, 1 when it did not, 2 for a missing tool or a wrong use.
# Run it under `lourd -c`. Needs Xvfb, xdotool, cc and libX11 (to build x11-close), ss, libSDL3 and lavapipe.
set -u

HERE=$(cd "$(dirname "$0")" && pwd)
GALE=$(cd "$HERE/.." && pwd)
OUT=$GALE/target/exit-check
WAIT=60
END=30
JVM_OPTS=
APP_ARGS=
while [ $# -gt 0 ]; do
	case "$1" in
		--out) OUT=${2:?--out needs a folder}; shift 2 ;;
		--wait) WAIT=${2:?--wait needs a number}; shift 2 ;;
		--end) END=${2:?--end needs a number}; shift 2 ;;
		--jvm) JVM_OPTS=${2:-}; shift 2 ;;
		--args) APP_ARGS=${2:-}; shift 2 ;;
		-h | --help) sed -n '2,/^set -u$/{/^set -u$/!p}' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
		--) shift; break ;;
		-*) echo "exit-check: unknown option $1" >&2; exit 2 ;;
		*) break ;;
	esac
done
[ $# -eq 2 ] || { echo "usage: exit-check.sh [options] CLASSPATH MAIN (--help)" >&2; exit 2; }
CLASSPATH_ARG=$1
MAIN=$2
for tool in Xvfb xdotool cc ss timeout; do
	command -v "$tool" > /dev/null || { echo "exit-check: '$tool' is not installed" >&2; exit 2; }
done
ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
	|| { echo "exit-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
[ -f "$LAVAPIPE" ] || { echo "exit-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
case "$(basename "$LAVAPIPE")" in
	lvp_icd*.json) ;;
	*) echo "exit-check: GALE_VK_ICD=$LAVAPIPE is not lavapipe (lvp_icd*.json): refused" >&2; exit 2 ;;
esac
if [ -z "${JAVA_HOME:-}" ]; then
	manifest=$GALE
	while [ "$manifest" != / ] && [ ! -r "$manifest/.island/manifest/java-home.sh" ]; do
		manifest=$(dirname "$manifest")
	done
	[ -r "$manifest/.island/manifest/java-home.sh" ] || { echo "exit-check: no .island/manifest/java-home.sh above $GALE, and no JAVA_HOME" >&2; exit 2; }
	. "$manifest/.island/manifest/java-home.sh"
fi

rm -rf "$OUT"
mkdir -p "$OUT/home" "$OUT/xdg" || exit 2
chmod 700 "$OUT/xdg"
OUT=$(cd "$OUT" && pwd)
cc -Wall -o "$OUT/x11-close" "$HERE/x11-close.c" -lX11 2> "$OUT/cc.log" || { echo "exit-check: x11-close.c does not build (see $OUT/cc.log; package libx11)" >&2; exit 2; }

# the Xvfb of this run: a free display chosen by Xvfb itself, written to a file
DISPLAY_FILE=$(mktemp)
Xvfb -displayfd 3 -screen 0 1280x800x24 -ac +extension GLX +render -noreset -nolisten tcp 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
APP_PID=
cleanup() {
	trap - EXIT INT TERM HUP
	[ -n "$APP_PID" ] && kill -- "-$APP_PID" 2> /dev/null
	kill "$XVFB_PID" 2> /dev/null
	rm -f "$DISPLAY_FILE"
}
trap cleanup EXIT
trap 'exit 130' INT TERM HUP
for _ in $(seq 50); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "exit-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
NUMBER=$(tr -d '[:space:]' < "$DISPLAY_FILE")
case "$NUMBER" in
	99 | 101) echo "exit-check: Xvfb took the display :$NUMBER, which is not ours to use" >&2; exit 2 ;;
esac
# the display is ours: its socket is held by the Xvfb started here (and nothing else may be called "ours")
if ! ss -xlp 2> /dev/null | grep -F "/tmp/.X11-unix/X$NUMBER " | grep -q "pid=$XVFB_PID,"; then
	echo "exit-check: the socket of the display :$NUMBER is not held by our Xvfb (pid $XVFB_PID)" >&2
	exit 2
fi
XDISPLAY=":$NUMBER"
export DISPLAY=$XDISPLAY
unset WAYLAND_DISPLAY XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
# nothing of the session of the user: no bus (an address of nobody, an empty runtime folder), no input method, no accessibility bus
export XDG_RUNTIME_DIR=$OUT/xdg DBUS_SESSION_BUS_ADDRESS="unix:path=$OUT/xdg/nobus" DBUS_SYSTEM_BUS_ADDRESS="unix:path=$OUT/xdg/nosystembus" NO_AT_BRIDGE=1
# lavapipe and llvmpipe, never a real GPU
unset VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE GALE_VK_ALLOW_GPU
export VK_DRIVER_FILES=$LAVAPIPE VK_LOADER_LAYERS_DISABLE='~implicit~' LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe __GLX_VENDOR_LIBRARY_NAME=mesa
EGL_VENDOR=${EGL_VENDOR_FILE:-/usr/share/glvnd/egl_vendor.d/50_mesa.json}
[ -f "$EGL_VENDOR" ] || { echo "$(basename "$0" .sh): $EGL_VENDOR is missing (package mesa): without it another EGL vendor (NVIDIA) could load a real GPU" >&2; exit 2; }
export __EGL_VENDOR_LIBRARY_FILENAMES="$EGL_VENDOR"
export SDL_VIDEO_DRIVER=x11 SDL_VIDEO_ALLOW_SCREENSAVER=1
# the pointer of the server starts over the middle of the screen: parked in the corner, outside the window
xdotool mousemove 1279 799 || { echo "exit-check: the pointer could not be parked" >&2; exit 2; }

# The log of the run: INFO to the console whatever the application's own configuration says (the labs log little), so that the device
# gale draws on is in it ("Render: gl on llvmpipe ...", read below). --jvm may name another -Dlogback.configurationFile.
cat > "$OUT/logback.xml" << 'XML'
<configuration>
	<appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender">
		<encoder><pattern>%d{HH:mm:ss.SSS} [%thread] %-5level %logger -- %msg%n</pattern></encoder>
	</appender>
	<root level="INFO"><appender-ref ref="STDOUT"/></root>
</configuration>
XML
# shellcheck disable=SC2086
setsid timeout -k 5 $((WAIT + END + 30)) "$JAVA_HOME/bin/java" -Xmx1g --enable-native-access=ALL-UNNAMED -Duser.home="$OUT/home" \
	-Dgale.diag.softwareExpected=true "-Dlogback.configurationFile=$OUT/logback.xml" $JVM_OPTS -cp "$CLASSPATH_ARG" "$MAIN" $APP_ARGS > "$OUT/run.log" 2>&1 &
APP_PID=$!

# the window: the Xvfb is ours and bare, so a mapped window of the screen is the application's (its own process group, found by pid first)
find_window() {
	local pid window
	for pid in $APP_PID $(pgrep -s "$APP_PID" 2> /dev/null); do
		window=$(xdotool search --onlyvisible --pid "$pid" 2> /dev/null | head -n 1)
		[ -n "$window" ] && { echo "$window"; return; }
	done
	xdotool search --onlyvisible --name . 2> /dev/null | head -n 1
}
WINDOW=
for _ in $(seq $((WAIT * 2))); do
	kill -0 "$APP_PID" 2> /dev/null || break
	WINDOW=$(find_window)
	[ -n "$WINDOW" ] && break
	sleep 0.5
done
if [ -z "$WINDOW" ]; then
	echo "exit-check: FAIL the application opened no window in $WAIT s (see $OUT/run.log)" >&2
	exit 1
fi
echo "exit-check: window $WINDOW on $XDISPLAY, closing it in 3 s"
sleep 3
"$OUT/x11-close" "$XDISPLAY" "$WINDOW" || { echo "exit-check: x11-close refused (status $?)" >&2; exit 2; }

for _ in $(seq $((END * 2))); do
	kill -0 "$APP_PID" 2> /dev/null || break
	sleep 0.5
done
STATUS=0
if kill -0 "$APP_PID" 2> /dev/null; then
	echo "exit-check: FAIL the application still runs $END s after the close (threads left; jstack of the JVM below)" >&2
	JVM=$(pgrep -s "$APP_PID" java 2> /dev/null | head -n 1)
	[ -n "$JVM" ] && "$JAVA_HOME/bin/jstack" "$JVM" 2> /dev/null | grep -A6 '^"[^"]*" #[0-9]* ' | grep -v daemon | head -n 40 >&2
	STATUS=1
else
	wait "$APP_PID"
	CODE=$?
	APP_PID=
	if [ "$CODE" -eq 0 ]; then
		echo "exit-check: the application ended by itself with the status 0"
	else
		echo "exit-check: FAIL the application ended with the status $CODE" >&2
		STATUS=1
	fi
fi
if grep -q "Exception" "$OUT/run.log"; then
	echo "exit-check: FAIL exceptions in $OUT/run.log:" >&2
	grep -n "Exception" "$OUT/run.log" | head -n 5 >&2
	STATUS=1
fi
# no real GPU: gale says on which device it draws ("Render: gl on llvmpipe ..."), every such line must name llvmpipe or lavapipe (the Vulkan
# device lines too: "(cpu, ...)"), and one at least must be there. (Not a grep for RADV or Radeon: the CPU line of the log says "Radeon 780M".)
RENDER=$(grep -E "Diagnostics -- Render: [a-z]+ on " "$OUT/run.log")
if [ -z "$RENDER" ]; then
	echo "exit-check: FAIL no 'Render:' line in $OUT/run.log: the device the application drew on is not proven to be software" >&2
	STATUS=1
elif echo "$RENDER" | grep -v -i -E "llvmpipe|lavapipe" | grep -q .; then
	echo "exit-check: FAIL a device other than llvmpipe or lavapipe in $OUT/run.log:" >&2
	echo "$RENDER" | grep -v -i -E "llvmpipe|lavapipe" | cut -c1-200 | head -n 3 >&2
	STATUS=1
fi
if grep -E "Vulkan device #[0-9]+ " "$OUT/run.log" | grep -v "(cpu," | grep -q .; then
	echo "exit-check: FAIL a Vulkan device that is not a CPU in $OUT/run.log:" >&2
	grep -E "Vulkan device #[0-9]+ " "$OUT/run.log" | grep -v "(cpu," | cut -c1-200 | head -n 3 >&2
	STATUS=1
fi
grep -m1 -E "Render backend|render backend" "$OUT/run.log" | cut -c1-200
[ "$STATUS" -eq 0 ] && echo "exit-check: PASS $MAIN"
exit "$STATUS"
