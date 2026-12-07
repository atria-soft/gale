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
(AWT and OpenGL by default; `-Dgale.backend=null` runs without a screen in a headless window; `-Dgale.backend=vulkan` in the
SDL3 window): see `RUNTIME.md#startup-the-window-and-the-render-backend`. Size, position, monitor and vertical sync set on the
application before `Gale.run` are those of the window when it opens. `onCreate` may run before the render device exists (the AWT window makes
it at its first paint): objects of the device are made from the first `onDraw` on (`context.getRenderDevice()`).

### Closing the application

Closing the window calls `onKillDemand` on the GUI thread; its default answer is `exit(0)`
(`GaleContext.stop(code)`). At its next loop the window stops the periodic thread, calls
`onPause`, `onStop` and `onDestroy` **on the GUI thread with the OpenGL context current**
(release your resources there: the device cleans up what is released as it closes, right after),
closes the render device and the resource manager, then the AWT window ends the process with the exit code (the
headless window returns it from `Gale.run`). The AWT window is not disposed first: the X server destroys it with the
process, and a window destroyed during the exit could hang it (`AwtWindow.shutdownAndExit`). Override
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
| `onClipboardEvent(clipboardID)` | Clipboard event |
| `onExternalDrag(status, pos, data)` | `DragStatus` (`ENTER`, `OVER`, `LEAVE`, `DROP`), `Vector2f`, `DropData` |

**Drops from other programs.** Files or a text dragged from another program (a file manager, a browser) reach
`onExternalDrag` on the GUI thread, the position with its origin at the bottom-left of the window. While the drag
moves (`ENTER`, `OVER`) the data says only its kind (`DropData.SOME_FILES`, `DropData.SOME_TEXT`, empty content: AWT
gives the content at the drop only); `DROP` carries it (`DropData.files()`, a `List<Path>`, or `DropData.text()`).
The application answers for where the pointer is with `GaleContext.acceptExternalDrop(boolean)` (taken by default,
reset at each `ENTER`): the window shows the copy or the refused cursor, and a refused drop never comes as `DROP`
(a `LEAVE` instead). The AWT window reads the Java file list, X11's `text/uri-list` (`UriList.parse`, `file:` URIs
only) and plain text; SDL has no drop yet. `HeadlessWindow.simulateDrag(status, pos, data)` plays the part of the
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

The AWT window tries, in order (`window.pick.ChainedScreenPicker`: an `UNSUPPORTED` hands over to the next way, any
other result ends the pick, so a user who closed the first picker is not shown a second one):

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
   given a request is `UNSUPPORTED`, so the chain falls through to the `Robot`: no session bus, no portal (the bus tries
   to start it), no `PickColor`, an error reply (`Spawn.*`, `ServiceUnknown`, `NoReply`...), no reply in 20 s.
   `-Dgale.pick.portal=false` skips this way.
2. **A `Robot`** (`AwtScreenPicker`), on X11, Windows and macOS, never under Wayland (`SessionKind`: a client reads a
   black screen there): the screens are captured first, then one undecorated, always-on-top window per screen shows its
   capture with a cross cursor and a magnifier of the pixels around the pointer (the hex value under it). A click takes
   the color of the capture, Escape or another button gives up. Working on a capture needs no transparent window, so it
   works under Xvfb and on any window manager; the color is the one seen when the pick began.

There is no third way "inside the application window only": a `Robot` covers the window of the application wherever one
exists, and the OpenGL surface cannot be read back without a frame capture.

`HeadlessWindow` plays the platform in a test: `simulatePickSupport(true)` (not supported by default, so the tests that
do not look at a picker are not shown one), then `simulatePick(Color)`, `simulatePickCancel()` or
`simulatePickFailure(String)` answer the pick under way (`isPickPending()`); tests `HeadlessPickTest`,
`PortalScreenPickerTest` (against a fake `PortalBus`), `DBusPortalBusTest` (the real library on a private `dbus-daemon`
with a fake portal, skipped without the daemon), `ChainedScreenPickerTest`. A context that is not a `WindowContext` overrides `isScreenPickSupportedImpl` and
`pickScreenColorImpl`; the default is unsupported. The SDL window has no way to pick yet.

### Window Management Methods

| Method | Description |
|--------|-------------|
| `setSize(Vector2f)` | Set window size |
| `getSize()` | Get current window size |
| `setTitle(String)` | Set window title |
| `setIcon(Uri)` | Set the window icon (SVG or PNG, drawn at 16-256 px); before `Gale.run` also `Gale.setIcon(Uri)` and `Gale.setApplicationName(String)` (X11 `WM_CLASS`, needs `--add-opens java.desktop/sun.awt.X11=ALL-UNNAMED`): doc/RUNTIME.md, "Icon and class of the window" |
| `setVsync(boolean)`, `isVsync()` | Wait for the vertical blank at each frame or not: off by default, changed at run time (swap interval under OpenGL, present mode under Vulkan); `-Dgale.vsync=true\|false` forces it |
| `getAspectRatio()` | Get width/height ratio |
| `setCursor(Cursor)`, `getCursor()` | Change the cursor of the window (recorded at once, applied on the GUI thread). The AWT backend maps every `Cursor` value to an AWT cursor: the predefined ones where AWT has one, glyphs drawn with Java2D for `grab`, `grabbing`, `notAllowed`, `resizeColumn`, `resizeRow`, `resizeNwSe`, `resizeNeSw` and `none` (a transparent cursor). No custom image cursor with a hotspot. SDL and headless have no cursor (headless records it: `HeadlessWindow.cursor()`) |
| `markDrawingIsNeeded()` | Request next frame redraw |
| `exit()` | Exit the application |

## Input System

### KeyKeyboard (keyboard keys)

Tab is a `CHARACTER` (`'\t'`, Shift or Control in `KeySpecial`): the AWT window turns off the focus traversal of AWT on its surface, which consumed Tab and Shift+Tab before any listener, so the application gets them as any other key.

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
every window (since 2026-12-06). On X11 the AWT window holds back the release of the auto-repeat pair (a release and a press of
the same time) until the press that follows it, the next key event, the start of the next frame (unless the press of the pair
waits in the queue) or the loss of the focus (`window.awt.KeyRepeats`, pure); elsewhere a press of a key already held is a
`downRepeat`. The SDL window sends SDL's `repeat` presses as `downRepeat`.

### KeyType (input device)

Values: `mouse`, `finger`, `stylet`

### KeySpecial (modifier state)

Tracks modifier keys state. Convenience methods: `getShift()`, `getCtrl()`, `getAlt()`, `getMeta()`, `getAltGr()`, `getCapsLock()`, `getNumLock()`, `getInsert()`.

## Render API

What new code draws with: `org.atriasoft.gale.render` (design, rules, status of each lot: `doc/RENDER_API.md`; R2 is done, the
callers move to it in R4). It is the model of Vulkan in Java, with OpenGL (`render.gl`) and a null backend (`render.nil`) behind it;
no LWJGL type is in it.

- **Device**: `context.getRenderDevice()` is a `RenderDevice`, which makes buffers, textures, samplers, programs (`loadProgram`),
  immutable pipelines (cached by their description), resource sets, and uploads. It is required: below OpenGL 4.5 (or 32 combined
  texture units) the application logs the reason and stops at startup. It is made each time the surface gets a context, before the
  first `updateContext`, so `onCreate` may run without it: make your objects from the first `onDraw`.
- **Frames**: `context.getFrame()` is the `Frame` gale opens for each frame it draws (null outside `onDraw`): begun before the
  resources update, closed after `onDraw`, the capture and the flush, so the draws of the facade are inside it. Two frames are in
  flight (a fence per frame; a GPU that does not finish one in 10 s is a `DeviceLostException`, which stops the application). A
  frame gives the encoder (`frame.encoder()`: passes, copies, blits, read-back), the transient ring (`transientVertices`,
  `transientIndices`, `transientUniforms`) and the window as a target (`frame.window()`).
- **Passes**: `beginPass(RenderPassDesc)` returns a `RenderPassEncoder` (pipeline, viewport, scissor, resource sets, push constants,
  draws). One pass at a time; the facade may draw inside it but not bind another framebuffer. A pass opened with an interrupt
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
- **With the facade**: both write the same tracked state and interleave in a frame (hand-back, below). The bridge is
  `render.gl.GlInterop` (deprecated, ratcheted like the facade): `glName` (the OpenGL name of an object of the device, for the facade;
  a texture gets the parameters of a sampler), `wrap` (a texture of the facade, for the API to sample), `currentTarget` (the
  framebuffer the facade bound, as a target: `Target` carries its size, samples, viewport, the facade's scissor test and box, `clip()`,
  and the views for a `LOAD`/`STORE` pass), `adoptProgram`, `vertexArray`, `uploadForFacade` / `uploadBufferForFacade`.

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
| `window.WindowBackendProvider` | `default String unavailable(RenderApi)` | why the window cannot open for that API (the `sdl` window probes SDL3 and its video); null by default |

Rules the backends share and check (`FrameRules`, the same messages on GL, null and Vulkan): a blit refuses a format that does not
blit, a `LINEAR` filter on a format that cannot (use `NEAREST`) and rectangles that overlap in one level and layer; the window is
neither the source nor the target of a copy and only the **target of a blit with 1 sample** (Vulkan cannot blit into a
multisample image, GL only at the same size: use a full-window pass or `-Dgale.vk.windowSamples=1`); a texture whose sample count the
device lacks is refused; a pipeline that blends into a format that does not blend is refused (`supportsBlend`).

## OpenGL Wrapper

The `OpenGL` class (`org.atriasoft.gale.backend3d.OpenGL`) is a **static utility class** that wraps all LWJGL OpenGL calls. All methods are static.

**Deprecated** (lot R2.8 of `doc/RENDER_API.md`): new code draws through the render API (`org.atriasoft.gale.render.RenderDevice`:
frames, passes, pipelines); legacy code that meets it uses `render.gl.GlInterop` (deprecated too). Both go at the end of lot R4. A
`FacadeRatchetTest` in each module (ewol: once its rewrite lands) counts the uses of `OpenGL.` and `GlInterop.` and fails when one
grows. The facade follows the API of the render backend (`backend3d.FacadeMode`, set by the window context):

- **OpenGL** (`-Dgale.backend=gl`, the default): it calls OpenGL, as always;
- **null** (`-Dgale.backend=null`): it calls nothing, but still tracks what it is told (its getters give the tracked state back) and
  its queries give sane defaults: names never 0, a complete framebuffer, a linked program, locations 0, a blank `readPixels` image.
  Gale calls it as under OpenGL, and its resources (`ResourceProgram`, `ResourceShader`, textures, VAO, `VertexArray`) hold nothing
  or objects of the `NullDevice`, so an application built on the facade runs headless and its draws do nothing;
- **any other API** (Vulkan): every entry of the facade and of `GlInterop` throws `IllegalStateException("OpenGL facade used under
  backend vulkan (OpenGL.clear): draw through the render API ...")`, naming the entry used; gale itself calls none.

### Clearing & Background

```java
OpenGL.clearColor(Color.BLACK);                              // Set background color
OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);        // Clear color buffer
OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);        // Clear depth buffer
```

**ClearFlag values:** `clearFlag_colorBuffer`, `clearFlag_depthBuffer`, `clearFlag_stencilBuffer`

`clear` runs under the flags **applied** (what OpenGL has), not the ones asked for: a scissor test asked for with `enable` is
applied by the next draw or by `updateAllFlags()`. Call `updateAllFlags()` before a clear that must be clipped by it, so that the
clear clips as the draws and a pass of the API (`GlInterop.Target.clip()`) do (dementia: `ViewPass.clearFacadeView`).

### Viewport

```java
OpenGL.setViewPort(Vector2f.ZERO, windowSize);               // Set viewport (origin, size)
```

### Matrix Stack

```java
OpenGL.setBasicMatrix(Matrix4f.IDENTITY);                    // Reset matrix stack
OpenGL.push();                                                // Push matrix
OpenGL.pop();                                                 // Pop matrix
OpenGL.setMatrix(projectionMatrix);                           // Set current matrix
Matrix4f matrix = OpenGL.getMatrix();                         // Get current projection matrix
Matrix4f camera = OpenGL.getCameraMatrix();                   // Get camera/view matrix
```

### OpenGL Flags

```java
OpenGL.enable(OpenGL.Flag.flag_blend);                       // Enable blending
OpenGL.disable(OpenGL.Flag.flag_blend);                      // Disable blending
OpenGL.enable(OpenGL.Flag.flag_depthTest);                   // Enable depth testing
OpenGL.enable(OpenGL.Flag.flag_cullFace);                    // Enable face culling
```

**Important flags:** `flag_blend`, `flag_depthTest`, `flag_cullFace`, `flag_alphaTest`, `flag_texture2D`, `flag_lineSmooth`, `flag_stencilTest`, `flag_scissorTest`

`flag_back` is not a capability of `glEnable` (GL_BACK is a face of `glCullFace`, the default one): enabling it is a `GL_INVALID_ENUM`, nothing calls it any more (the textures stopped in lot R4.3i).

Note: Flags use **deferred state management** - changes are batched and applied efficiently.

Two sets are kept: the flags **asked for** (`enable`/`disable`; what `OpenGL.isEnabled` and a `GlState` say) and the flags
**applied** (what OpenGL has, as far as gale told it; `updateAllFlags()` and each draw write the difference).
`OpenGL.lock()` (each frame) and `OpenGL.resetFlagState()` forget only the flags asked for: the next draw disables what
the previous frame left enabled and the new frame did not ask for again, and a flag asked for again is not written
twice. (Before, the applied set was reset too, which left such flags enabled in OpenGL without gale knowing.) The OpenGL
defaults that are on at the start (multisample) are not modelled: gale never touches them unless asked. Dither is the exception:
the GL device switches it off once, when it is made for a context (the facade's flag table starts at "off", so an `OpenGL.disable(flag_dither)`
never reached OpenGL).

### Drawing

```java
OpenGL.drawArrays(OpenGL.RenderMode.TRIANGLE, startIndex, count);
OpenGL.drawElements(OpenGL.RenderMode.TRIANGLE, count);
```

**RenderMode values:** `POINT`, `LINE`, `LINE_STRIP`, `LINE_LOOP`, `TRIANGLE`, `TRIANGLE_STRIP`, `TRIANGLE_FAN`, `QUAD`, `QUAD_STRIP`

### Shader Operations

```java
int shaderId = OpenGL.shaderLoad(uri, ShaderType.VERTEX);    // Load shader from URI
OpenGL.shaderRemove(shaderId);                                // Delete shader

// ShaderType: VERTEX, FRAGMENT
```

### Program Operations

```java
int programId = OpenGL.programCreate();                       // Create program
OpenGL.programAttach(programId, shaderId);                    // Attach shader
OpenGL.programCompile(programId);                             // Link program (returns boolean)
OpenGL.programUse(programId);                                 // Activate program
OpenGL.programUse(-1);                                        // Deactivate

// Attribute/Uniform locations
int loc = OpenGL.programGetAttributeLocation(programId, "name");
int loc = OpenGL.programGetUniformLocation(programId, "name");
OpenGL.programBindAttribute(programId, index, "name");

// Load uniforms
OpenGL.programLoadUniformFloat(location, value);
OpenGL.programLoadUniformInt(location, value);
OpenGL.programLoadUniformMatrix(location, matrix, transpose);
OpenGL.programLoadUniformColor(location, color);
OpenGL.programLoadUniformVector(location, vector);
```

### Buffer Operations

```java
int bufferId = OpenGL.genBuffers();                           // Generate buffer
OpenGL.genBuffers(int[] bufferArray);                         // Generate multiple buffers
OpenGL.deleteBuffers(int[] bufferArray);                      // Delete buffers
OpenGL.bindBuffer(bufferId);                                  // Bind buffer
OpenGL.unbindBuffer();                                        // Unbind

// Upload data to buffer
OpenGL.bufferData(float[] data, Usage.staticDraw);
OpenGL.bufferData(Vector2f[] data, Usage.staticDraw);
OpenGL.bufferData(Vector3f[] data, Usage.staticDraw);
OpenGL.bufferData(Color[] data, Usage.staticDraw);
OpenGL.bufferData(int[] data, Usage.staticDraw);

// Usage: staticDraw, dynamicDraw, streamDraw
```

### Texture Operations

```java
int texId = OpenGL.glGenTextures();                           // Generate texture
OpenGL.glDeleteTextures(texId);                               // Delete texture
OpenGL.activeTexture(unit);                                   // Activate texture unit (0-31)
OpenGL.bindTexture2D(texId);                                  // Bind texture

// Upload texture data
OpenGL.glTexImage2D(level, internalFormat, width, height, border, format, type, buffer);
OpenGL.glTexSubImage2D(level, xOffset, yOffset, width, height, format, type, buffer);

// Texture filtering
OpenGL.setTexture2DFilterLinear();                            // GL_LINEAR
OpenGL.setTexture2DFilterNearest();                           // GL_NEAREST

// Texture wrapping
OpenGL.setTexture2DWrapClampToEdge();                         // Clamp
OpenGL.setTexture2DWrapRepeat();                              // Repeat
```

### Tracked state, state scope (no `glGet`)

Every state set through the facade is recorded in a `GlState` (framebuffers, viewport, scissor box, blend
function and colour, depth function and mask, polygon offset and mode, clear colour and depth, program, texture 2D
bound on each unit, active unit, flags asked for). Nothing is read back from OpenGL, so **nothing may change these states with a raw
LWJGL call**. A state gale never saw set is `null` (viewport, scissor box, a blend factor or depth function set
from a raw constant) and is left alone when restoring.

```java
try (OpenGL.StateScope scope = OpenGL.saveState()) {   // restores what differs, flags applied, at the end
    OpenGL.bindFramebuffer(fbo);
    OpenGL.setViewPort(Vector2i.ZERO, size);
    ...
}
final GlState state = OpenGL.captureState();            // the same, in two steps (several frames apart, a finally)
OpenGL.restoreState(state);
OpenGL.currentFramebuffer();  OpenGL.currentReadFramebuffer();  OpenGL.getViewport();  OpenGL.getScissor();
OpenGL.isEnabled(Flag.flag_blend);  OpenGL.getDepthFunc();  OpenGL.isDepthMask();  OpenGL.getBlendColor();
OpenGL.currentProgram();  OpenGL.getPolygonMode();  OpenGL.getClearColor();  ...
```

Setters that track (enums instead of GL constants; the `int` overloads that exist stay and track too):
`setScissor(x, y, w, h)`, `blendFunc(BlendFactor, BlendFactor)`, `blendColor(r, g, b, a)`, `depthFunc(CompareFunc)`,
`depthMask(boolean)`, `polygonOffset(factor, units)` (switched by `Flag.flag_polygonOffsetFill/Line/Point`),
`polygonMode(PolygonMode)`, `bindDrawFramebuffer(id)`, `bindReadFramebuffer(id)`.
The texture unit is tracked: `OpenGL.activeTexture(unit)` / `forceActiveTexture(unit)` select it, `bindTexture2D`
binds on it, and a restore rebinds each unit that differs on its own unit and ends on the saved active unit
(`OpenGL.getActiveTexture()`, `OpenGL.getBoundTexture2D(unit)`, `GlState.getTexture2D(unit)`). Cube map bindings are not
tracked. A framebuffer or a texture deleted through the facade (`glDeleteFramebuffers`, `glDeleteTextures`) after a state was
saved is not bound again by the restore: the window (or no texture) is, until OpenGL gives the name again
(`glGenFramebuffers`, `glGenTextures`). A saved program `-1` (given up since `finish()`/`lock()`) is restored by
forgetting the program in use, OpenGL is not told. The setters always call OpenGL (no redundant call is skipped: the
context can be recreated and a few `glGet`-free paths still change states inside gale).
Not tracked: the framebuffer attachments, the draw/read buffers (per framebuffer in OpenGL).

The tracker is shared with the OpenGL backend of the render API (`render.gl.GlStateCache.shared()`, `doc/RENDER_API.md` section 4):
`OpenGL` writes through the same `GlState`, and the program in use is now live in it (`GlState.getProgram()`, `-1` given up, as
before). The setters of `GlState` are public for that backend: nothing else must call them. A `GlState` also remembers the blend
factors of the alpha channel apart (`getBlendSourceAlpha()`; `glBlendFunc` sets all four, only a pipeline of the API separates
them, and a restore then calls `glBlendFuncSeparate`). The facade also tells the cache of its `glColorMask`, `glLineWidth`,
`glPixelStorei` and `glBindVertexArray` (`OpenGL.bindVertexArray`) calls, so that the API knows what to write.

**Hand-back after the API.** When the render API (`render.gl.GlDevice`) writes a state after the facade drew, the cache first takes a
snapshot of what the facade had (`GlStateCache.isApiTouched()` becomes true). Every facade entry point that writes a state, draws or
acts on a bound object (binds, blend, depth, flags, viewport, scissor, clear, `programUse`, `updateAllFlags`, `readPixels`, and the
framebuffer attachments, renderbuffer storage and texture images, which go to what is bound) starts with
`OpenGL.handBack()`, which gives that snapshot back when the API wrote since (`GlStateCache.restoreForFacade()`: clip control
[-1, 1], culling back/CCW, blend equation ADD, no sampler, VAO 0, colour mask, line width, cube textures, the tracker's diff, the
applied flags). When the API is not used, it is one boolean test. A closing pass or frame of the API gives the state back too; what a pass writes for itself (its framebuffers, viewport, scissor box and program, and the scissor test and masks of its clears, which it sets back at once) is not a write of the API, so a pass that only the facade draws in costs no hand-back, and one with an API draw costs one. Inside
an open pass of the API, the facade may draw but not bind another framebuffer (`bindFramebuffer`, `bindDrawFramebuffer`,
`bindReadFramebuffer` throw `IllegalStateException`) nor delete the pass's (`glDeleteFramebuffers`). Objects cross between the two
through `render.gl.GlInterop` only.

### Framebuffers, textures, programs (enums)

```java
OpenGL.glFramebufferTexture2D(FramebufferAttachment.DEPTH, texture);  OpenGL.glFramebufferRenderbuffer(FramebufferAttachment.COLOR0, rbo);
OpenGL.glRenderbufferStorage(TextureFormat.DEPTH24, w, h);
OpenGL.glRenderbufferStorageMultisample(samples, TextureFormat.RGBA8, w, h);   // OpenGL.maxSamples(), OpenGL.framebufferSamples()
OpenGL.bindReadFramebuffer(msaa); OpenGL.bindDrawFramebuffer(resolve);
OpenGL.blitFramebuffer(0, 0, w, h, 0, 0, w, h, false, ClearFlag.clearFlag_colorBuffer, ClearFlag.clearFlag_depthBuffer);
OpenGL.drawBuffer(ColorBuffer.NONE);  OpenGL.readBuffer(ColorBuffer.NONE);   // depth-only framebuffer
OpenGL.texImage2D(TextureFormat.R32F, w, h, floatBuffer);  // also (format, w, h) empty and (format, w, h, ByteBuffer)
OpenGL.pixelStoreUnpackAlignment(1);  OpenGL.setTexture2DCompareNone();
OpenGL.createFloatBuffer(n);  OpenGL.createByteBuffer(n);  // direct, native order
OpenGL.programStatus(OpenGL.currentProgram());              // ProgramStatus(linked, attachedShaders, infoLog)
OpenGL.drawElements(RenderMode.TRIANGLE, count, firstIndex);
```

`TextureFormat`: `RGBA8, RGB8, R8, R32F, DEPTH24, DEPTH32F`.

### Custom vertex layouts: `VertexArray`

`VertexArray` (`backend3d`) is a vertex array with one interleaved vertex buffer (plus an optional index buffer)
whose layout the caller gives: `Attribute(location, components, type, normalized, offsetBytes)` and the stride.
`ResourceVirtualArrayObject` stays for the four fixed separate streams. Not a managed resource: `destroy()` on the
GL thread.

An `INT` / `UNSIGNED_INT` attribute that is not normalized (`Attribute.integers(...)`) is an integer attribute
(`glVertexAttribIPointer`: the shader declares `int`, `uint`, `ivec`...); normalized, or any other type, it goes through
the float conversion. The render API has formats for floats (1 to 4), 4 normalized unsigned bytes, integers (1 to 4) and one
unsigned integer only: `validate` and `layout` refuse a short, a byte, an integer read as a float or 2 to 4 `UNSIGNED_INT`
(`Attribute.integers` refuses the last at once). An upload that fits the buffer of a `streamDraw`/`dynamicDraw` array is written
in place; a `VertexArray` made by `create(stride, ...)` follows the render device of the context when it is rebuilt (what a
static or dynamic upload held is sent again, a stream upload is the caller's to send again). gale does not track the vertex array bound: the creation, `setIndices`, `drawArrays` and
`drawElements` leave **vertex array 0** bound (as `ResourceVirtualArrayObject` does), `bind()` leaves it bound until
`unbind()`. `bind()`, `upload()` and `setIndices()` throw `IllegalStateException` once destroyed; the draws do nothing. Under
the null backend a `VertexArray` holds no object: uploads and draws do nothing.

```java
final VertexArray array = VertexArray.create(7 * Float.BYTES,
        VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(3, 4, 3 * Float.BYTES));
array.upload(floatBuffer, OpenGL.Usage.streamDraw);      // setIndices(intBuffer, usage) for an index buffer
array.drawArrays(OpenGL.RenderMode.TRIANGLE, 0, count);  // drawElements(mode, firstIndex, count)
array.destroy();
```

### Frame capture (reference images)

```java
// On the GL thread, at the end of a frame: read the window back, top-down ARGB.
BufferedImage image = OpenGL.readPixels(0, 0, width, height);

// From any thread: the next frame drawn is written to a PNG (or handed to a consumer on the GL thread).
FrameCapture.request(Path.of("/tmp/frame.png"));
FrameCapture.request(image -> ...);
```

`GaleContext` calls `FrameCapture.processPending(Frame)` after the flush of a drawn frame, before the frame closes and the
buffers are swapped: the capture is `Frame.captureWindow` of the render device (top-down rows), so it works the same on the null
device (a black image); without a request nothing is read. `FrameCapture.toImage(...)` is the pure conversion to ARGB, tested
without a context. Used by the reference images of
the renderer migration (`doc/RENDER_BACKENDS.md`, lot R0).

### Thread Safety

```java
OpenGL.hasContext();                  // Check if current thread has OpenGL context
OpenGL.lock();                        // Lock OpenGL context
OpenGL.unLock();                      // Unlock OpenGL context
```

