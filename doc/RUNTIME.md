## Thread Safety

Gale operates with multiple threads. Use these patterns:

```java
// From GaleContext - execute on GUI thread
context.postActionToGui(() -> { /* runs on GUI thread */ });

// Execute async action
context.postActionAsync(() -> { /* runs asynchronously */ });
```

### Startup: the window and the render backend

`Gale.run(application, args)` makes a `context.WindowContext` (`Backends.select()`): a render backend
(`render.RenderBackendProvider`) and a window (`window.WindowBackendProvider`), both found by `ServiceLoader` in
`META-INF/services` and chosen by system properties:

| Property | Values | Default |
|---|---|---|
| `-Dgale.backend` | `gl` (OpenGL 4.5, `render.gl`, priority 100), `vulkan` (`render.vk.VkRenderDevice`, priority 50), `null` (`render.nil.NullDevice`, draws nothing) | `gl`: the highest priority that draws, never `null` |
| `-Dgale.window` | `awt` (`window.awt.AwtWindow`, OpenGL), `headless` (`window.headless.HeadlessWindow`, null and Vulkan off screen), `sdl` (`window.sdl.SdlWindow`, Vulkan, priority 200) | the highest priority that shows the API of the backend by default (`WindowBackendProvider.defaultFor`): `awt` for `gl`, `headless` for `null`, `sdl` for `vulkan` when SDL3 is installed and its video initialises (none otherwise) |
| `-Dgale.vsync` | `true`, `false` | what the application asks (`GaleApplication.setVsync`), off by default; the property forces it |

**Vulkan** (`doc/RENDER_VULKAN.md`, lot R6 in progress): `-Dgale.backend=vulkan`, shown by default in the SDL3 window
(below) when SDL3 is installed, or off screen with `-Dgale.window=headless`: its `VulkanSurface` makes no `VkSurfaceKHR`. In both
the window is a pair of images of the device (BGRA8 and DEPTH24, 4 samples), read by `Frame.captureWindow`; the SDL3 window
presents it at each frame close. The provider makes an instance and a device of its own (`-Dgale.debug=true`: validation layer;
`-Dgale.vk.device`: the device, `render.vk.GpuChoice`); `--enable-native-access=ALL-UNNAMED` on the command line. Programs
load since lot R6.4, native only (`#version 450`; a legacy program throws a `RenderException` that points to
`doc/SHADER_LINT.md`); what a pass draws comes with lot R6.5: an application can clear the window, read textures back and
capture it, nothing more yet. Captures are delivered late (once the GPU ran the frame): by the next `beginFrame`, and before
`onDestroy` at the latest (`RenderDevice.flushCaptures`). Nothing falls back by itself when Vulkan is asked for by name (below).

**Pipeline cache** (Vulkan only; GL and null ignore all of it): the compiled pipelines are kept on disk, in
`<folder>/<pipelineCacheUUID>.bin`, read back when the device makes its first pipeline (a file of another device or driver,
or of more than 64 MiB, is ignored and written anew), written at the end of a frame once 64 pipelines were made since the last write (the data copied on the render thread, the file written by a
background thread, never inside a pass) and at `close()`, through a temporary file and an atomic rename; a folder that is not a valid path
turns the cache off (logged once), and `<uuid>.bin*.tmp` files older than an hour are deleted when it is opened. The folder, the first that applies:

| Where | Value |
|---|---|
| `-Dgale.vk.pipelineCache` | `off` (any case): no cache at all, nothing read or written (the checks run so); any other value: the folder |
| `Gale.setPipelineCacheDirectory(Path)` (or `render.RenderSettings.setPipelineCacheDirectory`), before `Gale.run` | a folder of the application (a game under Steam keeps its own); `null`: the platform's |
| the platform | Linux `$XDG_CACHE_HOME/atriasoft/gale/vulkan` (when absolute, else `~/.cache/...`); Windows `%LOCALAPPDATA%\atriasoft\gale\vulkan` (else `home\AppData\Local\...`); macOS `~/Library/Caches/atriasoft/gale/vulkan`; no cache without a home |

A cache that cannot be read or written costs only time: it is logged, never thrown.

`-Dgale.vk.windowSamples=N` (default 4, the samples of the window as the framebuffer 0 of GL; the closest count the device has) is a
**test knob**, read by the checks only: `tools/render-api-check.sh --backend vulkan` runs the API mode with 1, the samples of the GL window
of Xvfb, to compare the two to the pixel. An application does not set it.

**Choice and fallback.** Before any window exists, `Backends` asks the backend it is about to take whether it can run here
(`RenderBackendProvider.unavailable()`: the reason, or `null`). Vulkan answers with a probe: an instance of its own, then the
choice of the device with the requirements of `RENDER_VULKAN.md` section 3 (no loader, no Vulkan 1.3 device, a missing feature,
`-Dgale.vk.device` that matches none), then the instance is destroyed; OpenGL and null have nothing to probe.

| | Backend can run | Backend cannot run |
|---|---|---|
| no `-Dgale.backend` | the highest priority that draws (never `null`) **and that the window asked (`-Dgale.window`, else its default window) can show**, the ones below are not probed | the next one, and **one** `WARN` line of `org.atriasoft.gale.context.Backends`: `the render backend 'vulkan' cannot run (REASON); the render backend 'gl' (OPENGL) is used instead (ask for one with -Dgale.backend=NAME to refuse any replacement)`; none can run: `No render backend can run: ...` |
| `-Dgale.backend=NAME` | that one | no fallback: `Gale.run` throws a `GaleStartException`: `Can not allocate the interface of the GUI: The render backend 'vulkan' (-Dgale.backend) cannot run, and no other is taken in its place: REASON` |

Until Vulkan becomes the default (R6bis, priority 200), `gl` (100) is chosen first and Vulkan is never probed without
`-Dgale.backend=vulkan`. The window is checked **before** the probe: a candidate whose API the window asked cannot show (or that
has no default window: Vulkan without SDL3, or without a display) is skipped without a probe and announced like the others; a backend named with
`-Dgale.backend` and a window that cannot show it is refused without a probe, with the same message as ever. When nothing can
run, the message lists every reason (the probes and the windows). Only what the probe sees without a surface falls back: a window that cannot present, a device lost at
the start, stops the application (`stop(1)`). `tools/vk-fallback-check.sh` runs both cases with the real probe.

An unknown name, or a window that cannot show the backend (`headless` or `sdl` with `gl`, `awt` with `null` or `vulkan`, no window
named for `vulkan` without SDL3), is refused before anything starts: `Gale.run` throws a `GaleStartException` (unchecked, the reason with the names available; a class path without
the `META-INF/services` files says so), so a `main` that ignores the result still dies with a failure. The window opens with the size,
position and monitor the application asked (`GaleApplication.setSize` & co before `Gale.run`); the AWT window asks the
backend for its canvas (`window.awt.AwtSurfaceFactory`: `render.gl.GlAwtSurface`, the `AWTGLCanvas`, 4 samples, the swap
interval of the vertical sync below).
The render device is made each time the surface gets a context (`FrameDriver.surfaceCreated`, before the first
`updateContext` of the resources); below OpenGL 4.5 (or with fewer than 32 combined texture units) the application logs the
reason, with the OpenGL version and engine found, stops with code 1 and draws nothing in the meantime. A context that is lost (a
canvas removed and added again) makes the old device abandoned (no OpenGL call) before a new one is made.

The backend also sets the mode of the deprecated facade (`backend3d.FacadeMode`): under `gl` the facade calls OpenGL, under `null`
it calls nothing but tracks what it is told, under any other API it throws (`doc/API.md#opengl-wrapper`). A test that drives a
`GaleContext` or a `WindowContext` by hand and sets the mode puts it back at the end: `@ExtendWith(FacadeModeGuard.class)`
(`org.atriasoft.gale.test`).

`-Dgale.glDebug=true` (or a debug context) turns on the checks of the OpenGL device that cost a synchronisation of the driver:
the OpenGL errors left by the facade are drained before each creation and the creation is checked, objects get a label
(`glObjectLabel`), and the facade's framebuffer views are read again at each `GlInterop.currentTarget` and compared with the kept
ones. A release run does none of it.

**The SDL3 window** (`-Dgale.window=sdl`, lot R6.7; `window.sdl`): SDL3 3.2 or later from the system (`libSDL3.so.0`,
`SDL3.dll`, `libSDL3.0.dylib`), bound by hand through FFM (`--enable-native-access=ALL-UNNAMED`), loaded only when Vulkan asks
for its default window or `sdl` is named (never for OpenGL). The default choice probes it once per process
(`WindowBackendProvider.unavailable(api)`): the library is loaded, `SDL_Init(SDL_INIT_VIDEO)` then `SDL_QuitSubSystem` are called
(a connection to the window system, closed at once), so a machine with SDL3 and no display (an SSH session) falls back to the
next backend with the reason in the announcement (`the window 'sdl' cannot open (SDL3 cannot initialise its video (...))`);
`-Dgale.backend=vulkan` there is refused with the same reason. With `-Dgale.window=sdl` named, nothing is probed: the failure
comes at the opening (`SDL_Init(SDL_INIT_VIDEO) failed: ...`). **macOS: SDL's video must run on the main thread of the process**
(Cocoa aborts the process otherwise): the JVM runs `main` on another thread unless it is started with `-XstartOnFirstThread`, and
`Gale.run` must be called from `main`; on another thread the choice skips `sdl` and the opening throws a `RenderException`
that names the option (`pthread_main_np` tells). Windows and Linux have no such rule. When the last window closes, `SDL_Quit` is
called. It shows Vulkan only: a window `SDL_WINDOW_VULKAN | SDL_WINDOW_RESIZABLE` of the size asked, placed where asked (else
where the window system puts it), its loop on the thread of `Gale.run` like the headless one (it waits 10 ms at most for an
event of SDL when nothing was drawn). It follows the closing (`onKillDemand`), the size in pixels (`resized`), the moves, the
minimisation (nothing is presented while minimised, the frames are still drawn and submitted) and what asks to draw again
(exposed, restored). Title, size and position change at run time; the inputs (keyboard, pointer), full screen, the monitors and
the pointer grab are lot S1: asked, they log one `INFO` line and do nothing. SDL's signal handlers are off
(`SDL_HINT_NO_SIGNAL_HANDLERS`): Ctrl+C ends the JVM as usual. The device presents through a swapchain made at the first frame
close and made again when the window is resized, the vertical sync changes or the presentation engine says it is out of date
(`B8G8R8A8_UNORM`, `minImageCount + 1` images, opaque). `SDL_VIDEO_DRIVER=offscreen` gives a window without a display (the
checks); on a real screen the check is by hand, `render.vk.VkWindowDemo` of the test sources (the command is in the R6.7 facts
of `RENDER_VULKAN.md`).

**Vertical sync** (`GaleApplication.setVsync(boolean)`, `isVsync()`; decision V11 of `RENDER_VULKAN.md`): a setting of the
application, off by default (editors, checks; a game turns it on in its own options). Set before `Gale.run`, the window opens
with it; set after, it changes at once (posted to the GUI thread, `WindowBackend.setVsync`). OpenGL: the swap interval (1 or 0)
of the canvas, set by gale when its context is made and at the next frame after a change (`GLX_EXT_swap_control`, else
`GLX_MESA_swap_control`, else `GLX_SGI_swap_control` for 1; `WGL_EXT_swap_control`; `kCGLCPSwapInterval`); a driver without the
extension (Xvfb) keeps its default. With `GLX_SGI_swap_control` alone, which refuses 0, an application that asked for no vertical
sync gets one `INFO` line (`only GLX_SGI_swap_control is available, which cannot set an interval of 0`) and the driver's default
stays. dementia turns the vertical sync on by default (dementia ac87b768); the 0 is its option. Before lot R6.7 lwjgl3-awt left the interval to the driver on Linux (it sets `GLData.swapInterval` on Windows and macOS
only): gale now sets 0 itself, so a driver that synchronises by default (NVIDIA "Sync to VBlank", Mesa) no longer caps the frames
of a GL application that does not ask for the vertical sync. Vulkan: the present mode (`FIFO` with, `MAILBOX` else `IMMEDIATE`
else `FIFO` without), the swapchain made again at the next frame close. The headless window keeps it and presents nothing.
`-Dgale.vsync=true|false` forces it whatever the application asks (another value is ignored with a `WARN`).

```java
application.setVsync(true);   // before Gale.run: the window opens with it; after: changed at the next frame
```

### Render Loop

The loop belongs to the window (`WindowBackend.run(FrameDriver)`). The AWT window (`AwtWindow.run()`) runs a
frame-rate-limited event loop on the Swing EDT, one frame per `invokeLater`, and returns at once (it ends the process with
the exit code at the end):

1. **Process events** — drain all pending GUI events (`processEventsGui()`)
2. **Render** — `surface.render()` (the canvas' `paintGL()`) reports a new size of the canvas, then calls `operatingSystemDraw(false)` (only draws if `needRedraw` flag is set) and `swapBuffers()` when it drew
3. **Process post-render events** — handle events that arrived during rendering
4. **Sleep** — wait for remaining frame budget to maintain target FPS

The headless window runs the same steps on the thread that called `Gale.run` (no pacing while the application asks a
redraw, a wait of one frame time otherwise) until the application stops; then `Gale.run` returns its exit code without
ending the process (the thread gets its name back and the static context is cleared; an error while closing gives -1 and goes to
the uncaught exception handler). With `-Dgale.backend=null` an application runs in `mvn test` (`HeadlessApiCheckTest`), as long as it
makes no call to the facade (`OpenGL`): gale itself makes none under a render API other than OpenGL.

The `operatingSystemDraw()` call internally:
1. Processes async message queue
2. Locks OpenGL context
3. When something must be redrawn, begins a frame of the render device (`GaleContext.getFrame()`; the window size first
   when it changed): the clean-ups of the resources released two frames before run there
4. Updates resources via `ResourceManager.updateContext()`
5. Calls `application.onDraw()`
6. Flushes OpenGL, asks the frame for a capture if one is pending (`FrameCapture`), closes the frame (after every draw)
7. Cleans removed resources
8. Unlocks OpenGL context

The frame of the device (`GaleContext.getFrame()`) is closed after every draw, the facade's included (try-with-resources): an exception
of `onDraw` still gives the facade its state back and sets the fence. `beginFrame` waits for the frame two before it (fence); it
runs under the message lock like `updateContext` did. The deferred destruction (`RenderDevice.destroyLater`, `deferDestruction`)
advances with the frames begun, never with the time.

A frame that draws nothing (no redraw needed) opens no frame of the device: the deferred clean-ups advance with the frames
drawn only, so a skipped frame frees nothing (an idle application keeps what it released until its next redraw).
A canvas that is removed and added again to its window makes a new OpenGL context: the backend abandons the device of the
dead one (`operatingSystemOpenGlContextDestroy()`, no OpenGL call) before it makes a new device.

### Frame Rate Control

```java
GaleContext context = ...;
context.setTargetFps(60);     // default: 60 FPS
context.setTargetFps(120);    // for high refresh rate
int fps = context.getTargetFps();
long frameMs = context.getTargetFrameTimeMs();  // e.g. 16ms for 60 FPS
```

The frame rate limiter uses `Thread.sleep()` for the remaining frame budget. Events are processed in batches before each frame, preventing event accumulation during drag operations.

## URI System

Resources are loaded using `Uri` with named groups:

```java
// Set application resource root (for DATA:// scheme)
Uri.setApplication(MyApp.class, "/com/example/myapp/");

// Create URIs
new Uri("DATA", "basic.vert")              // → classpath resource at app root
new Uri("DATA", "basic.frag", "gale")      // → classpath resource in "gale" library
```

The "gale" URI library is automatically registered by `Gale.init()`.

## GLSL Shader Conventions

Two dialects, told apart by the first line of the file.

**Native** (`#version 450`): written for the render API, built into SPIR-V, a reflection (`.refl.json`) and the GLSL of the GL
backend by the shader build (gale/CLAUDE.md, "Native shaders"; `doc/RENDER_API.md` section 5). Resources are declared by frequency:
set 0 = the view (`#include "gale:view_scene.glsl"`: block `View` and `in_shadowMap[12]`), set 1 = the material (textures, a static
block), set 2 = the block of the draw (`layout(set = 2, binding = 0) uniform Draw`, in the transient ring), `layout(push_constant)`
(128 bytes at most) for what changes per draw. Every varying has a `location`. A module that has native shaders also runs
`shader-check` (bound to `validate`, before the compilation), which stops the build with the missing tool when `glslc` or `spirv-cross` is absent.

**Legacy** (anything else): compiled from its source by OpenGL as always, which is what the rest of this section describes. A
pipeline of the API may use one (OpenGL only): its free uniforms form the `Draw` block, its samplers set 1.

Legacy shaders use GLSL version 400 core with GL_ES compatibility guards:

```glsl
#version 400 core

#ifdef GL_ES
precision mediump float;
precision mediump int;
#endif
```

### Standard Attribute Layout

```glsl
layout (location = 0) in vec3 in_position;       // Vertex position
layout (location = 1) in vec2 in_extureCoords;    // Texture coordinates
layout (location = 2) in vec3 in_normal;           // Normal vector
layout (location = 3) in vec4 in_colors;           // Vertex color
```

### Common Uniforms

```glsl
uniform mat4 in_matrixTransformation;              // Model matrix
uniform mat4 in_matrixProjection;                   // Projection matrix
uniform mat4 in_matrixView;                         // View/camera matrix
uniform vec4 in_colors;                             // Uniform color
```

## Checks and ratchets

| What | Where | Needs |
|---|---|---|
| `tools/gl-device-check.sh` | one object of each kind on a real `GlDevice`, the facade hand-back, `GlInterop`, the passes (`GlDeviceSmoke`) | `mvn -o test-compile`, Xvfb + Mesa llvmpipe, `glslc`, `spirv-cross` |
| `tools/render-api-check.sh` | a grid of draws through the facade and through the API: 0 px of difference, twice | the same |
| `HeadlessApiCheckTest`, `HeadlessFacadeTest` | an application on the API, or on the facade, under `null` + `headless`, in `mvn test` | nothing |
| `LwjglImportRatchetTest`, `RenderApiLwjglRatchetTest` | no `org.lwjgl` outside gale (one test per module); in gale none in `render` (outside `render.gl`), `window` or `context` | nothing |
| `FacadeRatchetTest` (one per module) | the uses of `OpenGL.` and `GlInterop.` in `src/main` may only go down; a count below the ceiling asks to lower it; a static import of either class fails | nothing |
| `tools/vk-fallback-check.sh` | the choice and the fallback of the render backend with the real Vulkan probe (`VkFallbackRun`): Vulkan preferred and available (in the headless window, then in its default `sdl` window when SDL3 loads and initialises its video on SDL's `offscreen` driver, then with SDL's `x11` driver and no `DISPLAY`: GL and the reason of the window), `VK_DRIVER_FILES` on a missing file or `-Dgale.vk.device` that matches none: the named refusal when Vulkan is asked for, GL and one announcement otherwise; lavapipe or no driver, never the NVIDIA one, without X | `mvn -o test-compile`, `vulkan-swrast` |
| `tools/vk-device-check.sh` | a Vulkan instance, the choice of the device, a raw `VulkanDevice`, an image cleared and read back to the byte, 0 validation message (synchronization included) and a control the layer reports (`VkDeviceSmoke`); then a `VkRenderDevice`: buffers and textures uploaded and read back to the byte, 1000 objects made and destroyed with the allocator back to 0 (`VkRenderDeviceChecks`); its frames: the timeline, the destruction at n + 2, the frame ring that grows, the window cleared and captured to the byte, uploads inside a frame read back, abandon from another thread (`VkFrameChecks`); its programs and pipelines: `litShadow` and the native programs of `apicheck` (built into `$OUT/shaders`) loaded, their layouts interned, their `VkPipeline`s made in two pass layouts, a legacy program refused, the pipeline cache written, read back, written every 64 pipelines, off when asked (`VkPipelineChecks`; every run under `-Dgale.vk.pipelineCache=off`, the cache checks use a temporary folder); an application cleared through `Gale.run` headless under `-Dgale.backend=vulkan`, captured to the byte before `onDestroy` (`VkClearRun`); on lavapipe, without X, with and without debug | `mvn -o test-compile`, `vulkan-swrast`, `vulkan-validation-layers`, `glslc`, `spirv-cross` |
| `VkBindingsFreshTest` | the committed bindings `render.vk.ffi` are those `tools/vk-subset.txt` and `VkBindgen` give (fingerprint; full regeneration when `vk.xml` of the same version is installed) | nothing (`vulkan-headers` for the second test) |
| `tools/vk-swapchain-check.sh` | the swapchain of the SDL3 window (`VkSwapchainRun`): SDL's `offscreen` driver (`VK_EXT_headless_surface`), 300 frames, three resizes, a minimisation (events pushed), the vertical sync turned on while it runs (MAILBOX, then FIFO), 0 validation message (synchronization included), a capture equal to the byte to the one of the headless window; once more with a 1-sample window (copied into the image, not resolved); lavapipe only, without X, with and without debug | `mvn -o test-compile`, `sdl3`, `vulkan-swrast`, `vulkan-validation-layers` |
| `BackendsTest` | the choice of the backend and the window, the fallback and its announcement with fake providers (no `libvulkan`, no SDL3: the `sdl` window is a fake there) | nothing |
| `SwapchainRulesTest`, `VsyncSettingTest`, `SdlWindowProviderTest`, `GlSwapIntervalTest` | the decisions of the swapchain (format, present mode, images, extent, alpha, what follows an acquisition or a presentation, when a suboptimal swapchain is made again), the vertical sync and its property, the `sdl` provider and its probe (never loads SDL), the macOS main-thread rule, the GLX extension of the swap interval | nothing |
| `BackendSeamRatchetTest` | `render.vk` and `window.sdl` name neither `render.gl` nor `org.lwjgl`; `render.gl` does not name `render.vk` | nothing |
| `tools/shader-lint.sh`, `tools/refresh-shader-fixtures.sh` | the lint report of the legacy shaders (`doc/SHADER_LINT.md`); the committed reflection fixtures | the shader tools |

The reference images of the game (`dementia/tools/reference-images.sh compare`, 5 scenes, `REF_MAX_PIXELS=0 REF_FUZZ=0`) are the
net under any change of the renderer. The scripts start their own Xvfb (`-displayfd`) and never use an existing display.
