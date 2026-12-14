#!/usr/bin/env bash
# The inputs of the SDL3 window under SDL's x11 video driver (doc/SDL_S1.md sections 2.2 to 2.4 and 3.3, lot S1.2): a French
# keyboard (setxkbmap fr, the layout of the user), real X input from xdotool, and SdlInputRun (test sources) as the application
# that logs what gale gives it. Needs a build of the module with its test classes (mvn -o test-compile); run it under `lourd -c`.
#
# Everything happens on a virtual X server of its own (Xvfb -displayfd: the display number is the one the server says, never
# :99, :101 or the screen of the user), and no xdotool or setxkbmap command is sent before `ss -xlp` has shown that the socket of
# that display belongs to this Xvfb process (the check is made again before each step). Vulkan is lavapipe only (implicit layers
# off, never the NVIDIA driver), no window manager: the focus is given by `xdotool windowfocus`.
#
# Each step runs a few xdotool commands, then the key F12 (the barrier: X events keep their order, so when the application has
# logged F12 it has logged everything before), and compares the lines the application logged in between with the lines expected
# (SdlInputRun documents the format: `K down CHARACTER U+00E9 S` is a key, `P move 0 x,y -` a pointer, y from the bottom).
# Besides the steps it prints what SDL says about the modifiers of the right Alt under several layouts (`raw modifiers`).
# --backend gl (lot S1.4, doc/SDL_S1.md section 3.3) runs the same application, the same steps and the same expectations under the
# OpenGL backend in the SDL window: the window's own context on Mesa's llvmpipe (LIBGL_ALWAYS_SOFTWARE, __GLX_VENDOR_LIBRARY_NAME=mesa:
# never a real GPU), 4 samples when the Xvfb gives them; no Vulkan needed then.
# SdlParityRun x11 (lot S5.1) then runs on the same Xvfb: what the window gives besides the inputs, with the real x11 driver (the cursors).
# Exit status 0 when all passed, 1 when one failed, 2 for a missing package, tool or build.
set -u
cd "$(dirname "$0")/.." || exit 2
. tools/classpath.sh
[ -n "${JAVA_HOME:-}" ] || . ../.island/manifest/java-home.sh
BACKEND=vulkan
while [ $# -gt 0 ]; do
	case "$1" in
		--backend) BACKEND=${2:-}; shift 2 || shift ;;
		--backend=*) BACKEND=${1#--backend=}; shift ;;
		*) echo "sdl-x11-input-check: unknown argument $1 (only --backend vulkan|gl)" >&2; exit 2 ;;
	esac
done
case "$BACKEND" in
	vulkan) APP_FLAGS=(-Dgale.vk.device=cpu -Dgale.vk.pipelineCache=off -Dgale.backend=vulkan) ;;
	gl) APP_FLAGS=(-Dgale.backend=gl -Dgale.window=sdl -Djava.awt.headless=true) ;;
	*) echo "sdl-x11-input-check: unknown backend '$BACKEND' (vulkan or gl)" >&2; exit 2 ;;
esac
# lavapipe and llvmpipe on purpose: their advice is an INFO line, not the WARN the check would count (doc/RUNTIME.md, "Diagnostics").
APP_FLAGS+=(-Dgale.diag.softwareExpected=true)
for TOOL in Xvfb xdotool setxkbmap xev ss cc; do
	command -v "$TOOL" > /dev/null || { echo "sdl-x11-input-check: $TOOL is missing (packages xorg-server-xvfb, xdotool, xorg-setxkbmap, xorg-xev, iproute2, gcc)" >&2; exit 2; }
done
ldconfig -p 2> /dev/null | grep -q 'libSDL3\.so\.0' || [ -e /usr/lib/libSDL3.so.0 ] || [ -e /usr/lib64/libSDL3.so.0 ] \
	|| { echo "sdl-x11-input-check: libSDL3.so.0 is missing (package sdl3)" >&2; exit 2; }
LAVAPIPE=${GALE_VK_ICD:-/usr/share/vulkan/icd.d/lvp_icd.json}
if [ "$BACKEND" = vulkan ]; then
	[ -f "$LAVAPIPE" ] || { echo "sdl-x11-input-check: $LAVAPIPE is missing (package vulkan-swrast)" >&2; exit 2; }
	case "$(basename "$LAVAPIPE")" in
		lvp_icd*.json) ;;
		*) [ "${GALE_VK_ALLOW_GPU:-}" = 1 ] \
			|| { echo "sdl-x11-input-check: GALE_VK_ICD=$LAVAPIPE is not lavapipe (lvp_icd*.json): refused (GALE_VK_ALLOW_GPU=1 to allow)" >&2; exit 2; } ;;
	esac
fi
gale_has_test_class org.atriasoft.gale.window.sdl.SdlInputRun || { echo "sdl-x11-input-check: build the test classes first (mvn -o test-compile)" >&2; exit 2; }
OUT=${OUTDIR:-target/sdl-x11-input-check}
[ "$BACKEND" = gl ] && OUT=${OUTDIR:-target/sdl-x11-input-check-gl}
rm -rf "$OUT"
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
# x11-leave sends the window a LeaveNotify, as the X server does when the pointer leaves it (the step of the lost mouse focus)
cc -O1 -o "$OUT/x11-leave" tools/x11-leave.c -lX11 2> "$OUT/x11-leave.log" \
	|| { echo "sdl-x11-input-check: tools/x11-leave.c does not build (the headers of libX11, package libx11; see $OUT/x11-leave.log)" >&2; exit 2; }
gale_classpath gale-gl sdl-x11-input-check
LOG=$OUT/events.log
APP_LOG=$OUT/app.log
: > "$LOG"
STATUS=0
GAME_PID=
XEV_PID=
unset WAYLAND_DISPLAY VK_ICD_FILENAMES VK_ADD_DRIVER_FILES VK_INSTANCE_LAYERS VK_LOADER_LAYERS_ENABLE
unset DISPLAY
# Nothing of the session of the user: SDL under x11 may talk to the session bus (SDL_DBus_ScreensaverInhibit) and, with an input
# method configured, the text steps would go through the daemon of the user. No bus, no input method, the screensaver allowed (so SDL
# does not try to inhibit it), Mesa's software GL (for the GL window of lot S1.4).
unset DBUS_SESSION_BUS_ADDRESS XMODIFIERS GTK_IM_MODULE QT_IM_MODULE SDL_IM_MODULE
export SDL_VIDEO_ALLOW_SCREENSAVER=1
# the session bus is also found at $XDG_RUNTIME_DIR/bus: a runtime directory of its own, empty
mkdir -p "$OUT/xdg" && chmod 700 "$OUT/xdg" && export XDG_RUNTIME_DIR="$(cd "$OUT/xdg" && pwd)"
# An unset address with DISPLAY set lets libdbus autolaunch a dbus-daemon (on this display), which may outlive the run: an address of
# its own, to a socket that does not exist, so that nothing connects and nothing is launched.
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/nobus"
export LIBGL_ALWAYS_SOFTWARE=1
export __GLX_VENDOR_LIBRARY_NAME=mesa GALLIUM_DRIVER=llvmpipe
# SDL may choose EGL: Mesa's vendor file only (the NVIDIA one is installed on some machines)
EGL_VENDOR=${EGL_VENDOR_FILE:-/usr/share/glvnd/egl_vendor.d/50_mesa.json}
[ -f "$EGL_VENDOR" ] || { echo "$(basename "$0" .sh): $EGL_VENDOR is missing (package mesa): without it another EGL vendor (NVIDIA) could load a real GPU" >&2; exit 2; }
export __EGL_VENDOR_LIBRARY_FILENAMES="$EGL_VENDOR"

# The cleanup comes first: whatever is started below is stopped, whatever happens next.
XVFB_PID=
cleanup() {
	trap - EXIT INT TERM HUP
	[ -n "$XEV_PID" ] && kill "$XEV_PID" 2> /dev/null
	if [ -n "$GAME_PID" ]; then
		kill -- "-$GAME_PID" 2> /dev/null
		sleep 1
		kill -9 -- "-$GAME_PID" 2> /dev/null
	fi
	[ -n "$XVFB_PID" ] && kill "$XVFB_PID" 2> /dev/null
}
trap cleanup EXIT
trap 'exit 130' INT TERM HUP

# The virtual X server: it writes the number of its display on the descriptor 3.
DISPLAY_FILE=$OUT/display
Xvfb -displayfd 3 -screen 0 1280x800x24 -ac -noreset -nolisten tcp 3> "$DISPLAY_FILE" 2> "$OUT/xvfb.log" &
XVFB_PID=$!
for _ in $(seq 100); do
	[ -s "$DISPLAY_FILE" ] && break
	sleep 0.1
done
[ -s "$DISPLAY_FILE" ] || { echo "sdl-x11-input-check: Xvfb did not start (see $OUT/xvfb.log)" >&2; exit 2; }
MY_DISPLAY=":$(tr -d '[:space:]' < "$DISPLAY_FILE")"

# The socket of the display is the one of this Xvfb, else nothing is sent (an earlier run once typed into the display of another
# session). A function of its own, called before each step.
own_display() {
	local number=${MY_DISPLAY#:}
	ss -xlp 2> /dev/null | grep -F "/tmp/.X11-unix/X$number " | grep -q "pid=$XVFB_PID," || {
		echo "sdl-x11-input-check: the socket of $MY_DISPLAY does not belong to my Xvfb (pid $XVFB_PID): nothing is sent" >&2
		return 1
	}
	case "$number" in 99 | 101) echo "sdl-x11-input-check: display $MY_DISPLAY is one of the displays this check never touches" >&2; return 1 ;; esac
	return 0
}
own_display || exit 2
export DISPLAY="$MY_DISPLAY"
echo "sdl-x11-input-check: my Xvfb is $MY_DISPLAY (pid $XVFB_PID), its socket is checked"

# xd ARGS : xdotool, on my display only (the display is checked each time), bounded.
xd() {
	own_display || exit 2
	timeout 10 xdotool "$@"
}
xkb() {
	own_display || exit 2
	timeout 10 setxkbmap -display "$MY_DISPLAY" "$@"
}

# The French keyboard of the user, before SDL reads the layout. (setxkbmap -query still says `us` under Xvfb: the keys are right.)
xkb fr
# A second window to take the focus away: xev, far from the window of the game (no timeout: the cleanup kills it, and the late
# focus steps need it as long as the game runs).
xev -display "$MY_DISPLAY" -geometry 150x100+900+500 > "$OUT/xev.log" 2>&1 &
XEV_PID=$!

# The application: lavapipe (or Mesa's llvmpipe for --backend gl), the x11 video driver of SDL, 320x240.
export SDL_VIDEO_DRIVER=x11
export VK_DRIVER_FILES="$LAVAPIPE"
export VK_LOADER_LAYERS_DISABLE='~implicit~'
export LP_NUM_THREADS=${LP_NUM_THREADS:-4}
setsid timeout -k 5 300 "$JAVA_HOME/bin/java" -Xmx256m "${APP_FLAGS[@]}" --enable-native-access=ALL-UNNAMED \
	-cp "$CP" org.atriasoft.gale.window.sdl.SdlInputRun x11 "$LOG" > "$APP_LOG" 2>&1 &
GAME_PID=$!
for _ in $(seq 150); do
	grep -q "^I window " "$LOG" && break
	kill -0 "$GAME_PID" 2> /dev/null || break
	sleep 0.2
done
grep -q "^I window " "$LOG" || { echo "sdl-x11-input-check: the application did not draw its first frame (see $APP_LOG)" >&2; tail -20 "$APP_LOG" >&2; exit 2; }
grep -E "SDL window .* on the video driver" "$APP_LOG" | sed 's/^[^ ]* \[[^]]*\] //'
grep -q "on the video driver 'x11'" "$APP_LOG" || { echo "FAIL not the x11 video driver of SDL"; STATUS=1; }
# The keyboard layout the window API reports (GaleContext.getKeyboardLayout, lot S4W.1): setxkbmap fr above, so AZERTY.
if grep -q "^I keyboard layout AZERTY$" "$LOG"; then
	echo "ok   the keyboard layout the window reports under setxkbmap fr is AZERTY"
else
	echo "FAIL the keyboard layout the window reports under setxkbmap fr: $(grep '^I keyboard layout' "$LOG" || echo none), AZERTY expected"
	STATUS=1
fi
PID_OF_JAVA=$(pgrep -f "^$JAVA_HOME/bin/java .*SdlInputRun x11 $LOG" | tail -1)
WID=$(xd search --onlyvisible --pid "${PID_OF_JAVA:-0}" 2> /dev/null | tail -1)
[ -n "$WID" ] || { echo "sdl-x11-input-check: the window of the application was not found" >&2; exit 2; }
XEV_WID=$(xd search --onlyvisible --pid "$XEV_PID" 2> /dev/null | tail -1)
[ -n "$XEV_WID" ] || XEV_WID=$(xd search --onlyvisible --name Event 2> /dev/null | tail -1)
[ -n "$XEV_WID" ] || { echo "sdl-x11-input-check: the window of xev was not found" >&2; exit 2; }
xd windowmove "$WID" 0 0
sleep 0.3

BARRIERS=0
# barrier : F12 through the focused window, wait for the application to have logged it.
barrier() {
	xd key F12
	BARRIERS=$((BARRIERS + 1))
	for _ in $(seq 100); do
		[ "$(grep -c '^K up F12' "$LOG")" -ge "$BARRIERS" ] && return 0
		sleep 0.1
	done
	echo "FAIL the application logged no F12 (the barrier $BARRIERS)"
	return 1
}

# quiet CMD... : the commands and the barrier, nothing compared (what the window logged before the steps).
quiet() {
	local command
	for command in "$@"; do
		eval "$command"
	done
	barrier || STATUS=1
}

# step NAME EXPECTED CMD... : run the commands (each one an argument, evaluated), then the barrier, then compare.
step() {
	local name=$1 expected=$2
	shift 2
	local start got command
	start=$(wc -l < "$LOG")
	for command in "$@"; do
		eval "$command"
	done
	if ! barrier; then
		STATUS=1
		return
	fi
	got=$(tail -n +"$((start + 1))" "$LOG" | sed '/^K down F12/,$d' | grep -v '^I ')
	tail -n +"$((start + 1))" "$LOG" | sed '/^K down F12/,$d' | grep '^I ' | sed 's/^/     /'
	if [ "$got" = "$expected" ]; then
		echo "ok   $name"
	else
		echo "FAIL $name"
		diff <(echo "$expected") <(echo "$got") | sed 's/^/     /'
		STATUS=1
	fi
}

# The window takes the keyboard focus (no window manager does it).
step "the focus is given to the window" "" "xd windowfocus $WID"
step "the weapon row of an AZERTY keyboard: the characters of the layout, not digits" \
	"K down CHARACTER U+0026 -
K up CHARACTER U+0026 -
K down CHARACTER U+00E9 -
K up CHARACTER U+00E9 -
K down CHARACTER U+0022 -
K up CHARACTER U+0022 -
K down CHARACTER U+0027 -
K up CHARACTER U+0027 -" "xd key 10 key 11 key 12 key 13"
step "the letters of the layout (a on the key of q, w on the key of z)" \
	"K down CHARACTER U+0061 -
K up CHARACTER U+0061 -
K down CHARACTER U+0071 -
K up CHARACTER U+0071 -
K down CHARACTER U+0077 -
K up CHARACTER U+0077 -
K down CHARACTER U+007A -
K up CHARACTER U+007A -" "xd key 24 key 38 key 52 key 25"
step "Shift gives the digits of the row" \
	"K down SHIFT_LEFT - S
K down CHARACTER U+0031 S
K up CHARACTER U+0031 S
K down CHARACTER U+0032 S
K up CHARACTER U+0032 S
K up SHIFT_LEFT - -" "xd keydown Shift_L key 10 key 11 keyup Shift_L"
step "a key released after Shift is released with the character of its press" \
	"K down SHIFT_LEFT - S
K down CHARACTER U+0031 S
K up SHIFT_LEFT - -
K up CHARACTER U+0031 -" "xd keydown Shift_L keydown 10 keyup Shift_L keyup 10"
step "AltGr: the third level of the key, AltGr is ALT_RIGHT" \
	"K down ALT_RIGHT - G
K down CHARACTER U+20AC G
K up CHARACTER U+20AC G
K down CHARACTER U+0040 G
K up CHARACTER U+0040 G
K up ALT_RIGHT - -" "xd keydown 108 key 26 key 19 keyup 108"
step "Ctrl and a letter keep the letter" \
	"K down CTRL_LEFT - C
K down CHARACTER U+0063 C
K up CHARACTER U+0063 C
K up CTRL_LEFT - -" "xd keydown Control_L key 54 keyup Control_L"
step "Enter, Tab, Escape, Backspace, Delete are the characters of AWT" \
	"K down CHARACTER U+000A -
K up CHARACTER U+000A -
K down CHARACTER U+0009 -
K up CHARACTER U+0009 -
K down CHARACTER U+001B -
K up CHARACTER U+001B -
K down CHARACTER U+0008 -
K up CHARACTER U+0008 -
K down CHARACTER U+007F -
K up CHARACTER U+007F -" "xd key Return key Tab key Escape key BackSpace key Delete"
step "arrows, function keys, Home" \
	"K down LEFT - -
K up LEFT - -
K down F2 - -
K up F2 - -
K down START - -
K up START - -" "xd key Left key F2 key Home"
step "the keypad without the Num Lock moves the cursor" \
	"K down END - -
K up END - -
K down UP - -
K up UP - -" "xd key 87 key 80"
step "the Num Lock key, then the keypad types" \
	"K down NUM_LOCK - N
K up NUM_LOCK - N
K down CHARACTER U+0031 N
K up CHARACTER U+0031 N
K down CHARACTER U+002F N
K up CHARACTER U+002F N
K down CHARACTER U+002A N
K up CHARACTER U+002A N
K down CHARACTER U+000A N
K up CHARACTER U+000A N" "xd key Num_Lock key 87 key 106 key 63 key 104"
step "a dead key outside a text field types nothing, the letter after it is itself" \
	"K down CHARACTER U+0065 N
K up CHARACTER U+0065 N" "xd key 34 key 26"
step "the text input starts" "" "xd key F7" "sleep 0.5"
step "in text mode a dead key and a letter give one character, the text of SDL" \
	"K down CHARACTER U+00EA N
K up CHARACTER U+00EA N" "xd key 34 key 26"
step "in text mode the keys of the layout arrive once" \
	"K down CHARACTER U+0026 N
K up CHARACTER U+0026 N
K down CHARACTER U+0061 N
K up CHARACTER U+0061 N" "xd key 10 key 24"
step "in text mode the keypad arrives once (Num Lock on)" \
	"K down CHARACTER U+0031 N
K up CHARACTER U+0031 N
K down CHARACTER U+002F N
K up CHARACTER U+002F N
K down CHARACTER U+000A N
K up CHARACTER U+000A N" "xd key 87 key 106 key 104"
step "in text mode the Num Lock goes off, the keypad keys that move stay named" \
	"K down NUM_LOCK - N
K up NUM_LOCK - -
K down END - -
K up END - -" "xd key Num_Lock key 87"
step "in text mode AltGr and a key give the third level once" \
	"K down ALT_RIGHT - G
K down CHARACTER U+20AC G
K up CHARACTER U+20AC G
K up ALT_RIGHT - -" "xd keydown 108 key 26 keyup 108"
step "in text mode Shift and a key give the shifted character once" \
	"K down SHIFT_LEFT - S
K down CHARACTER U+0031 S
K up CHARACTER U+0031 S
K up SHIFT_LEFT - -" "xd keydown Shift_L key 10 keyup Shift_L"
step "in text mode Ctrl and a letter keep the shortcut" \
	"K down CTRL_LEFT - C
K down CHARACTER U+0063 C
K up CHARACTER U+0063 C
K up CTRL_LEFT - -" "xd keydown Control_L key 54 keyup Control_L"
step "in text mode Meta and a letter: SDL sends the text too, the shortcut is typed once" \
	"K down META_LEFT - M
K down CHARACTER U+0061 M
K up CHARACTER U+0061 M
K up META_LEFT - -" "xd keydown Super_L key 24 keyup Super_L"
step "in text mode Alt and a letter" \
	"K down ALT_LEFT - A
K down CHARACTER U+0061 A
K up CHARACTER U+0061 A
K up ALT_LEFT - -" "xd keydown Alt_L key 24 keyup Alt_L"
step "the text input stops: the keys type again" \
	"K down CHARACTER U+0026 -
K up CHARACTER U+0026 -" "xd key F8" "sleep 0.5" "xd key 10"

# The pointer. The window is at 0,0, 320x240: a position of the window (x, y from the top) is (x, 240 - y) for gale. The pointer
# starts outside the window (what the window did before is not part of any step).
quiet "xd mousemove --window $WID 10 10" "sleep 0.3" "xd mousemove 700 500" "sleep 0.3"
# SDL's enter event carries no position: SdlWindow reads the one SDL keeps for the pointer (SDL_GetMouseState), which is the real
# position of the pointer, never the last one seen before it left (319, 1 here: that one would hover the wrong widget). The enter is
# handled with SDL's state at that moment, so the first move is waited for (the enter then is at the point the pointer entered at).
step "the pointer enters the window (at its real position, which SDL's enter does not carry) and moves" \
	"P enter 0 100.0,160.0 -
P move 0 100.0,160.0 -
P move 0 120.0,150.0 -" "xd mousemove --window $WID 100 80" "sleep 0.3" "xd mousemove --window $WID 120 90"
step "the buttons 1, 2, 3, the wheel 5 away from the user and 4 toward, the side buttons 6 and 7" \
	"P down 1 120.0,150.0 -
P up 1 120.0,150.0 -
P down 2 120.0,150.0 -
P up 2 120.0,150.0 -
P down 3 120.0,150.0 -
P up 3 120.0,150.0 -
P down 5 120.0,150.0 -
P up 5 120.0,150.0 -
P down 4 120.0,150.0 -
P up 4 120.0,150.0 -
P down 4 120.0,150.0 -
P up 4 120.0,150.0 -
P down 6 120.0,150.0 -
P up 6 120.0,150.0 -
P down 7 120.0,150.0 -
P up 7 120.0,150.0 -" "xd click 1 click 2 click 3 click 4 click 5 click 5 click 8 click 9"
step "a drag with the left button: the moves carry the button" \
	"P down 1 120.0,150.0 -
P move 1 130.0,140.0 -
P up 1 130.0,140.0 -" "xd mousedown 1 mousemove --window $WID 130 100 mouseup 1"
step "Ctrl and a click give the modifiers to the pointer" \
	"K down CTRL_LEFT - C
P down 1 130.0,140.0 C
P up 1 130.0,140.0 C
K up CTRL_LEFT - -" "xd keydown Control_L click 1 keyup Control_L"
step "the pointer leaves from where it was last seen, then enters at its real position" \
	"P move 0 319.0,1.0 -
P leave 0 319.0,1.0 -
P enter 0 50.0,190.0 -
P move 0 50.0,190.0 -" "xd mousemove 700 500 mousemove --window $WID 50 50"

# The grab: SDL's relative mouse mode, raw motions. SDL 3.4.20 on X11 (XInput2) sends no recentring motion when the grab starts or
# comes back with the focus (S1.0 saw one after an absolute xdotool move, which is the move of the pointer): the first motion that
# follows is a real one, and SdlInput drops it (its rule since S1.1): (10, 5) below is never seen.
step "the grab starts" "" "xd key F5" "sleep 0.5"
step "relative moves are (-dx, +dy); the first one after the grab is dropped" \
	"P move 0 7.0,-3.0 -
P move 0 0.0,20.0 -" "xd mousemove_relative -- 10 5 mousemove_relative -- -7 -3 mousemove_relative -- 0 20"
step "a click while grabbed is at the last position of the pointer" \
	"P down 1 53.0,168.0 -
P up 1 53.0,168.0 -" "xd click 1"
# When the grab ends SDL puts the pointer back where it believes it is (53, 168 here) and says so by a motion without any move: SdlInput
# does not send it (nobody moved; AWT sends nothing either, and ewol would hover what lies under the pointer: a line of the pause menu of
# dementia, doc/SDL_S1.md section 7, « La pause sous SDL »). The next real move is sent.
step "the grab ends: SDL's warp of the pointer back is not a move, nothing is sent" "" "xd key F6" "sleep 0.5"
step "absolute positions again" "P move 0 60.0,180.0 -" "xd mousemove --window $WID 60 60"
step "the grab taken with the pointer in the corner of the window: the same, no recentring" \
	"P move 0 5.0,235.0 -
P move 0 -2.0,2.0 -" "xd mousemove --window $WID 5 5" "sleep 0.3" "xd key F5" "sleep 0.5" "xd mousemove_relative -- 3 1 mousemove_relative -- 2 2"
step "the grab ends again: nothing is sent" "" "xd key F6" "sleep 0.5"
# The trial of 2026-12-12 (SDL and OpenGL on XWayland, labwc): the aim died when the first input of the grab was a key that walks. Here
# the grab is taken, then a key (z of the AZERTY keyboard) is tapped, then held while the mouse moves, all before any motion: a key arms
# and keeps nothing, the first motion is the one dropped (3, 1), the others are seen. One xdotool call holds the key and moves the mouse,
# well within the delay of the auto-repeat.
step "a key before the first motion of the grab, then held while the mouse moves: the aim moves" \
	"K down CHARACTER U+007A -
K up CHARACTER U+007A -
K down CHARACTER U+007A -
P move 0 -4.0,1.0 -
K up CHARACTER U+007A -
P move 0 -2.0,2.0 -" "xd key F5" "sleep 0.5" "xd key 25" "xd keydown 25 mousemove_relative -- 3 1 mousemove_relative -- 4 1 keyup 25" \
	"xd mousemove_relative -- 2 2"
step "the grab ends after the keys: nothing is sent" "" "xd key F6" "sleep 0.5"
# SDL's x11 driver clears its mouse focus on a LeaveNotify even in relative mode, and its mouse events (motions, buttons) then name no
# window: gale took none of them, the aim and the trigger were dead until the grab was taken again (doc/SDL_S1.md section 7, the trial of
# 2026-12-12: under XWayland the pointer may leave for the compositor). x11-leave sends the window that LeaveNotify (a synthetic event,
# which SDL reads as the server's) while grabbed, once the drop of the grab is used by (1, 1): the motion that follows is taken, SDL is
# given its focus back (its relative mode set again), and the click and the move after it come as before. The click is at the position
# SDL keeps for the pointer, as above: where the release of the grab before left it (19, 12 from the top), and (1, 1) and (4, 2) since.
step "SDL loses its mouse focus while the pointer is grabbed (a LeaveNotify): the aim and the buttons go on" \
	"P move 0 -4.0,2.0 -
P down 1 24.0,225.0 -
P up 1 24.0,225.0 -
P move 0 -3.0,3.0 -" "xd key F5" "sleep 0.5" "xd mousemove_relative -- 1 1" "own_display || exit 2" "\"$OUT/x11-leave\" $WID" \
	"sleep 0.3" "xd mousemove_relative -- 4 2" "sleep 0.3" "xd click 1" "xd mousemove_relative -- 3 3"
step "the grab ends after the lost focus: nothing is sent" "" "xd key F6" "sleep 0.5"

# The focus.
step "a key held when the focus goes is released, what is typed in the other window is not seen" \
	"K down CHARACTER U+0026 -
K up CHARACTER U+0026 -" "xd keydown 10" "xd windowfocus $XEV_WID" "sleep 0.5" "xd keyup 10 key 11" "xd windowfocus $WID" "sleep 0.3"
step "the pointer over the window without its focus still moves (the hover goes on)" \
	"P move 0 70.0,170.0 -
P move 0 80.0,160.0 -" "xd windowfocus $XEV_WID" "xd mousemove --window $WID 70 70 mousemove --window $WID 80 80" "xd windowfocus $WID" "sleep 0.3"
# Grabbed and unfocused: SDL gives the window no motion at all (none reaches SdlInput, which would ignore it); the refocus brings no
# recentring either: its first motion is dropped by the rule of the return of the focus while grabbed, and for that rule to be the one
# that acts, the grab's own drop is used up before the focus goes (the first move (1, 1) is the grab's, the second (2, 1) is seen).
# The end of the grab sends nothing: SDL's warp of the pointer back, to where the moves left it (80 + 1 + 2 + 30 + 5 + 4 + 3 = 125 across,
# 80 + 1 + 1 + 30 + 5 + 2 + 1 = 120 down; SdlInput's DEBUG line says it), is not a move.
step "grabbed, the window loses the focus: no aim moves, the first one after the focus back is dropped" \
	"P move 0 -2.0,1.0 -
P move 0 -3.0,1.0 -" "xd key F5" "sleep 0.5" "xd mousemove_relative -- 1 1 mousemove_relative -- 2 1" "xd windowfocus $XEV_WID" "sleep 0.3" \
	"xd mousemove_relative -- 30 30 mousemove_relative -- 5 5" "xd windowfocus $WID" "sleep 0.5" "xd mousemove_relative -- 4 2 mousemove_relative -- 3 1" \
	"xd key F6" "sleep 0.5"

# The right Alt: what SDL calls it under other layouts (its modifiers when the key goes down), and the character it gives. SdlInput reads
# RALT and MODE (AltGr) as the right Alt of gale, and only MODE applies the third level of the key.
for VARIANT in "us|0x200|U+0065" "us -variant intl|0x4000|U+00E9" "fr|0x4000|U+20AC"; do
	LAYOUT=${VARIANT%%|*}
	REST=${VARIANT#*|}
	RAW=${REST%%|*}
	CHAR=${REST#*|}
	# shellcheck disable=SC2086
	xkb $LAYOUT
	sleep 0.5
	step "the right Alt under the layout $LAYOUT is ALT_RIGHT, and gives $CHAR with the key e" \
		"K down ALT_RIGHT - G
K down CHARACTER $CHAR G
K up CHARACTER $CHAR G
K up ALT_RIGHT - -" "xd keydown 108 key 26 keyup 108"
	GOT_RAW=$(grep '^I raw modifiers' "$LOG" | tail -1 | sed 's/.*: //')
	if [ "$GOT_RAW" = "$RAW" ]; then
		echo "ok   SDL's modifiers with the right Alt down under $LAYOUT: $GOT_RAW ($([ "$RAW" = 0x200 ] && echo RALT || echo MODE))"
	else
		echo "FAIL SDL's modifiers with the right Alt down under $LAYOUT: $GOT_RAW, $RAW expected"
		STATUS=1
	fi
done
# The application stops on F11 and says so; nothing was warned on the way.
xd key F11
for _ in $(seq 50); do
	kill -0 "$GAME_PID" 2> /dev/null || break
	sleep 0.2
done
grep '^I input latency' "$LOG" | sed 's/^/     /'
if grep -q "^sdl-input-run: PASS" "$APP_LOG"; then
	echo "ok   the application ended by itself"
else
	echo "FAIL the application did not end with PASS (see $APP_LOG)"
	STATUS=1
fi
if grep -E " (WARN|ERROR) |Exception" "$APP_LOG" | grep -vF "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'" | grep -q .; then
	echo "FAIL the application logged a warning or an error:"
	grep -E " (WARN|ERROR) |Exception" "$APP_LOG" | head -5
	STATUS=1
fi
# The loop of the window under the x11 driver (lot S1.3): the wake-up reaches SDL's wait on the X connection (a client message), not the
# polling of the offscreen driver; no key is sent, the application only needs the display of this Xvfb (checked again).
own_display || exit 2
setsid timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx256m "${APP_FLAGS[@]}" --enable-native-access=ALL-UNNAMED \
	-cp "$CP" org.atriasoft.gale.window.sdl.SdlPaceRun relaxed > "$OUT/pace.log" 2>&1 &
GAME_PID=$!
wait "$GAME_PID"
PACE_STATUS=$?
GAME_PID=
grep -E "^(ok|FAIL|     |sdl-pace-run)" "$OUT/pace.log" | sed 's/^     /     x11: /'
if [ "$PACE_STATUS" -ne 0 ] || ! grep -q "on the video driver 'x11'" "$OUT/pace.log"; then
	echo "FAIL SdlPaceRun under the x11 driver: exit status $PACE_STATUS (see $OUT/pace.log)"
	STATUS=1
fi
# What the window gives besides the inputs (lot S5.1): every cursor shape shown to SDL's x11 driver, which makes the real cursors of the
# server (the core cursors of the X font, or the theme); SdlParityRun asks SDL which one is shown. Same Xvfb, checked again.
own_display || exit 2
# The clipboard needs another program on the display: tools/sdl-clipboard.c reads and sets it through SDL3, as any application does.
CLIP_FLAG=()
if cc -O1 -o "$OUT/sdl-clipboard" tools/sdl-clipboard.c -lSDL3 2> "$OUT/sdl-clipboard.log"; then
	CLIP_FLAG=("-Dparity.clipboard=$OUT/sdl-clipboard")
else
	echo "skip the clipboard with another program (tools/sdl-clipboard.c does not build: the headers and libSDL3, see $OUT/sdl-clipboard.log)"
fi
# ... and a client that is not SDL to own the clipboard of copy and paste (Tk; SDL against SDL does not always see the change of owner)
if python3 -I -c "import tkinter" 2> /dev/null; then
	CLIP_FLAG+=("-Dparity.clipboardOwner=$PWD/tools/x11-clipboard-owner.py")
else
	echo "skip the clipboard owned by a Tk program (python3 with tkinter is missing): an SDL helper owns it, and the paste may not be seen"
fi
echo "=== what the window gives besides the inputs (SdlParityRun under the x11 driver)"
setsid timeout -k 5 120 "$JAVA_HOME/bin/java" -Xmx256m "${APP_FLAGS[@]}" "${CLIP_FLAG[@]}" --enable-native-access=ALL-UNNAMED \
	-cp "$CP" org.atriasoft.gale.window.sdl.SdlParityRun x11 > "$OUT/parity.log" 2>&1 &
GAME_PID=$!
wait "$GAME_PID"
PARITY_STATUS=$?
GAME_PID=
grep -E "^(ok|skip|FAIL|     |sdl-parity-run)" "$OUT/parity.log"
if [ "$PARITY_STATUS" -ne 0 ] || ! grep -q "on the video driver 'x11'" "$OUT/parity.log"; then
	echo "FAIL SdlParityRun under the x11 driver: exit status $PARITY_STATUS (see $OUT/parity.log)"
	STATUS=1
fi
[ "$STATUS" -eq 0 ] && echo "sdl-x11-input-check: all passed"
exit "$STATUS"
