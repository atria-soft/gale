## Application Lifecycle

`GaleApplication` provides these lifecycle callbacks (all receive `GaleContext context`):

| Callback | When |
|----------|------|
| `onCreate` | Application creation - initialize resources here |
| `onStart` | Application is starting |
| `onResume` | Application is becoming active |
| `onPause` | Application is being paused |
| `onStop` | Application is stopping |
| `onDestroy` | Application is being destroyed - clean up resources here |
| `onKillDemand` | System requested application exit |

### Starting the application

`Gale.run(application, args)` opens the window and the render backend that `-Dgale.window` and `-Dgale.backend` choose
(Vulkan in the SDL3 window by default, OpenGL in the same window as its fallback; the AWT window was removed by S5.6, `-Dgale.window=awt` is refused with a message that names SDL3; `-Dgale.backend=null` runs without a screen in a headless window; `-Dgale.backend=vulkan` in the
SDL3 window): see `RUNTIME.md#startup-the-window-and-the-render-backend`. Size, position, monitor and vertical sync set on the
application before `Gale.run` are those of the window when it opens (the SDL window opens hidden, is placed, centred on the monitor asked or the primary one when no position is given, then shown; `monitors()` lists SDL's displays, the primary one first; `setMonitor(i)` centres the window on one). `GaleApplication.setScreenSaverAllowed(boolean)` (and, from a `main` that holds no application, `Gale.setScreenSaverAllowed`) says whether the screen saver may start while the window is open: true by default; only the SDL window acts on it, because SDL stops the screen saver unless told (a game says false). `onCreate` may run before the render device exists (a window makes
it when its surface is there): objects of the device are made from the first `onDraw` on (`context.getRenderDevice()`).

### Closing the application

Closing the window calls `onKillDemand` on the GUI thread; its default answer is `exit(0)`
(`GaleContext.stop(code)`). At its next loop the window stops the periodic thread, calls
`onPause`, `onStop` and `onDestroy` **on the GUI thread with the OpenGL context current**
(release your resources there: the device cleans up what is released as it closes, right after),
closes the render device and the resource manager, then `Gale.run` returns the exit code, from the SDL3 window as from the headless one (the AWT window,
removed by S5.6, ended the process itself with `System.exit`: a `main` that ignores the code ends when its non-daemon threads stop, `tools/exit-check.sh`). Override
`onKillDemand` to ask a confirmation; call `exit(code)` to end the application from code
(never `System.exit`, which skips `onDestroy`).

### Rendering Callbacks

| Callback | When |
|----------|------|
| `onDraw(context)` | Frame rendering requested |
| `onRegenerateDisplay(context)` | Display needs regeneration |
| `onResize(context, size)` | Window resized (receives `Vector2f size`) |

### Input Event Callbacks

| Callback | Parameters |
|----------|------------|
| `onKeyboard(special, type, value, state)` | `KeySpecial`, `KeyKeyboard`, `Character`, `KeyStatus` |
| `onPointer(special, type, pointerID, pos, state)` | `KeySpecial`, `KeyType`, `int`, `Vector2f`, `KeyStatus` |
| `onClipboardEvent(clipboardID)` | Clipboard event: `ClipBoard.request(id)` tells the application (on its queue) that `ClipBoard.get(id)` can be read (the system is read once, by that `get`). `ClipBoard.set/get` keep the last text of each of the ten internal buffers and of the two external ones (`CLIPBOARD_STD`, `CLIPBOARD_SELECTION`) in the process; the SDL window (lot S5.1) installs the clipboard of the system (`ClipboardBackend`, text only: `SDL_SetClipboardText`/`SDL_GetClipboardText` and `SDL_SetPrimarySelectionText`/`SDL_GetPrimarySelectionText`) while it is open, so the two external buffers go to and come from other programs; on a thread other than the window's, SDL is not called for a read (one `WARN`, the process value answers) and a write is queued, then given to SDL by the window's loop before its next read. `get` reads the system each time; when the system answers that it holds no text (another program copied an image, the owner of the selection quit) `get` gives `null`, never the stale text of the process; it falls back to the process text only when the system could not be asked (another thread) or refused the text (a video driver without a primary selection). `SDL_EVENT_CLIPBOARD_UPDATE` from another program drops the process copy of `CLIPBOARD_STD`. A window without a system clipboard (headless) installs nothing: the buffers stay in the process |
| `onExternalDrag(status, pos, data)` | `DragStatus` (`ENTER`, `OVER`, `LEAVE`, `DROP`), `Vector2f`, `DropData` |

**Drops from other programs.** Files or a text dragged from another program (a file manager, a browser) reach
`onExternalDrag` on the GUI thread, the position with its origin at the bottom-left of the window. While the drag
moves (`ENTER`, `OVER`) the data says only its kind (`DropData.SOME_FILES`, `DropData.SOME_TEXT`, empty content: the
former AWT window gave the content at the drop only); `DROP` carries it (`DropData.files()`, a `List<Path>`, or `DropData.text()`).
The application answers for where the pointer is with `GaleContext.acceptExternalDrop(boolean)` (taken by default,
reset at each `ENTER`): the window shows the copy or the refused cursor, and a refused drop never comes as `DROP`
(a `LEAVE` instead). The AWT window (removed by S5.6) read the Java file list, X11's `text/uri-list` (`UriList.parse`, `file:` URIs
only) and plain text. The SDL window (lot S5.1, `SdlDrop`, `SDL_EVENT_DROP_*`) cannot tell the kind of a drag while it moves
(SDL says it at the drop only): `ENTER` and `OVER` carry `DropData.SOME_DATA` (kind `UNKNOWN`, which ewol's `DragManager` takes
for no payload: no target lights up), and `DROP` carries the files (one SDL event each) or the text (SDL cuts it at every line
break: the lines are joined by `\n` and the empty ones are lost); a uri-list that names nothing local ends as a `LEAVE`.
`acceptExternalDrop` has no effect under SDL (no function answers the source; a drop the application refuses does nothing).
`HeadlessWindow.simulateDrag(status, pos, data)` plays the part of the
window system in a test and `isDropAccepted()` reads the last answer (`HeadlessDropTest`). Dragging out of the
application to another program is not done.

### Platform: pick a color anywhere on the screen (lot U18)

`GaleContext.pickScreenColor(Consumer<ColorPickResult>)` starts an eyedropper over the whole screen, not only the
application. It never blocks and may be called from any thread; the callback runs once, on the application queue (like
the input events), with a `ColorPickResult`: `status()` is `PICKED` (`color()` is the opaque color), `CANCELLED` (the
user pressed Escape or closed the picker of the system, or the application called `cancel()` on the returned
`ColorPickHandle`), `UNSUPPORTED` (no way to pick here) or `FAILED` (`message()` says what went wrong). A pick under
way is given up with `ColorPickHandle.cancel()` (any thread, more than once). `GaleContext.isScreenPickSupported()` is
cheap and says whether to offer the feature at all (an eyedropper button is hidden when it is false); a `true` is not a
promise, the pick can still end `UNSUPPORTED`.

The SDL window picks through one way (`window.pick.ChainedScreenPicker`, a chain of one since S5.6: an `UNSUPPORTED` would hand over to the next
way, any other result ends the pick, so a user who closed the first picker is not shown a second one):

1. **The freedesktop portal**, `org.freedesktop.portal.Screenshot.PickColor` (`PortalScreenPicker`): the desktop shows
   its own picker; the only way under Wayland. gale keeps a D-Bus connection of its own (`DBusPortalBus`, on
   **dbus-java** 5.2.2, `dbus-java-core` and `dbus-java-transport-native-unixsocket`: pure JDK unix sockets, no JNI,
   logs through slf4j, a plain classpath dependency, gale has no `module-info`) because the connection that asks must
   stay open until the `Response` signal: the portal closes the requests of a caller that disconnects, and the signal
   goes to the caller alone, so `gdbus call` (which exits at the reply) or a `gdbus monitor` cannot do it. Closing the
   connection is how a cancel ends the request. The order is the documented one: the listening for
   `org.freedesktop.portal.Request.Response` on the path of the request (known beforehand from the `handle_token`: the
   unique name without its colon, dots as underscores) is set (`AddMatch`) before `PickColor` is called, with the
   unique name of the portal's owner as sender, and a signal from any other sender is ignored. The picker talks to the
   bus through the `PortalBus` interface, so `PortalScreenPickerTest` uses a fake one. The bus address is
   `DBUS_SESSION_BUS_ADDRESS` (the library reads path and abstract sockets), else `$XDG_RUNTIME_DIR/bus`. No answer
   within 300 s (`-Dgale.pick.timeoutSeconds=N`) counts as a cancel. Everything that goes wrong before the portal has
   given a request is `UNSUPPORTED`, so the pick ends `UNSUPPORTED`: no session bus, no portal (the bus tries
   to start it), no `PickColor`, an error reply (`Spawn.*`, `ServiceUnknown`, `NoReply`...), no reply in 20 s.
   `-Dgale.pick.portal=false` skips this way.
There is no second way since S5.6 (decision Q-S5-1): the `Robot` one (`AwtScreenPicker`: the screens captured, one always-on-top window per screen with a
cross cursor and a magnifier) went with the AWT window, so a machine without the portal has no eyedropper (`isScreenPickSupported()` is false, ewol hides it).
There is no way "inside the application window only" either: the OpenGL surface cannot be read back without a frame capture.

`HeadlessWindow` plays the platform in a test: `simulatePickSupport(true)` (not supported by default, so the tests that
do not look at a picker are not shown one), then `simulatePick(Color)`, `simulatePickCancel()` or
`simulatePickFailure(String)` answer the pick under way (`isPickPending()`); tests `HeadlessPickTest`,
`PortalScreenPickerTest` (against a fake `PortalBus`), `DBusPortalBusTest` (the real library on a private `dbus-daemon`
with a fake portal, skipped without the daemon), `ChainedScreenPickerTest`. A context that is not a `WindowContext` overrides `isScreenPickSupportedImpl` and
`pickScreenColorImpl`; the default is unsupported. The SDL window (lot S5.1, decision Q-S5-1) picks through the portal alone (a `ChainedScreenPicker` of one `PortalScreenPicker`, no
SDL call, any thread; no capture of the screen by this process, so no `Robot` and no X11 capture): `canPickScreenColor` is true when a
session bus is reachable at first sight (the portal's `Screenshot.PickColor` is known by the call only, which may still end
`UNSUPPORTED`), false otherwise, and ewol then hides the eye of its color dialog. `-Dgale.pick.portal=false` means no eyedropper.
`SdlWindowPickTest` (a fake picker), and `tools/sdl-input-check.sh` (no bus: not offered; a private `dbus-daemon` without a portal:
offered, then unsupported).

### Window Management Methods

| Method | Description |
|--------|-------------|
| `setSize(Vector2f)` | Set window size |
| `getSize()` | Get current window size |
| `setTitle(String)` | Set window title |
| `setIcon(Uri)` | Set the window icon (SVG or PNG, drawn at 16-256 px); before `Gale.run` also `Gale.setIcon(Uri)` and `Gale.setApplicationName(String)` (X11 `WM_CLASS`, Wayland app id: `SDL_HINT_APP_ID`, no JVM option): doc/RUNTIME.md, "Icon and class of the window" |
| `setVsync(boolean)`, `isVsync()` | Wait for the vertical blank at each frame or not: off by default, changed at run time (swap interval under OpenGL, present mode under Vulkan); `-Dgale.vsync=true\|false` forces it |
| `setPreferredWindow(String)`, `getPreferredWindow()`; `Gale.setPreferredWindow(String)` | The window the application prefers (`sdl` for a game), before `Gale.run` (the static one is for a `main` without an application yet, ewol's `Ewol.run` making its own); `-Dgale.window` overrides it; when it cannot open here (SDL3 absent, no display), or passes that check and then fails to open (`SDL_CreateWindow`, no OpenGL 4.5 context), the default window of the API is taken with one `WARN`; set after `Gale.run` chose the window it is ignored, with a `WARN` (doc/RUNTIME.md, "Choice and fallback"). The editors ask nothing: the SDL3 window, the default of every API (`setPreferredWindow("awt")` is an unknown name since S5.6: one `WARN`) |
| `getAspectRatio()` | Get width/height ratio |
| `setCursor(Cursor)`, `getCursor()` | Change the cursor of the window (recorded at once, applied on the GUI thread). No custom image cursor with a hotspot. The SDL window (lot S5.1) maps the 30 values to the 20 system cursors of SDL (`SdlCursors`, total `switch`), the same glyphs drawn for the seven that have none (`CursorImages`) and a hidden cursor for `none`; while the pointer is grabbed (relative mouse) the shape is kept and put back at the release. Headless has no cursor (it records it: `HeadlessWindow.cursor()`) |
| `markDrawingIsNeeded()` | Request next frame redraw |
| `exit()` | Exit the application |

## Platform services (lot S2)

`Gale.platform()` (or `GaleContext.getPlatform()`) gives the services of the platform the game runs on, package
`org.atriasoft.gale.platform`, Java only, no type of any store. Without a module that brings one it is the null platform, which
opens nothing and never fails (the model of a silent sound output). Design and facts: `doc/PLATFORM_S2.md`; choice, fallback and
properties: `doc/RUNTIME.md`, "The platform".

```java
final Platform platform = Gale.platform();               // never null, never throws; the null platform until Gale.run opened one
platform.unlockAchievement("FIRST_BLOOD");               // idempotent, queued, applied on the loop thread at the next turn
final Platform.Subscription s = platform.onOverlay(open -> { /* loop thread, before the frame */ });
```

| Method | Meaning |
|---|---|
| `name()`, `user()`, `formFactor()` | `null`/`steam`/... for the log; a `PlatformUser` (display name, `Locale`) and a `FormFactor` (`DESKTOP`, `HANDHELD`), snapshots taken at the opening |
| `unlockAchievement(id)`, `isAchievementUnlocked(id)` | the write comes from any thread and is queued; the read is a snapshot refreshed by the loop |
| `overlayActive()`, `onOverlay(listener)` | the overlay of the platform is open; the listener is called on the loop thread, before `onRegenerateDisplay`, once for each change |

The rules: nothing throws, nothing blocks, **one thread calls the native library** (the loop's), the platform opens before the window and
closes after `onDestroy`, an overlay that is open makes gale draw each turn. A game must never let the platform influence its
simulation (doc/PLATFORM_S2.md section 4). `RecordingPlatform` (installed with `Platforms.install`) is the platform of the tests.

## Diagnostics

The journal says why an application crashes or lags without anything to call (doc/RUNTIME.md, "Diagnostics"): `Gale.run` logs
the `System:` and `Power:` lines, each render device its `Session:`, `Render:` and `Advice:` lines, the loop its `Perf:` and
`Hitch:` lines. What an application may add (`org.atriasoft.gale.diag`):

```java
Diagnostics.setBackendHint("--backend=gl");            // how its user picks OpenGL, in the advice
Diagnostics.perf().setActivity("match", true);         // the Perf: lines at INFO while it matters
Diagnostics.perf().setActivity("menu", false);         // at DEBUG again
final SessionMarker marker = SessionMarker.start(logs, "name", version);  // deleted at a clean end
Diagnostics.onRender(marker::render);                  // the backend, device and driver in it
LastSession.check(logs);                               // Crash: lines for the last session that did not end cleanly
Diagnostics.summary();                                 // System:, Power:, Session:, Render: lines for a crash report
```

## Input System

### KeyKeyboard (keyboard keys)

Tab is a `CHARACTER` (`'\t'`, Shift or Control in `KeySpecial`): the window gives them as any other key (the AWT window had to turn off the focus traversal of AWT, which consumed them; SDL has none).

Common values: `CHARACTER`, `LEFT`, `RIGHT`, `UP`, `DOWN`, `PAGE_UP`, `PAGE_DOWN`, `START`, `END`, `INSERT`, `F1`-`F12`, `SHIFT_LEFT`, `SHIFT_RIGHT`, `CTRL_LEFT`, `CTRL_RIGHT`, `ALT_LEFT`, `ALT_RIGHT`, `META_LEFT`, `META_RIGHT`, `CAP_LOCK`, `NUM_LOCK`, `BACK`, `HOME`, `MENU`

### KeyStatus (event states)

| Status | Description |
|--------|-------------|
| `down` | Key/button pressed |
| `downRepeat` | Auto-repeat of a held key (never a release) |
| `up` | Key/button released |
| `upRepeat` | Deprecated, never sent |
| `pressSingle` | Single click/press |
| `pressDouble` | Double click/press |
| `pressTriple` | Triple click/press |
| `move` | Pointer moved |
| `enter` | Pointer entered widget |
| `leave` | Pointer left widget |
| `abort` | Event transferred away from widget |
| `transfer` | Event received by transfer |

A held key gives one `down`, a `downRepeat` for each auto-repeat of the system, then exactly one `up` at its real release, in
every window (since 2026-12-06). The SDL window sends SDL's `repeat` presses as `downRepeat` (the AWT window, removed by S5.6, held back the release of the X11 auto-repeat pair
until the press that follows it: `KeyRepeats`).

### KeyType (input device)

Values: `mouse`, `finger`, `stylet`

### KeySpecial (modifier state)

Tracks modifier keys state. Convenience methods: `getShift()`, `getCtrl()`, `getAlt()`, `getMeta()`, `getAltGr()`, `getCapsLock()`, `getNumLock()`, `getInsert()`.

### Gamepads (lot G1, `org.atriasoft.gale.gamepad`)

- `Gamepad(int id, int slot, String name)`: `id` from 1, never reused (a pad plugged back gets a new one); `slot` the smallest free one from 0, taken over by the next pad plugged (player 1, 2...).
- Callbacks of `GaleApplication`, on the GUI thread and through the same queue as the keyboard: `onGamepadAdded(Gamepad)`, `onGamepadRemoved(Gamepad)`, `onGamepadButton(Gamepad, GamepadButton, boolean down)`, `onGamepadAxis(Gamepad, GamepadAxis, float value)`. `GamepadButton` holds SDL's 15 standard buttons (`SOUTH`, `EAST`, ..., `DPAD_RIGHT`); a stick axis is in [-1, 1] (-1 up and left, as SDL), a trigger in [0, 1]. An unchanged value is not sent again; an unplugged pad first releases its buttons and brings its axes back to 0.
- Polling: `GaleContext.getGamepads()` (sorted by slot), `getGamepadState(id)` (an immutable snapshot, readable from any thread; `isDown(button)`, `axis(axis)`).
- No dead zone is applied. `StickButtons.read(x, y, press, release, previous)` reads a stick as four directions with a threshold and a hysteresis (menus); it requires `0 <= release < press <= 1`.
- SDL sends the gamepad events only while the window has the focus. So when the window loses the focus, the context releases every held button and brings every non-zero axis back to 0, through the ordinary events and in the order of an unplug (pads by slot, buttons then axes); the pads stay plugged. SDL does not resend the current state when the focus comes back.
- `-Dgale.gamepad=false` skips the gamepad subsystem of the SDL window entirely (one `INFO` line, no pad). An axis value equal to the last one sent for that pad is dropped before it reaches the application thread.
- The headless window simulates pads and focus for tests: `plugGamepad`, `unplugGamepad`, `simulateGamepadButton`, `simulateGamepadAxis`, `simulateFocus`.
- Known limit: a second SDL window in the same process does not see the pads already plugged (doc/PLATFORM_S2.md section 2.9).
- Not covered: rumble, sensors, touchpads, paddles, remapping, the pad type for glyphs (doc/PLATFORM_S2.md section 2.9).

## Render API

What new code draws with: `org.atriasoft.gale.render` (design, rules, status of each lot: `doc/RENDER_API.md`; R2 is done, the
callers move to it in R4). It is the model of Vulkan in Java, with OpenGL (`render.gl`) and a null backend (`render.nil`) behind it;
no LWJGL type is in it (nor anywhere in gale since S5.8).

- **Device**: `context.getRenderDevice()` is a `RenderDevice`, which makes buffers, textures, samplers, programs (`loadProgram`),
  immutable pipelines (cached by their description), resource sets, and uploads. It is required: below OpenGL 4.5 (or 32 combined
  texture units) the application logs the reason and stops at startup. It is made each time the surface gets a context, before the
  first `updateContext`, so `onCreate` may run without it: make your objects from the first `onDraw`.
- **Frames**: `context.getFrame()` is the `Frame` gale opens for each frame it draws (null outside `onDraw`): begun before the
  resources update, closed after `onDraw`, the capture and the flush. Two frames are in
  flight (a fence per frame; a GPU that does not finish one in 10 s is a `DeviceLostException`, which stops the application). A
  frame gives the encoder (`frame.encoder()`: passes, copies, blits, read-back), the transient ring (`transientVertices`,
  `transientIndices`, `transientUniforms`) and the window as a target (`frame.window()`).
- **Passes**: `beginPass(RenderPassDesc)` returns a `RenderPassEncoder` (pipeline, viewport, scissor, resource sets, push constants,
  draws). One pass at a time. A pass opened with an interrupt
  callback (`RenderPassDesc.onInterrupt`, the *interruptible pass*, lot R4.2b) is ended by itself when a pass, a copy, a blit, a mip
  chain, a readback, an upload that follows a copy of the same bytes or texels, or a debug group (`pushDebugGroup` /
  `popDebugGroup`, which stay outside the passes: a pass interrupted inside a group would split it, so the group wraps the passes
  that follow) is asked while it is open: the backend closes it as `close()` does (store, resolve), the callback tells its
  owner it is suspended, its encoder is closed; the owner reopens its work with a new pass that loads (`LoadOp.LOAD`). The callback
  only notes the interruption: a `beginPass` from inside it throws. When the close and the callback both throw, the first exception
  is thrown and the second is attached to it as suppressed. The other
  passes keep the rule (no nesting, no copy inside); a pass left open at the end of the frame is still a bug. Misuse throws
  `IllegalStateException` / `IllegalArgumentException` / `RenderException` from checks shared by every backend.
- **Deferred destruction**: `device.destroyLater(object)` gives an object back; the device deletes it once the frames in flight that
  may still use it are over (two frames later). `device.deferDestruction(Runnable)` does the same for raw names. A frame gale skips
  (nothing to redraw) advances nothing. The resources of gale use both (`doc/RESOURCES.md`).
- **Shaders**: a `#version 450` shader is native (sets 0 and 1 as bindings, set 2 as the per-draw block, push constants); gale
  builds it into SPIR-V, a reflection and the GLSL of the GL backend (`gale/CLAUDE.md`, "Native shaders"; conventions in
  `RUNTIME.md#glsl-shader-conventions`). Any other shader is legacy: OpenGL compiles its source as before, and a pipeline may use it.
- **Backends**: `gl` (`GlDevice`), `vulkan` (`render.vk.VkRenderDevice`, FFM, lot R6: see "Vulkan" below) and `null` (`NullDevice`:
  draws nothing, counts passes and draws, reads the reflection of native programs, so an application runs in `mvn test` with
  `-Dgale.backend=null`). The window is apart (`-Dgale.window`): see `RUNTIME.md`.
- **No facade any more** (lot R4.6h): the static `OpenGL` class (`backend3d`), its bridge `render.gl.GlInterop`, `FacadeMode` and
  the hand-back of its state are deleted; the render API is the only way to draw, on every backend. The legacy resources that held
  raw OpenGL names (`ResourceProgram`, `ResourceShader`, `ResourceTexture`, `ResourceVirtualBufferObject`,
  `ResourceColored3DObject`, `VertexArray`) are deleted with it. `FacadeBanTest` in each module fails when one of these names comes back.

### Vulkan: what lot R6 added to the API

Properties, environment, choice and fallback: `doc/RUNTIME.md`. The API is the same on every backend; these are the entries the
Vulkan backend needed.

| Where | Entry | Meaning |
|---|---|---|
| `render.RenderSettings` | `static void setPipelineCacheDirectory(Path)`, `static Path pipelineCacheDirectory()` | the folder of the pipeline cache on disk, set before `Gale.run` (null: the platform's); OpenGL and null ignore it; `-Dgale.vk.pipelineCache` wins over it |
| `Gale` | `static void setPipelineCacheDirectory(Path)` | the same, from the entry point of the application |
| `GaleApplication` | `void setVsync(boolean)`, `boolean isVsync()` | wait for the vertical blank or not (above); off by default |
| `render.DeviceCapabilities` | `sampleCounts()`, `boolean supportsSamples(int)`, `int closestSupportedSamples(int)` | the sample counts of a target (1 and the powers of two the device has); the closest is the largest supported count at most the one asked (1 below 1) |
| | `blendableFormats()`, `boolean supportsBlend(TextureFormat)` | the colour formats a blending pipeline may draw into (Vulkan: `COLOR_ATTACHMENT_BLEND`; a subset of `colorTargetFormats`) |
| | `blitSourceFormats()`, `blitTargetFormats()`, `linearFilterFormats()`, `boolean supportsBlit(from, to, Filter)`, `boolean supportsMipmaps(TextureFormat)` | what a blit reads, writes and reads with `LINEAR`; a mip chain is made of linear blits of a format that blits to itself (never a depth format). GL and null say yes to every format |
| `render.RenderDevice` | `default void flushCaptures()` | delivers the window captures still pending (`Frame.captureWindow`): Vulkan delivers late, once the GPU ran the frame; gale calls it before `onDestroy`. Render thread, outside a frame; nothing to do on GL and null |
| `render.RenderBackendProvider` | `default String unavailable()` | why the backend cannot run here (a probe made before any window; null: it can). Vulkan: no loader, no 1.3 device, a missing feature |
| `render.RenderDevice` | `default void prepare(Pipeline, render.PassFormats)` | asks for what the first draw of the pipeline in a pass of these formats would make (Vulkan: its `VkPipeline`, compiled by another thread; GL and null: nothing). A hint: never needed, the draw is the same without it. Render thread, in or out of a frame; `doc/RUNTIME.md` "Pipelines made ahead" |
| `render.PassFormats` | `record PassFormats(List<TextureFormat> colors, TextureFormat depth, int samples)`, `of(RenderPassDesc)`, `of(RenderTargetDesc)`, `of(WindowTarget)` | what of a pass a pipeline is made for |
| `Gale` | `static void prepare()` | begins on other threads what `Gale.run` needs and depends on nothing (the native functions of the backend); as early as possible in the `main`, optional |
| `render.RenderBackendProvider` | `default void prepare()` | the same for one backend; does nothing by default |
| `platform.CacheDirectory` | `static Path of(String... under)`, `static String of(String os, Function<String, String> environment, String home, String... under)` | a folder under the cache folder of the system (null: none), for the caches of the libraries |
| `window.WindowBackendProvider` | `default String unavailable(RenderApi)` | why the window cannot open for that API (the `sdl` window probes SDL3 and its video); null by default |

Rules the backends share and check (`FrameRules`, the same messages on GL, null and Vulkan): a blit refuses a format that does not
blit, a `LINEAR` filter on a format that cannot (use `NEAREST`) and rectangles that overlap in one level and layer; the window is
neither the source nor the target of a copy and only the **target of a blit with 1 sample** (Vulkan cannot blit into a
multisample image, GL only at the same size: use a full-window pass or `-Dgale.vk.windowSamples=1`); a texture whose sample count the
device lacks is refused; a pipeline that blends into a format that does not blend is refused (`supportsBlend`).

## Frame capture (reference images)

```java
// From any thread: the next frame drawn is written to a PNG (or handed to a consumer on the render thread).
FrameCapture.request(Path.of("/tmp/frame.png"));
FrameCapture.request(image -> ...);
```

`org.atriasoft.gale.render.FrameCapture`. `GaleContext` calls `FrameCapture.processPending(Frame)` after the flush of a drawn frame,
before the frame closes and the buffers are swapped: the capture is `Frame.captureWindow` of the render device (top-down rows), so
it works the same on the null device (a black image); without a request nothing is read. `FrameCapture.toImage(...)` is the pure
conversion to ARGB, tested without a context. Used by the reference images of the renderer migration (`doc/RENDER_BACKENDS.md`,
lot R0).

## Thread safety

The render thread is the one that runs `onDraw`; the resources of gale (`ResourceManager`) know it
(`enterRenderThread` / `leaveRenderThread` / `isOnRenderThread`) and make the objects of the device at once on it, or through
`device.upload` when they are made elsewhere. There is no context to lock: the device is the context.
