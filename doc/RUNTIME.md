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
`META-INF/services` and chosen by system properties. Each render backend is a Maven module of its own (doc/RENDER_R5.md):
`org.atriasoft:gale-gl` (`gl`), `gale-vk` (`vulkan`), `gale-null` (`null`), that an application takes at runtime scope. The Vulkan backend (lot R6, done, and R6bis: it is the default; design and facts of each lot:
`doc/RENDER_VULKAN.md`) is a render backend like the others; its own properties, environment and files follow the choice rules.

#### Properties

| Property | Values | Default |
|---|---|---|
| `-Dgale.backend` | `gl` (OpenGL 4.5, `render.gl`, priority 100), `vulkan` (`render.vk.VkRenderDevice`, priority 200 since R6bis), `null` (`render.nil.NullDevice`, draws nothing) | the highest priority that draws (never `null`) and that can run here: `vulkan` (priority 200, R6bis), then `gl`; `vulkan` on a software device alone (lavapipe, llvmpipe) is passed over for `gl` (below) |
| `-Dgale.window` | `sdl`, `headless` (table below; `awt` is refused since S5.6) | the preference of the application when it has one (`GaleApplication.setPreferredWindow`, below), else the highest priority that shows the API of the backend by default (`WindowBackendProvider.defaultFor`: `sdl` for Vulkan and OpenGL since S5.4, `headless` for the null backend). The property always wins over the preference. `-Dgale.window=awt` (the AWT window, removed by lot S5.6) is refused whatever the backend: `The AWT window is removed since lot S5 (doc/SDL_S5.md of gale): the window is the SDL3 one (-Dgale.window=sdl, the default); OpenGL is asked for with -Dgale.backend=gl, and opens in the SDL3 window too` (`GaleStartException`; dementia: status 2) |
| `-Dgale.platform` | `null` (and `steam`, module `gale-steam`, lot S3) | the highest priority that can open: with gale alone, the null platform (below, "The platform") |
| `-Dgale.platform.formFactor` | `desktop`, `handheld` | what the platform detects (the null one: `desktop`); forces it whatever the platform; another value is ignored with a `WARN` |
| `-Dgale.vsync` | `true`, `false` | what the application asks (`GaleApplication.setVsync`, off by default); the property forces it (another value is ignored with a `WARN`) |
| `-Dgale.stats` | `true`, `false` | off; what the application asks (`GaleContext.setStatsEnabled`), the property wins over it (another value is ignored with a `WARN`). About every ten seconds, on the standard output (not the logger): for each part of the loop (`SystemEvent`, `SystemContext`, `System`, `Flush`) a line `NAME : Active : min / avg / max` in milliseconds, the same for the turns that drew nothing (`idle`), and `FPS : N drawn / M loops per second`. The `Perf:` lines of "Diagnostics" below are apart (`-Dgale.diag.perf`) |
| `-Dgale.debug` | `true` | off. Neutral (OpenGL and Vulkan; `-Dgale.glDebug` is its alias, either turns on the debug mode of whichever backend runs; `DebugSetting.enabled()`). On OpenGL: a debug context, `GL_DEBUG_OUTPUT` and a callback that counts and logs the driver's messages ("OpenGL debug output" below), plus the checks and the labels. On Vulkan: the validation layer (`VK_LAYER_KHRONOS_validation`; its synchronization validation is a setting of the layer, `VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true`, which the checks set) and a debug messenger; the messages go to the log (errors and warnings counted, information at `debug`, the loader's at `trace`), the open debug groups and object names are added to them |
| `-Dgale.pick.portal` | `false` | on. `false` skips the freedesktop portal in the pick of a color anywhere on the screen (no way is left: the AWT `Robot` one was removed by S5.6, the eyedropper needs the portal; doc/API.md, "Platform: pick a color anywhere on the screen"). Used by the checks under Xvfb, so that they do not show the picker of the user's own session |
| `-Dgale.pick.timeoutSeconds` | `N` | 300. How long the portal picker waits for the user; no answer in time counts as a cancel |
| `-Dgale.vk.validationFatal` | `true` | off. Needs `gale.debug=true`: the first validation error is thrown again (a `RenderException` naming the call and the message) at the return of the call that caused it. For the checks and trials |
| `-Dgale.vk.device` | an index (`0`), a type (`discrete`, `integrated`, `virtual`, `cpu`) or a piece of the name (`llvmpipe`, `nvidia`), case ignored | the best device that has the requirements: discrete, integrated, virtual, CPU, then the largest `DEVICE_LOCAL` heap. A device asked for that misses a requirement is refused, never replaced (`render.vk.GpuChoice`) |
| `-Dgale.vk.pipelineCache` | `off` (any case), or a folder | the folder of the application (`Gale.setPipelineCacheDirectory`), else the platform's (below) |
| `-Dgale.vk.windowSamples` | `N` | 4. **A test knob**: the samples of the window of the Vulkan device (the closest count the device has), read by `VkRenderDevice` itself; the checks use 1 (what the GL window of Xvfb has, to compare to the pixel). An application does not set it |
| `-Dgale.gl.samples` | `N` | 4. The samples the OpenGL context of the `sdl` window asks (1 or less: none). A visual that has none makes SDL refuse the window: it is made again without, one `INFO` line. Xvfb gives 4 to SDL: the checks whose references were recorded with 1 sample (the former AWT canvas had 1) set 1 |
| `-Dgale.sdl.library` | `ENTRY[:ENTRY...]` (`;` on Windows) | `libSDL3.so.0` (`SDL3.dll`, `libSDL3.0.dylib`). The SDL3 the `sdl` window loads, for an application that ships its own (lot S4 of dementia, `dementia/doc/PACKAGING_S4.md`): an entry with a slash is the path of a file, any other a name for `dlopen`; the first that loads **and** tells a version of 3.2 or later (`SDL_GetVersion`) wins, one `INFO` line says which (a candidate that loads but is rejected is unloaded first, in an arena of its own, so the next entry or the system's library is really tried: `Sdl.load`, `SdlLoadTest`); when none does the message names the reason of each (`SDL3 cannot be loaded (/opt/x/libSDL3.so.0: ...; libSDL3.so.0: ...)`). Pure parsing: `Sdl.libraryEntries` |
| `-Dgale.gl.critical` | `false` | `true` links the short calls of the OpenGL device (states, bindings, uniforms) as critical downcalls (`Linker.Option.critical(false)`), for the measure of S5.11 on a real GPU: with Mesa `glthread` a marshalled state call may wait for room in the batch queue, behind draws that compile shaders, and a critical call then holds back every safepoint. A draw, a program change, a compile, a readback and a fence wait are never critical (doc/SDL_S5.md sections 3.5 and 8, `GlDrawCost`) |
| `-Dgale.glDebug` | `true` | alias of `gale.debug` (same effect on both backends; the first use of the alias alone is logged once, suggesting `gale.debug`). On OpenGL: the checks that cost a synchronisation of the driver, see "OpenGL checks" below. A debug context turns them on too |
| `-Dgale.glslc`, `-Dgale.spirvcross` | a path | the tools of the shader build, found on the `PATH` (`render.shader.ShaderTools`) |
| `-Dgale.diag.perf` | `auto`, `info`, `debug`, `off` | `auto`: the `Perf:` and `Hitch:` lines at `INFO` while the application says its activity matters (`Diagnostics.perf().setActivity(name, true)`, a match), at `DEBUG` otherwise; `info` and `debug` force the level, `off` measures nothing (below, "Diagnostics") |
| `-Dgale.diag.softwareExpected` | `true` | off. The advice of a software device (llvmpipe, lavapipe) is logged at `INFO` with "(expected here)" instead of `WARN`: the checks that draw on Xvfb with llvmpipe or lavapipe on purpose set it |

Environment, none of it read by an application at run time but the loader's and SDL's:

| Variable | Read by | Effect |
|---|---|---|
| `VK_DRIVER_FILES` | the Vulkan loader | the only ICD files it loads: the checks point it to lavapipe, so the NVIDIA driver is not even opened; a missing file means no driver at all (the fallback checks) |
| `VK_LOADER_LAYERS_DISABLE` | the Vulkan loader | the checks set `~implicit~` (no implicit layer); the loader's note on it is filtered out of their validation counts |
| `SDL_VIDEO_DRIVER` | SDL3 | `offscreen`: a window without a display, with `VK_EXT_headless_surface` (the swapchain and fallback checks); `x11` without `DISPLAY` makes the video fail (the fallback check of a machine without display) |
| `GALE_VK_ICD` | the check scripts | the ICD file they load instead of `/usr/share/vulkan/icd.d/lvp_icd.json`; refused unless its name is `lvp_icd*.json` |
| `GALE_VK_ALLOW_GPU` | the check scripts and `VkDeviceSmoke` (`GpuChoice.ALLOW_GPU_ENV`) | `1` lets an automated check run on a device that is not a CPU or an ICD that is not lavapipe's. Never set it from a script or an agent: the checks never load a real GPU driver (decision V6) |
| `GALE_GLSLC`, `GALE_SPIRVCROSS` | `tools/vk-device-check.sh` | the shader tools, passed on as `-Dgale.glslc` and `-Dgale.spirvcross` |

`--enable-native-access=ALL-UNNAMED` on the command line: the Vulkan and SDL3 bindings are FFM.

#### Windows

| Window | Class | Shows | Default for | Notes |
|---|---|---|---|---|
| `sdl` (priority 200) | `window.sdl.SdlWindow` | Vulkan, OpenGL (lot S1.4) | `vulkan` and `gl` (since S5.4), when SDL3 is installed and its video initialises | the window of every application (the game, the editors, the samples); below. The AWT window (priority 100, `window.awt`) was removed by lot S5.6 |
| `headless` (priority 0) | `window.headless.HeadlessWindow` | null, and Vulkan off screen | `null` | no screen; the same loop on the thread of `Gale.run`, which returns the exit code |

The window and the render backend must agree on the API: `headless` with `gl`, `sdl` named
without SDL3, are refused before anything starts. An unknown name, or a class path without the `META-INF/services` files, is
refused too, and a backend of gale named without its module on the class path is refused with the module to add (`-Dgale.backend=vulkan`
without `gale-vk`: `add the module org.atriasoft:gale-vk at runtime scope`): `Gale.run` throws a `GaleStartException` (unchecked, the reason with the names available), so a `main` that ignores
the result still dies with a failure. The window opens with the size, position and monitor the application asked
(`GaleApplication.setSize` & co before `Gale.run`).

#### The operating system Windows (lot S4W.1, `dementia/doc/PACKAGING_S4W.md`)

What differs from Linux for an application that ships its own SDL3 (the game's Windows package):

- **Libraries.** `SDL3.dll` (the entries of `-Dgale.sdl.library` are separated by `;`, an entry with `/` or `\` is a path); the Vulkan loader is the `vulkan-1.dll` of the driver (never shipped), OpenGL is `opengl32.dll` through SDL (`SDL_GL_GetProcAddress`). The pipeline cache is under `%LOCALAPPDATA%\atriasoft\gale\vulkan` unless the application sets its own folder.
- **OpenGL addresses.** `wglGetProcAddress` may return 1, 2, 3 or -1 (not 0) for a function it does not know; `Gl.link` treats those four, like 0, as absent on every system (`Gl.isAbsent`, written by `GlBindgen`; `GlApiLoadTest`), so a missing function is named in the refusal instead of crashing at its first call.
- **Diagnostics by system.** `diag.HostOs` names the system. A fatal error file of a crash in the DLL of a driver (`nvoglv64.dll`, `atio6axx.dll`, `amdvlk64.dll`, `ig*icd64.dll`, `igvk64.dll`, `vulkan-1.dll`, `opengl32.dll`) gets the advice of a graphics driver (OpenGL backend under Vulkan, update the driver), `SDL3.dll` the one of SDL, `jvm.dll` the one of the virtual machine. The advice of a software device (`GDI Generic` and the basic render driver of Microsoft count as software) tells to update the driver at the vendor of the card; it never lists `/sys/class/drm` nor names a package of Mesa. The refusal of a missing window says `SDL3.dll is missing from the game folder` (`Backends.sdlHint`). `System:` and `Power:` read `/proc` and `/sys`: on Windows they say `unknown`.
- **The keyboard layout.** `GaleContext.getKeyboardLayout()` gives the family (`KeyboardLayout`: `AZERTY`, `QWERTZ`, `QWERTY`, `UNKNOWN`) of the layout the system maps the keys to, from what the physical keys Q, W, Y and Z type (`SDL_GetKeyFromScancode` without modifier, read on the loop's thread when the window opens and at each `SDL_EVENT_KEYMAP_CHANGED`; any thread reads the snapshot; `UNKNOWN` before the window is open, headless, Dvorak or another alphabet; the window is open when `GaleApplication.onCreate` runs, so an application asks there, not at its launch before the window exists: dementia gives it to its detector in `onCreate` and loads its keys after, the locale only answering a window that says `UNKNOWN`). `KeyboardLayouts.detect` is pure (`KeyboardLayoutsTest`); `tools/sdl-x11-input-check.sh` checks AZERTY under `setxkbmap fr`.

#### Choice and fallback

Before any window exists, `Backends` asks the backend it is about to take whether it can run here
(`RenderBackendProvider.unavailable()`: the reason, or `null`), and the window whether it can open for the API of that backend
(`WindowBackendProvider.unavailable(api)`). Vulkan answers with a probe: an instance of its own, then the choice of the device with
the requirements of `RENDER_VULKAN.md` section 3 (no loader, no Vulkan 1.3 device, a missing feature, `-Dgale.vk.device` that
matches none), then the instance is destroyed. The `sdl` window answers by loading SDL3 and calling `SDL_Init(SDL_INIT_VIDEO)` then
`SDL_QuitSubSystem`, once per process: a machine with SDL3 and no display (an SSH session) is told so (for Vulkan and, asked for by
name or by the preference of the application, and, since S5.4, for OpenGL, whose default window it is). The OpenGL and null backends have
nothing to probe.

| | Backend can run | Backend cannot run |
|---|---|---|
| no `-Dgale.backend` | the highest priority that draws (never `null`) **and that the window asked (`-Dgale.window`, else its default window) can show**; the ones below are not probed, but for the one that stands behind a window that may fail to open (Vulkan in SDL: OpenGL, `Selection.fallbackBackend()`) | the next one, and **one** `WARN` line of `org.atriasoft.gale.context.Backends`: `the render backend 'vulkan' cannot run (REASON); the render backend 'gl' (OPENGL) is used instead (ask for one with -Dgale.backend=NAME to refuse any replacement)`; none can run: `No render backend can run: ...` listing every reason |
| `-Dgale.backend=NAME` | that one | no fallback: `Gale.run` throws a `GaleStartException`: `Can not allocate the interface of the GUI: The render backend 'vulkan' (-Dgale.backend) cannot run, and no other is taken in its place: REASON` |

- Since R6bis (2026-12-13) Vulkan (priority 200) is probed first and `gl` (100) is the automatic fallback; the editors and any
  application that must stay in OpenGL set `gale.backend=gl` when the property is absent, before `Gale.run`
  (`if (System.getProperty(Backends.BACKEND_PROPERTY, "").isBlank()) System.setProperty(Backends.BACKEND_PROPERTY, "gl")`; a blank value counts
  as absent, like `Backends` reads it), so a command line still wins.
- **Cost of the probe.** Every default start makes two Vulkan instances: the probe (an instance with no surface extension, the device choice,
  destroyed at once) and the one `create` builds with the extensions of the window and its surface. They are not shared: the surface
  extensions are an input of the second, and the physical devices of an instance cannot be used with another. The probe is what
  lets the choice fall back to OpenGL before any window exists, so it stays; the price is one more instance creation and device
  enumeration per start, not measured here (a cache of the probe's result was not built: it would hold handles of a dead instance).
- **A native crash in the probe** (a broken layer or ICD that segfaults in `vkCreateInstance`) kills the start before a window opens, and
  the session marker has no backend yet. `HsErrSummary.advice` takes a crash in `libvulkan*` or `libvk_*` for Vulkan's even then: the
  next start says `play with the OpenGL backend (--backend=gl)` (`-Dgale.backend=gl` by default, or the hint of the application).
- **Never a software device by default.** A backend that can run but whose device would be the processor (Vulkan with lavapipe or
  llvmpipe alone: a device of type CPU, or a software name, the rule of `RenderReport.software()`) is **put aside** by the default
  choice (`RenderBackendProvider.unsuitableByDefault()`, called after the probe; `VkBackendProvider.softwareReason`): the next
  backend is taken, with **one** `WARN` line of `Backends`: `the render backend 'vulkan' is not taken by default (the Vulkan
  device it would take is a software one (llvmpipe (LLVM 21.1.8, 256 bits), cpu): the processor would draw every frame; ask for it
  with -Dgale.backend=vulkan (or -Dgale.vk.device=cpu) to run on it); the render backend 'gl' (OPENGL) is used instead (ask for one with
  -Dgale.backend=NAME to refuse any replacement)`. It is taken after all when no other backend can run (no `gale-gl` on the class
  path, OpenGL cannot show the window asked, or cannot run). **Taken without a word** with `-Dgale.backend=vulkan` (the checks that
  run on lavapipe name it) and when the device is asked for (`-Dgale.vk.device=cpu`, `llvmpipe`, an index): a device asked for is wanted.
  A real GPU (discrete, integrated, virtual) is never put aside: the order of the device choice puts it before the CPU one.
  With `-Dgale.window=headless` (which shows Vulkan only) and lavapipe alone, Vulkan is taken **without a word**: OpenGL was never a
  candidate for that window, so there is nothing to announce (`Backends.chooseByPriority` leaves out the backends the window refuses
  when the one put aside is taken after all).
  **The probe chooses the device without a surface, `create` among those that present to the window's:** a real GPU that cannot present
  there, with lavapipe that can, would end on the software device. `VkBackendProvider.presentationReason` stops that start (no
  fallback is possible once the window is open): an `ERROR` of `WindowContext`, the application stops with status 1, and the message tells to use
  `-Dgale.backend=gl` (or `-Dgale.backend=vulkan`, `-Dgale.vk.device=cpu`, to accept the software device). It does not apply when the
  backend or the device was named.
- **The window and the backend agree** (`Backends`, tests in `BackendsTest`): a window pinned that shows one API only makes the default
  choice skip the backend of the other (the one line above names the window), and so does the **preference** of the application
  (quietly, a `DEBUG` line: the application wants that window), unless the backend that window shows is not on the class path. Since
  S5.6 only `headless` is such a window (Vulkan off screen, the null backend), the tests use a fake one. `-Dgale.window=awt` is refused
  whatever the backend (message above, nothing probed); a **preference** for `awt` (`setPreferredWindow("awt")`, no rupture) is an unknown name:
  one `WARN` (`is unknown (available ...)`), the default window is taken. With the
  preference for `sdl`, a failing SDL3 (missing, no display) leaves Vulkan and OpenGL without a window: the choice is refused with the
  reasons (SDL3 named); and an `sdl` window that passes its probe but fails to open (`SDL_CreateWindow`) gives `gl` in a new `sdl` window with **one** `WARN`
  of `WindowContext` (`the window 'sdl' failed to open (...); the window 'sdl' (OPENGL) is used instead, with the render
  backend 'gl' in place of 'vulkan'` (a new SDL3 window, since S5.4): `Selection.fallbackBackend()`, for a window taken for the preference **or by default** (an
  application that asks nothing, the samples of ewol and ege, gets Vulkan in SDL and an OpenGL fallback behind it) and a default
  backend; a window or a backend named has none). `headless` stays never the default window of Vulkan (`-Dgale.window=headless`
  asks for it).
- The window is checked **before** the probe: a candidate whose API the window asked cannot show, or that has no default window
  (Vulkan without SDL3, or without a display), is skipped without a probe and announced like the others (`the window 'sdl' cannot
  open (SDL3 cannot initialise its video (...))`). A backend named with `-Dgale.backend` and a window that cannot show it is
  refused without a probe.
- With `-Dgale.window=sdl` named, nothing is probed: the failure comes at the opening (`SDL_Init(SDL_INIT_VIDEO) failed: ...`).
- Only what the probe sees without a surface falls back, **and a preferred window that fails to open** (next bullet). A window that
  cannot present, a device lost at the start, stops the application (`stop(1)`), the error naming the other windows that show the API
  (`-Dgale.window=headless opens another window`, when one does).
- **The preference of the application** (lot S1.7, `GaleApplication.setPreferredWindow(NAME)` before `Gale.run`): used only when no
  `-Dgale.window` is given (the property keeps its meaning for whoever passes it: named, the window is refused or opened as
  asked, never replaced). The window it names is taken for a backend when it shows the API of the backend **and** its probe
  (`WindowBackendProvider.unavailable(api)`: SDL3 absent, no display, the wrong thread on macOS) says nothing. Else the default
  window of the API is taken, and **one** `WARN` line of `org.atriasoft.gale.context.Backends` says why. Since S5.6 SDL3 is the only default window, so a preferred window that cannot open gives
  no replacement: the choice is refused with the reasons (SDL3 named) unless a backend below has another default window. The same line, with the replacement named, exists
  for an unknown name: `the preferred window 'awt' is unknown (available sdl, headless); the window 'sdl' (VULKAN) is used instead (ask for one with -Dgale.window=NAME to refuse any replacement)`.
  When a backend was skipped too, both go in the same line (one per start), and the reason of the window is said once (the second
  mention reads `for the reason given above`). An unknown name does the same (`is unknown (available ...)`).
- **A preferred window that passes its probe and then fails to open** (`SDL_CreateWindow` refused, no OpenGL 4.5 context through SDL's
  EGL or GLX: the probe only initialises the video): `WindowContext.create` closes it and opens a new window of the next backend with **one**
  `WARN` of `org.atriasoft.gale.context.WindowContext` that gives the reason (`the window 'sdl' failed to open (...); the window
  'sdl' (OPENGL) is used instead, with the render backend 'gl' in place of 'vulkan'`; the window-to-window fallback of lot S1.7 went with the AWT window: there is no other window to open). This is possible because the window opens before any render device or resource exists, so only the
  window itself is to give back: `SdlWindow.open` destroys its window and context, quits the video (`SDL_QuitSubSystem`) and, for the last
  window, SDL itself (`Sdl.windowClosed`), and no OpenGL device exists yet (its functions are a table of the device, no global state since S5.8: the
  loader `GlContextLoader` of SDL_S1.md section 7 is gone); the failed context also gives the thread its name and
  the static context back. The choice carries the window to fall back to (`Backends.Selection.fallback()`, set only with `fallbackBackend`), only for a window taken
  **for the preference or by default**: a window pinned by `-Dgale.window` (or the `--window` of a game that sets it) has none, and fails with its reason.
  Not covered, on purpose: a failure **after** the window is open (the render device of the
  surface, a lost device): the loop already runs and the device is an object of that window, so there is no clean retry; it stops the
  application with a message that names the other windows when there are some, and the game's crash report advises another backend (`--backend=gl`).
- A preference given after `Gale.run` chose the window (`Gale.setPreferredWindow`, `GaleApplication.setPreferredWindow`) cannot count
  for that run: one `WARN` of `WindowIdentity` says so. The preference of the application comes before the static one, and both reach
  `Backends.select` (`WindowContextFallbackTest`).
  A preferred window that cannot show the API of the backend at all (SDL for the null backend, or before S1.4 for OpenGL) is
  not a failure of the machine: the default window of the API is taken without a warning (a `DEBUG` line). An application that
  asks nothing gets the default window of the backend it takes: SDL3 for Vulkan and for OpenGL (since S5.4; the editors and the labs no longer pin `gl`).
- The chain since R6bis, for an application that prefers `sdl` (dementia): `vulkan` + `sdl`, then `gl` + `sdl` (Vulkan cannot run, or only
  on a software device), then, when the window fails to open after its probe, `gl` in a new `sdl` window (`Selection.fallbackBackend()`, with `fallback` the
  provider of the window that failed); with SDL3 missing or without video no window is a default of either API and the choice is refused with
  the reason (since S5.6 there is no other window; before, the chain ended with `gl` + `awt`). The backend fallback announces the first step.
- `BackendsTest` makes the choice with fake providers (the `sdl` window is a fake there): `mvn test` never loads `libvulkan` or SDL3.
  `tools/vk-fallback-check.sh` runs the cases with the real probe.

#### The platform (lot S2)

`Gale.run` opens the platform of the process **before** the window and the render device (`Platforms.open()`: the platforms
are `platform.PlatformProvider`s found by `ServiceLoader`, the choice of `Backends`' model, doc/PLATFORM_S2.md), writes one `INFO` line
(`Platform: null`, or `Platform: NAME (form factor F, language L)`: never the name of the user), and closes it in
`operatingSystemShutdown` after `onDestroy`. `Gale.platform()` gives it to the application (never null, never throws; it opens nothing: the null platform before
`Gale.run` opened one, and after the end). The loop pumps it **once per turn, on its own thread, just before `onRegenerateDisplay`**: the queued writes are applied in
order, the platform reads its callbacks, the listeners (`Platform.onOverlay`) are told. While the overlay of the platform is open
gale draws an image each turn (`needRedraw`, no widget laid out again).

| | The platform can open | It cannot |
|---|---|---|
| no `-Dgale.platform` | the highest priority | the next one, down to the null platform, and **one** `WARN` line of `org.atriasoft.gale.platform.Platforms` when something other than the null platform was passed over (`Platform: steam unavailable (REASON), the game runs without it`) |
| `-Dgale.platform=NAME` | that one | no fallback: `Gale.run` throws a `GaleStartException` (`Can not open the platform: ...`); a known name whose module is missing names the module to add at runtime scope (`steam`: `org.atriasoft:gale-steam`) |

A provider that cannot be loaded at all (a class missing, a constructor that throws: `ServiceConfigurationError`) is skipped with one `WARN` line
giving the reason (`Platform: provider CLASS is skipped (REASON)`) and the choice goes on; with `-Dgale.platform=NAME` it is not skipped when it is
the one named (or when the failing entry cannot be told), `Gale.run` throws the `GaleStartException` as above.

A platform that fails on the way (an exception of any call) gives **one** `WARN` line and the null platform takes over for the rest of
the process (`GuardedPlatform`); the listeners are told the overlay closed. `PlatformsTest`, `GuardedPlatformTest`, `NullPlatformTest`
and `RecordingPlatformTest` (module `gale`, fake providers) and `PlatformLoopTest` (module `gale-null`) check it without any library.

#### The Vulkan backend

`-Dgale.backend=vulkan`, shown by default in the SDL3 window when SDL3 is installed, or off screen with `-Dgale.window=headless`
(its `VulkanSurface` makes no `VkSurfaceKHR`). In both the window is a pair of images of the device (BGRA8 and DEPTH24, 4
samples by default), read by `Frame.captureWindow`; the SDL3 window presents it at each frame close. The provider makes an instance
and a device of its own (`-Dgale.debug`, `-Dgale.vk.device`). Programs are native only (`#version 450`; a legacy program throws a
`RenderException` that points to `doc/SHADER_LINT.md`). A pass draws, copies and blits, and the textures are read back; the
application draws through the render API on every backend (the OpenGL facade is deleted, lot R4.6h).
Captures are delivered late (once the GPU ran the frame): by the next `beginFrame`, and before `onDestroy` at the latest
(`RenderDevice.flushCaptures`). The window as the target of a blit needs 1 sample (`-Dgale.vk.windowSamples=1`; the default window
has 4: draw a full-window pass instead).

**Pipeline cache** (Vulkan only; GL and null ignore all of it): the compiled pipelines are kept on disk, in
`<folder>/<pipelineCacheUUID>.bin`, read back when the device makes its first pipeline (a file of another device or driver, or of
more than 64 MiB, is ignored and written anew), written at the end of a frame once 64 pipelines were made since the last write (the
data copied on the render thread, the file written by a background thread, never inside a pass) and at `close()`, through a
temporary file and an atomic rename. A folder that is not a valid path turns the cache off (logged once), and `<uuid>.bin*.tmp`
files older than an hour are deleted when it is opened. A cache that cannot be read or written costs only time: it is logged,
never thrown. The folder, the first that applies:

| Where | Value |
|---|---|
| `-Dgale.vk.pipelineCache` | `off` (any case): no cache at all, nothing read or written (the checks run so); any other value: the folder |
| `Gale.setPipelineCacheDirectory(Path)` (or `render.RenderSettings.setPipelineCacheDirectory`), before `Gale.run` | a folder of the application (a game under Steam keeps its own); `null`: the platform's |
| the platform | Linux `$XDG_CACHE_HOME/atriasoft/gale/vulkan` (when absolute, else `~/.cache/...`); Windows `%LOCALAPPDATA%\atriasoft\gale\vulkan` (else `home\AppData\Local\...`); macOS `~/Library/Caches/atriasoft/gale/vulkan`; no cache without a home |

**Pipelines made ahead** (`RenderDevice.prepare(Pipeline, PassFormats)`): a `VkPipeline` depends on the formats of the pass, so
it is made at the first draw in such a pass, which waits for it (some milliseconds on a cold cache, more with a large shader). An
application that knows its passes asks for them before: as it makes a pipeline, for the window
(`PassFormats.of(frame.window())`) and for its own targets. The compilation runs on one of the daemon threads
`gale-vk-pipelines` (4 at most, ended after 5 idle seconds); `prepare` returns at once. The first draw takes what is made, waits if
it is being made, and makes it itself if no thread has begun, so to prepare late costs nothing. What was prepared and never drawn is
destroyed with its program. OpenGL and null do nothing: the drivers of OpenGL make their variants at the draw and offer no way to ask.

**Native functions linked ahead** (`Gale.prepare()`): Java makes the code of a call at its first function of a given C signature, some
milliseconds each, about forty for Vulkan. `VkLinking` makes them on 4 daemon threads at most, from the Vulkan probe on, or from
`Gale.prepare()` when the application calls it first in its `main`. `tools/vk-start-bench.sh` measures both ways.

**Vertical sync** (`GaleApplication.setVsync(boolean)`, `isVsync()`; decision V11 of `RENDER_VULKAN.md`): a setting of the
application, off by default (editors, checks; a game turns it on in its own options; dementia does, its option 0 turns it off).
Set before `Gale.run`, the window opens with it; set after, it changes at once (posted to the GUI thread,
`WindowBackend.setVsync`). `-Dgale.vsync=true|false` forces it whatever the application asks.

- OpenGL: the swap interval (1 or 0) of the context, set by `SDL_GL_SetSwapInterval` (`GlPresenter`) when the context is made and at the
  next frame after a change; a driver without swap control (Xvfb) keeps its default, one `DEBUG` line. (The per-platform code of the AWT
  canvas, `GlSwapInterval`: `GLX_EXT/MESA/SGI_swap_control`, `WGL_EXT_swap_control`, `kCGLCPSwapInterval`, was removed by S5.6.)
- Vulkan: the present mode (`FIFO` with, `MAILBOX` else `IMMEDIATE` else `FIFO` without), the swapchain made again at the next
  frame close. The headless window keeps the setting and presents nothing.

```java
application.setVsync(true);   // before Gale.run: the window opens with it; after: changed at the next frame
```

**Icon and class of the window** (lot U5; `Gale.setIcon(Uri)`, `Gale.setApplicationName(String)`, `GaleApplication.setIcon(Uri)`;
`window.WindowIdentity`, `window.WindowIcons`): what the window manager shows of the application.
Both are static and called before `Gale.run`, because the window opens before the application's `onCreate` (`WindowConfig` now carries
`applicationName` and `icons`, the old constructors stay). `GaleApplication.setIcon` before the run is the same as `Gale.setIcon`; after
it, it replaces the icon of the open window (`WindowBackend.setIcons`, a no-op by default; an empty list, from `setIcon(null)` or a
file that fails, gives back the default icon). The two values belong to one run: `WindowIdentity.clear()` forgets them when a run
that ended on the calling thread (headless) returns, so a later run in the same JVM does not inherit them.
A window that shows no icon (`WindowBackend.usesIcons()` false: headless) never has the file read, so it does not pay for
batik. The first icon is rendered before the window opens; a change while it runs is rendered by a worker thread (`galeIcons`,
daemon, one thread so the changes arrive in order) and handed to the window on the GUI thread.

- Icon: an SVG (drawn by the imageio-batik reader at each size, not scaled from one bitmap) or a raster (PNG...; halved then
  bilinear, centred in a transparent square, never enlarged: a 64 px file gives 16, 32, 48 and 64). The sizes are 16, 32, 48, 64, 128 and
  256 (`WindowIcons.SIZES`). A file that cannot be read, or that batik fails on (a `LinkageError`, a stack overflow), gives no icon and one `WARN`: an icon never stops `Gale.run`.
  The SDL3 window sets it by `SDL_SetWindowIcon` (the first size as the base, the others as alternate images for high density screens, `SDL_AddSurfaceAlternateImage`; ARGB pixels); the headless window ignores it.
- Class (X11 `WM_CLASS`, what a taskbar and a launcher group the windows by; the `.desktop` file names it as `StartupWMClass`):
  the SDL3 window gives the name to SDL as `SDL_HINT_APP_ID` (`SDL_APP_ID`) before `SDL_Init`, beside the hint that keeps the JVM's signal handlers: SDL uses it as the class of an
  X11 window and the app id of a Wayland one; it needs no option of the JVM. (The AWT window set the private field `sun.awt.X11.XToolkit.awtAppClassName` by reflection, which
  needed `--add-opens java.desktop/sun.awt.X11=ALL-UNNAMED` on the command line: that option is useless since S5.6.)

**The SDL3 window** (`-Dgale.window=sdl`, lot R6.7; `window.sdl`): SDL3 3.2 or later from the system (`libSDL3.so.0`, or the file of `-Dgale.sdl.library`;
`SDL3.dll`, `libSDL3.0.dylib`), bound by hand through FFM, loaded when Vulkan or OpenGL asks for its default window (since S5.4 it is the default of both) or `sdl` is named. It shows Vulkan: a window `SDL_WINDOW_VULKAN | SDL_WINDOW_RESIZABLE` of the size asked, placed where asked
(else where the window system puts it), its loop on the thread of `Gale.run` (`SdlLoop`, lot S1.3): a turn that drew waits for the rest
of its frame budget (the frame limit, "Frame Rate Control": `display` by default, 16.67 ms for a fixed 60: the pacing the AWT window had, so a loop that asks a redraw each turn does not run at 100 % of a
core; no budget at all, the next frame at once, when the limit is `unlimited` and the window presents; a limit that follows the display takes the refresh period as its budget, so the floor below applies to it, counted from the start of the frame), scheduled absolutely (no drift: 60.0 images a second on average), and serves each event as it arrives; with the vsync on (a FIFO
present, an OpenGL swap interval the context says it has) and a target at or above the display's refresh rate (SDL says it) the loop waits only for a
**floor**, until 1.5 ms before the end of its budget: a swap that really blocks has spent it already, so nothing is waited on top of it, and a swap that returns
at once (GLX gives back the interval asked whatever Mesa's `vblank_mode=0`, `__GL_SYNC_TO_VBLANK=0` or a compositor do) cannot make the loop free-run at 100 % of
a core, it keeps to the target rate (a limit that follows the display included: a driver that reports a swap interval of 1 and does not block, Mesa `vblank_mode=0`, NVIDIA sync off, still gets 60 images a second at most on a 60 Hz display, not thousands); a lower target, a faster
display, the vsync off or a display of unknown rate keep the whole wait; a turn that drew nothing waits for an event 10 ms at most. An action
posted to the GUI queue from another thread (`WindowBackend.wakeUp`, one event of SDL's own type for all the posts) ends either wait at once. It follows the closing (`onKillDemand`), the size in pixels (`resized`), the moves, the
minimisation (nothing is presented while minimised, the frames are still drawn and submitted) and what asks to draw again (exposed,
restored). Title, size and position change at run time. Its inputs (lot S1.2, doc/SDL_S1.md) reach the application as the AWT window's did: keys,
text, pointer, wheel, enter, leave and focus go through `SdlInput`; the character of a key is `SDL_GetKeyFromScancode` (never the
key code of the event); `keyboardShow()` / `keyboardHide()` are `SDL_StartTextInput` / `SDL_StopTextInput` (dead keys, input
methods); `grabPointerEvents` is SDL's relative mouse mode (raw deltas, a refusal is one `WARN` and the pointer stays free).
**OpenGL (lot S1.4, doc/SDL_S1.md section 2.9 and the S1.4 facts)**: `-Dgale.window=sdl -Dgale.backend=gl` plays the OpenGL
backend in the SDL window, with no Swing nor EDT. The window is `SDL_WINDOW_OPENGL | SDL_WINDOW_RESIZABLE`, with the attributes of the former AWT canvas (8 bits per colour
channel and **no alpha**, 24 of depth, double buffer, a compatibility profile: the legacy shaders have no `#version`) and `-Dgale.gl.samples`
samples (4); where no visual has them SDL refuses the window, which is made again with none. The context (`SDL_GL_CreateContext`) is current on the thread of the
loop, the thread that opened the window; `render.gl` loads its functions through `SDL_GL_GetProcAddress` (`GlContextSurface.procAddress`, into the `GlFunctions` table of each `GlDevice`: no state of the process to undo when the window closes, since S5.8); the window
sets `SDL_GL_SetSwapInterval` before a frame when the vertical sync setting changed (a best effort: Xvfb has no swap control, one `DEBUG` line, the budget of the loop holds the frame
rate) and swaps after a frame that drew (`GlPresenter`). The context is destroyed before the window. The window is the default of OpenGL since S5.4, and the only window since S5.6.
Full screen is `SDL_SetWindowFullscreen` without a mode (borderless, at the size of the desktop; `GaleContext.setFullScreen`, lot S4.7; `GaleContext.getFullScreen()` follows what the window reports, a refusal leaves it as it was); the monitors (lot S5.1): the window is made `SDL_WINDOW_HIDDEN`, placed (`SDL_SetWindowPosition` with the position asked, or `SDL_WINDOWPOS_CENTERED_DISPLAY` of the monitor asked, else of the primary display), then `SDL_ShowWindow`; `monitors()` is `SDL_GetDisplays` (primary first, `SDL_GetDisplayBounds`, `SDL_GetDisplayName`), read again at each `SDL_EVENT_DISPLAY_*`; `SDL_EVENT_WINDOW_DISPLAY_CHANGED` calls `monitorChanged`. The screen saver follows `GaleApplication.setScreenSaverAllowed` (`SDL_EnableScreenSaver`/`SDL_DisableScreenSaver` after `SDL_Init`). Text clipboard and drops of other programs: doc/API.md. SDL's signal handlers are off (`SDL_HINT_NO_SIGNAL_HANDLERS`):
Ctrl+C ends the JVM as usual. When the last window closes, `SDL_Quit` is called. The device presents through a swapchain made at
the first frame close and made again when the window is resized, the vertical sync changes or the presentation engine says it is out
of date (`B8G8R8A8_UNORM`, `minImageCount + 1` images, opaque). **macOS (untested): SDL's video must run on the main thread of the
process** (Cocoa aborts the process otherwise): the JVM runs `main` on another thread unless it is started with
`-XstartOnFirstThread`, and `Gale.run` must be called from `main`; on another thread the choice skips `sdl` and the opening throws a
`RenderException` that names the option (`pthread_main_np` tells). Windows and Linux have no such rule. On a real screen the check
is by hand, `render.vk.VkWindowDemo` of the test sources (the command is in the R6.7 facts of `RENDER_VULKAN.md`).

#### The OpenGL window and device

A grabbed pointer (`grabPointer(true)`, SDL's relative mouse mode) is sent as the position `(-dx, +dy)` of the raw deltas, as the AWT window
did with a `Robot` (`SdlInput`): **the first motion that follows the grab, and the first one that follows the return of the focus while
grabbed, is dropped** (the jump of the pointer to the centre of the window, not a move of the aim; the DEBUG line says `Motion dropped, the
recentring of the pointer`); a grab already taken does not arm the drop again, and a release disarms it. **A grabbed window without the focus ignores its
motions**, and **while grabbed, the pointer entering or leaving the window sends nothing** (`SdlInput.enter/leave` too): that position is
absolute, ewol turns it into a move, and the aim reads a move as a delta, and ewol's leave releases its grab of the events. Nothing is sent
rather than a delta from the centre: the aim never moves by more than the real motion.

The render device is made each time
the surface gets a context (`FrameDriver.surfaceCreated`, before the first `updateContext` of the resources); below OpenGL 4.5 (or
with fewer than 32 combined texture units) the application logs the reason, with the OpenGL version and engine found, stops with
code 1 and draws nothing in the meantime. A context that is lost (a surface made anew) makes the old device abandoned
(no OpenGL call) before a new one is made.

**OpenGL checks.** `-Dgale.debug=true` (alias `-Dgale.glDebug=true`, or a debug context) turns on the checks of the OpenGL device that cost a synchronisation
of the driver: the OpenGL errors left before each creation are drained and the creation is checked, and objects get a
label (`glObjectLabel`). A release run does none of it.

**OpenGL debug output (lot S5.9).** Under `-Dgale.debug=true` the SDL window asks a debug context (`SDL_GL_CONTEXT_FLAGS` = `SDL_GL_CONTEXT_DEBUG_FLAG`, set with the
other attributes before the context is made; the window reads `DebugSetting` and knows nothing of the OpenGL backend, which sees the context's flag in
`GL_CONTEXT_FLAGS`; the log line `SDL OpenGL context: ...` ends with `debug context`), and the `GlDevice` turns `GL_DEBUG_OUTPUT` and `GL_DEBUG_OUTPUT_SYNCHRONOUS` on and
sets `glDebugMessageCallback` on an upcall stub (`GlDebugOutput`; the counterpart of `VkDebugMessenger`). The driver calls it on the thread of the faulty call, so the Java stack
logged with each message names the API call. High-severity messages are logged as errors (with that stack), medium ones as warnings, low ones at `debug`, notifications at `trace`;
a message repeated (same source, type and id) is logged 3 times then only counted. The message is followed by the label of an object it names by number
(`program 3` -> `[program 3 = "ui program"]`; the drivers differ on which calls name their object) and by the open debug groups. The counts per severity are
`GlDevice.debugOutput()` (`highCount`, `mediumCount`, `lowCount`, `notificationCount`, `errorCount`, `problems()`, `summary()`) and a line `OpenGL debug output: N high, ...` is logged when
the device closes. In debug the device links **no** critical call (the driver may call back during any call; `-Dgale.gl.critical=true` is then ignored), and a second device on a context that
has a callback leaves it to the first (one callback per context: the second logs at INFO that the output belongs to the first, and loses it when the first closes; a critical table requested on such a context falls back to ordinary calls, with a WARN). The stub's memory is freed only when the callback was reset on the render thread; after an `abandon` or from another thread it is left allocated (a few bytes). Without the property the context has no debug flag and no callback is set: the pixels and the calls are those of a release run.

There is no mode to set: the facade (`backend3d.FacadeMode`) is deleted with the rest of it (lot R4.6h of
`doc/RENDER_R4_EDITORS.md`). A test that drives a `GaleContext` or a `WindowContext` by hand needs no guard.

### Render Loop

The loop belongs to the window (`WindowBackend.run(FrameDriver)`). The SDL3 window (`SdlLoop`) and the headless one run a
frame-rate-limited event loop on the thread of `Gale.run`, which returns the exit code (the AWT window ran on the Swing EDT and ended the
process itself: removed by S5.6). One turn:

1. **Process events** — drain all pending GUI events (`processEventsGui()`)
2. **Render** — `surface.render()` (the canvas' `paintGL()`) reports a new size of the canvas, then calls `operatingSystemDraw(false)` (only draws if `needRedraw` flag is set) and `swapBuffers()` when it drew
3. **Process post-render events** — handle events that arrived during rendering
4. **Sleep** — wait for remaining frame budget to maintain the frame limit (no wait after a frame that drew when the limit has no sleep: "Frame Rate Control")

The headless window runs the same steps on the thread that called `Gale.run` (no pacing while the application asks a
redraw, a wait of one frame time otherwise) until the application stops; then `Gale.run` returns its exit code without
ending the process (the thread gets its name back and the static context is cleared; an error while closing gives -1 and goes to
the uncaught exception handler). With `-Dgale.backend=null` an application runs in `mvn test` (`HeadlessApiCheckTest`), .

The `operatingSystemDraw()` call internally:
1. Processes async message queue; when the application runs, pumps the platform (`Platforms.pump()`) and calls `onRegenerateDisplay`; an open overlay of the platform counts as a request to draw
2. Marks the render thread (`ResourceManager.enterRenderThread`)
3. When something must be redrawn, begins a frame of the render device (`GaleContext.getFrame()`; the window size first
   when it changed): the clean-ups of the resources released two frames before run there
4. Updates resources via `ResourceManager.updateContext()`
5. Calls `application.onDraw()`
6. Flushes OpenGL, asks the frame for a capture if one is pending (`FrameCapture`), closes the frame (after every draw)
7. Cleans removed resources
8. Leaves the render thread (`leaveRenderThread`)

The frame of the device (`GaleContext.getFrame()`) is closed after every draw (try-with-resources): an exception
of `onDraw` still sets the fence. `beginFrame` waits for the frame two before it (fence); it
runs under the message lock like `updateContext` did. The deferred destruction (`RenderDevice.destroyLater`, `deferDestruction`)
advances with the frames begun, never with the time.

A frame that draws nothing (no redraw needed) opens no frame of the device: the deferred clean-ups advance with the frames
drawn only, so a skipped frame frees nothing (an idle application keeps what it released until its next redraw).
A canvas that is removed and added again to its window makes a new OpenGL context: the backend abandons the device of the
dead one (`operatingSystemOpenGlContextDestroy()`, no OpenGL call) before it makes a new device.

### Frame Rate Control

```java
GaleContext context = ...;
context.setFrameLimit(FrameLimit.display());    // default: follow the display
context.setFrameLimit(FrameLimit.unlimited());  // no sleep at all
context.setFrameLimit(FrameLimit.fixed(120));   // 120 images a second
context.setTargetFps(60);                       // = setFrameLimit(FrameLimit.fixed(60)): the editors' call
FrameLimit limit = context.getFrameLimit();
int fps = context.getTargetFps();               // effective: the fixed rate, else the rate the frames follow (display, or 60)
long frameMs = context.getTargetFrameTimeMs();  // the same in ms (at least 1)
```

The frame limit (`FrameLimit`, any thread, default `display`) says what the loop sleeps to; it is read at each frame, and **follows the state of
the device**: the vertical sync (`setVsync`, also at run time) and the refresh rate of the display (`WindowBackend.displayHertz()`, read when
the device is made, when the application changes the vsync, when the window reports another monitor and then once a second, so a window moved to
another display follows it.

| Limit | Vsync on | Vsync off |
|---|---|---|
| `display` (default) | **no sleep limiter**: the present (FIFO swapchain, swap interval) paces the loop at the refresh rate; a sleep at the display's rate would miss blanks and hold frames two or three blanks (60 on a 165 Hz display). The loop keeps only the **floor** (1.5 ms before the end of a refresh period, from the start of the frame): a swap that blocks has spent it, a swap that returns at once is held to the period instead of free-running | sleeps to the refresh period of the display, 60 images a second when it does not say it |
| `unlimited` | no sleep limiter; the vsync still paces | no sleep limiter |
| `fixed(N)` (`setTargetFps(N)`, 1-1000) | sleeps to N images a second | sleeps to N images a second |

`display` with the vsync on and a display of **unknown** rate keeps the 60 images a second (nothing proves the present paces). The SDL
window keeps its own limit at the frame time (the refresh period, else 60) when the limit follows the display and the present is not reported
to block: an OpenGL swap that did not take the interval (`SdlLoop.paceBudget`). Whatever the limit (`unlimited` included), a window that presents nothing (SDL minimised)
waits the frame time, so that the loop never spins. A loop with no sleep limiter that drew and presents goes on to the next frame at once (after
the floor above when it follows the display); one that drew nothing still waits one frame time
(`FrameDriver.frameTimeNanos()`, never 0: the limit's sleep, else the refresh period of the display, else 60) for an event. An application that
calls `setTargetFps` (the editors) has a fixed limit, as before; one that never calls it follows the display.

Where the sleep is: `FrameDriver.paceNanos()` (0 for none; `GaleContext.framePaceNanos()`), used by `SdlLoop` and the headless loop. The
sleep is scheduled absolutely, then (SDL window), with the vsync on, a fixed limit at or above the refresh rate waits only for a floor (below).
Events are processed in batches before each frame, preventing event accumulation during drag operations.

### Diagnostics: why it crashes, why it lags

Package `org.atriasoft.gale.diag` of the base module, for every application of gale (the game, the editors). Its lines start with a
few stable prefixes, one subject each, so that `grep` finds them in a journal:

| Prefix | Level | When | What |
|---|---|---|---|
| `System:` | INFO | `Gale.run`, before the window (`Diagnostics.logSystem`) | two lines: the distribution (`/etc/os-release` `PRETTY_NAME`), the kernel and the architecture, the model of the processor and its threads, the memory; Java, its vendor and VM, the largest heap, the garbage collectors (`SystemProbe`) |
| `Power:` | INFO | same | on AC or on battery (`/sys/class/power_supply`, the batteries of devices such as a mouse left out), the platform profile (`/sys/firmware/acpi/platform_profile`), the governor, the frequency driver and the energy preference of the processor (`PowerState`) |
| `Session:` | INFO | the first render device (`Diagnostics.renderReady`, from `WindowContext`) | `XDG_SESSION_TYPE` (`wayland (XWayland)` when the window is an X11 client: SDL's video driver is `x11`), `XDG_CURRENT_DESKTOP` (as short words), the window: SDL's version and video driver, or AWT's toolkit, the refresh rate and the scale of the display (`WindowBackend.describe()`) |
| `Render:` | INFO | each render device made | the backend, the device and its type, the driver and its version (Vulkan: `driverName` and `driverInfo` of `VkPhysicalDeviceVulkan12Properties`, `Mesa 26.3.1`; OpenGL: `GL_RENDERER`, `GL_VENDOR`, `GL_VERSION`), the API version, validation or debug output, the vertical sync then (`Render: vsync on (the application changed it)` when it changes later); under Vulkan a second line: the optional features and the extensions enabled, the driver workarounds (`mesa-16948` on RADV only: another driver that has `VK_EXT_extended_dynamic_state` just lists it) (`RenderDevice.report()`, a `RenderReport`). The present mode stays on the line `Vulkan swapchain WxH, N images, MODE (vsync ...)` |
| `Advice:` | WARN | after `Power:` and `Render:` | one line per thing that makes it slow or crash, with what to do (`PowerState.advice`, `RenderAdvice`): a software device (a device of type CPU, or llvmpipe, lavapipe, softpipe, swrast in its name) with the package that likely misses for the card of `/sys/class/drm` (AMD: `vulkan-radeon` or `mesa-vulkan-drivers`; Intel: `vulkan-intel`; NVIDIA: `nvidia-utils` or the driver of the distribution; the variables that force a software driver, `VK_DRIVER_FILES`, `LIBGL_ALWAYS_SOFTWARE`...), and under Vulkan the OpenGL backend; a driver of the table `RenderAdvice.KNOWN_ISSUES` (first entry: RADV of Mesa 26.3.0 and 26.3.1, Mesa issue 16948, whether gale's workaround `mesa-16948` is on); the battery, a power saver profile or energy preference, the `powersave` governor of a passive frequency driver; the validation layer or the debug output. A software device in a window off screen (headless, SDL's `offscreen`), or with `-Dgale.diag.softwareExpected=true`, is said at INFO |
| `Perf:` | INFO in a match, DEBUG in the menus (`-Dgale.diag.perf`) | every 10 s with frames drawn, at a change of activity, and `Perf: session` at the end (INFO) | the activity, the frames, the frame rate and its target (the effective one: `target 60`, `target 165 (display)`, `target unlimited`; and the vertical sync with the display's rate when it is on), the frame time p50 / p95 / p99 / max, the hitches (frames over twice the frame budget, at least 33.3 ms and at most 50 ms), the time per frame of the game (`onRegenerateDisplay`: the game and the layout), of the draw (the frame of the device, `onDraw`, the submission: CPU only), of the GPU wait, of the GC pauses and of the compilations, the shaders compiled, the swapchains made again, and a verdict (`FramePerf`) |
| `Hitch:` | as `Perf:` | a frame over 100 ms, at most one a second and five per window (the `Perf:` line counts the others) | its time, its biggest part, the split |
| `Crash:` | WARN | the next start, when the application checks (`LastSession.check`) | the session that did not end cleanly (its `SessionMarker`: pid, start, version, backend, device, driver), and when the JVM wrote `hs_err_pid<PID>.log` its signal, problematic frame, thread and first Java frames (`HsErrSummary`), then the advice; the file is named `~/...` under the home folder (compared by real path, so a home behind a symbolic link is one) and by its file name alone anywhere else (`/run/media/<user>/...`, a mount, the temporary folder): no line of the journal holds a path outside the home folder |

What `FramePerf` measures: `GaleContext` marks each turn of the loop (`turnBegin`, with the frame budget `frameBudgetNanos()`: the sleep of the frame limit, else the refresh period of the display),
the update and the draw; the backends report the time they block (`gpuWait`): `VulkanDevice.awaitTimeline` (the fence of a
frame), `vkAcquireNextImageKHR`, `vkQueuePresentKHR`, OpenGL's swap (`GlPresenter`); the
compilations (`compiled`): `VkPipelines` (`vkCreateGraphicsPipelines`) and `GlDevice.loadProgram`; the swapchains made again
(`swapchainRecreated`). The GC pauses are the deltas of the `GarbageCollectorMXBean`s that count pauses (those named `Pauses`
when there are, else all but the concurrent ones). A frame is closed at the next turn, so the swap after it is its own; a turn
that draws nothing is no frame. The GPU waits and the compilations inside the update or the draw are taken out of them. Render
thread only (a call of another thread is ignored); no allocation per frame: primitive arrays, sorted in place every 10 s; a
histogram of the frame times for the session. Cost measured on this machine (Ryzen 7 7840HS, Java 27): about 140 ns a frame
for the monitor, plus about 120 ns for the six clock reads of the backends' waits, 0 bytes allocated a frame.

The verdict of a window: `smooth` when the median frame holds the budget (15 % of slack), the 95th percentile is under 1.5 times
it and at most 1 % of the frames are hitches; otherwise the part that took the most time, over every frame when the frame time is
slow, over the hitches only when they alone spoil it: `GC` when the pauses are at least half the time over the budget (a pause
stops whatever runs, so it is inside the other parts too), else the largest of `CPU-bound game` (the update), `CPU-bound draw`
(recording the draw), `GPU-bound` (the waits on the GPU or the presentation), `display-paced` (see below), `shader compile`, and
`loop` (the rest: events, the waits of the loop).

The vertical sync changes what a wait is: the present then waits for the next blank of the display whatever the GPU does, so
`FramePerf` is told whether it is on and the refresh rate of the display (`setPacing`, from `WindowContext` when the device is made
and when the application changes the vsync; `WindowBackend.displayHertz()`, 0 when unknown), and the `Perf:` line says it after the
target (`target 60, vsync on, display 50.0 Hz`; nothing with the vsync off). The target is the **effective** frame limit (`FramePerf.setPacing(vsync, hertz, limit)`, from `GaleContext`, which
recomputes it at each change of the limit, the vsync or the display): a fixed rate `60`, `165 (display)` when the limit follows the display (the
frame budget is then the refresh period, 6.06 ms at 165 Hz), `unlimited` (no sleep: the budget the frames are judged against is the refresh
period of the display, 60 images a second when unknown, and the vsync, when on, still paces). A change of the limit, the vsync, the display or the effective target (a fixed 60 to a fixed 120) ends the window. With the vsync on, the
wait is no `GPU-bound` by itself: when the CPU time of the frames (update, draw, compilations) is over their budget (the period of
the display when it is slower than the target) the verdict is the CPU part that took the most, whatever the wait that follows, unless a frame waits more than one period of the display, which only the GPU explains (the part of the wait beyond a period counts as GPU: a software device with 30 ms of CPU and 700 ms of wait is `GPU-bound`) (9 ms of
game and 9 ms of draw, then the wait for the blank, give 30 frames a second and `CPU-bound game`, not `GPU-bound`); under the budget
the wait is `display-paced` (a 50 Hz display and 4 ms of CPU give 50 frames a second, which is the display's), and `GPU-bound` only
when the frames take more than a period of the display (the blanks are missed: the GPU does not finish in time), or, the display
unknown, more than the threshold of a hitch. With the vsync off, a wait is the GPU's. To tell the display from a slow GPU on a
window that is `display-paced`, run once with `-Dgale.vsync=false`.

A gap where the loop does not turn is no frame: a debugger stop, a process suspended (`SIGSTOP`), a load that blocks in an event
handler. The line is the time outside the frame: a turn that drew, and in which more than 2 s went neither in the update, nor in the
draw, nor in the waits and compilations of the device (the swap after the draw included), is a **pause**. It is logged apart,
`Perf: pause of 30.0 s, the loop did not turn (...)` (the level of the `Perf:` lines), the window before it ends where the turn began,
the next one starts when it ends, and the pause is left out of the frames, the frame rate, the percentiles and the hitches (the
`Perf: session` line ends with `; 1 pause, 30.0 s, left out`, and its rate does not count it). A turn whose own time is long stays a
frame, and a hitch: a synchronous load inside the update or the draw, a pipeline compiled in the frame, a swap that blocks (a frame
with recorded game or draw time is a hitch, an idle gap outside the frame is a pause). A stop in the middle of the update or the draw
cannot be told from such a load: it is a hitch. A gap of under 2 s outside the frame is a hitch of the `loop`.

The application may name how its user picks the OpenGL backend (`Diagnostics.setBackendHint("--backend=gl")`, by default
`-Dgale.backend=gl`), listen for the render device (`Diagnostics.onRender`: a `SessionMarker`, a crash report), and give
`Diagnostics.summary()` (the `System:`, `Power:`, `Session:` and `Render:` lines) to its crash reports. The session marker and the
check at the next start are the application's (they need its folder of journals): `SessionMarker.start(folder, name, version)`
writes `session-<PID>.running` and deletes it when the JVM ends through Java, as late as Java allows (`File.deleteOnExit`, which runs after every shutdown hook: a native crash in the exit handlers, the window and the device closed by a hook, still leaves the marker and is told at the next start; only a crash of the JVM's last steps, and `Runtime.halt`, escape); `LastSession.check(folder)` tells
the markers whose process is gone (a pid taken again by a later process counts as gone, this process's own pid too: a marker with it that was written before this process started is an earlier session's, as in a PID namespace such as Flatpak or a container, where the pids start again), looks for `hs_err_pid<PID>.log` in the
folder, the current folder and the temporary one (a file older than the start of the session is another process's, a pid is taken again), and deletes the markers. The application should start the JVM with
`-XX:ErrorFile=<folder>/hs_err_pid%p.log`, so that the fatal error file lands beside the journal.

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

The scripts of `tools/` run after `mvn -o test-compile` (with `JAVA_HOME` exported: `. ../.island/manifest/java-home.sh`), under `lourd -c`.
`mvn test` never loads `libvulkan` or SDL3 (decision V9): what is pure (the choice of the device, the barriers, the swapchain rules,
the keys) is tested there, the rest is checked by the scripts. **No Vulkan check ever loads a real GPU driver**: lavapipe only
(`VK_DRIVER_FILES`, implicit layers off, `GALE_VK_ICD` must be a `lvp_icd*.json`), so the NVIDIA driver is not even opened; the
exception, `GALE_VK_ALLOW_GPU=1`, is the user's. What a real GPU gives (the window on a screen, the cost of a draw, the memory types
chosen, the pipeline cache hits) is checked by hand (`VkWindowDemo`).

| What | Where | Needs |
|---|---|---|
| `tools/gl-device-check.sh` | one object of each kind on a real `GlDevice`, the passes, the mip chains, copies and blits of `TransferScenarios` (`GlDeviceSmoke`, in the SDL3 window since S5.2), under `-Dgale.debug=true`, which requires 0 error, 0 high and 0 medium message from the debug output over its scenes and sees one provoked invalid call reported with its label; then a negative run (one invalid call hidden in the scenes, `-Dgale.glcheck.provoke=true`) that must fail that check and only it (S5.9); software OpenGL only | `mvn -o test-compile`, Xvfb + Mesa llvmpipe, `glslc`, `spirv-cross` |
| `tools/render-api-check.sh [--backend vulkan] [--window sdl]` | a grid of draws through the API on OpenGL, in the SDL3 window (x11 driver on its Xvfb, since S5.2, `SdlGlHarness`): six frames equal to the pixel, twice; then the API mode (`Gale.run`, native twins of the programs, the window read by `captureWindow`), equal to the pixel to the API grid. `--backend vulkan` runs that API mode on lavapipe, headless, with 1 then 4 samples, with and without debug: compared cell by cell to the GL one, 0 validation message. the API mode of OpenGL runs in the SDL window by default (`--window sdl`, 1 sample unless `GALE_GL_SAMPLES`; the AWT window is removed since lot S5.6), required equal to the pixel to the grid | the same, plus `vulkan-swrast` and `vulkan-validation-layers` for Vulkan |
| `HeadlessApiCheckTest` | an application on the API under `null` + `headless`, in `mvn test` | nothing |
| the LWJGL ban of `FacadeBanTest` (one per downstream module, the labs and the samples of ege and ewol included), `RenderApiLwjglRatchetTest` | no `org.lwjgl` outside gale, in the code with comments and strings left out, imported or written in full; in gale none at all since S5.8: the main and test sources, the poms (group, artifact, `lwjgl.*` properties) and the compiled classes of `gale`, `gale-null`, `gale-vk` and `gale-gl` | nothing |
| `GaleBoundaryTest`, `GaleNullBoundaryTest`, `GaleVkBoundaryTest`, `GaleGlBoundaryTest` (one per module of gale, `org.atriasoft.gale.modules`) | the test class path of each module, as its pom gives it: no class of LWJGL nor its natives in any of the four; the backends each declares (`BackendsModulesTest`: the message of a missing module) | nothing |
| `FacadeBanTest` (one per module) | no source of the module, main or test, names the deleted facade (`backend3d.`, `OpenGL.`, `GlInterop`, the legacy resources and their draw methods) | nothing |
| `tools/vk-fallback-check.sh` | the choice and the fallback of the render backend with the real Vulkan probe (`VkFallbackRun`): Vulkan preferred and available (in the headless window, then in its default `sdl` window when SDL3 loads and initialises its video on SDL's `offscreen` driver, then with SDL's `x11` driver and no `DISPLAY`: GL and the reason of the window), `VK_DRIVER_FILES` on a missing file or `-Dgale.vk.device` that matches none: the named refusal when Vulkan is asked for, GL and one announcement otherwise; lavapipe or no driver, never the NVIDIA one, without X | `mvn -o test-compile`, `vulkan-swrast` |
| `tools/vk-device-check.sh` | a Vulkan instance, the choice of the device, a raw `VulkanDevice`, an image cleared and read back to the byte, 0 validation message (synchronization included) and a control the layer reports (`VkDeviceSmoke`); then a `VkRenderDevice`: buffers and textures uploaded and read back to the byte, 1000 objects made and destroyed with the allocator back to 0 (`VkRenderDeviceChecks`); its frames: the timeline, the destruction at n + 2, the frame ring that grows, the window cleared and captured to the byte, uploads inside a frame read back, abandon from another thread (`VkFrameChecks`); its programs and pipelines: `litShadow` and the native programs of `apicheck` (built into `$OUT/shaders`) loaded, their layouts interned, their `VkPipeline`s made in two pass layouts, a legacy program refused, the pipeline cache written, read back, written every 64 pipelines, off when asked (`VkPipelineChecks`; every run under `-Dgale.vk.pipelineCache=off`, the cache checks use a temporary folder); an application cleared through `Gale.run` headless under `-Dgale.backend=vulkan`, captured to the byte before `onDestroy` (`VkClearRun`); on lavapipe, without X, with and without debug | `mvn -o test-compile`, `vulkan-swrast`, `vulkan-validation-layers`, `glslc`, `spirv-cross` |
| `tools/vk-start-bench.sh [RUNS]` | not a check, a measure: what the thread of the window waits for as the Vulkan backend starts, cold and with the work made ahead (`VkStartBench`, lavapipe) | a build, and `vk-device-check.sh` run once |
| `VkBindingsFreshTest` | the committed bindings `render.vk.ffi` are those `tools/vk-subset.txt` and `VkBindgen` give (fingerprint; full regeneration when `vk.xml` of the same version is installed) | nothing (`vulkan-headers` for the second test) |
| `GlBindingsFreshTest`, `GlBindgenTest`, `GlFunctionsTest` | the committed bindings `render.gl.ffi` (S5.7, not used by `render.gl` yet) are those `tools/gl-subset.txt` and `GlBindgen` give (fingerprint, hash of the files; full regeneration when the installed `glcorearb.h` is the one they come from); the generator on a small header; the table of functions on fake loaders and upcall stubs, no `libGL` loaded | nothing (`libglvnd` for the full regeneration) |
| `tools/gl-bindings.sh`, `tools/gl-bindings-check.sh` | the first regenerates `render.gl.ffi` after checking every prototype, type and constant against `cc` on `glcorearb.h` (nothing written on a difference); the second runs the bindings (`GlBindingsRun`: shader, buffer, framebuffer, draw, read back, fence, critical calls or not) on an OpenGL 4.5 core context made by EGL surfaceless, **llvmpipe only** (`LIBGL_ALWAYS_SOFTWARE=1`, `GALLIUM_DRIVER=llvmpipe`, no `DISPLAY`; refuses to draw on any other renderer) | `cc`, `libglvnd`; the second after `mvn -o test-compile`, under `lourd -c` |
| `tools/vk-swapchain-check.sh` | the swapchain of the SDL3 window (`VkSwapchainRun`): SDL's `offscreen` driver (`VK_EXT_headless_surface`), 300 frames, three resizes, a minimisation (events pushed), the vertical sync turned on while it runs (MAILBOX, then FIFO), 0 validation message (synchronization included), a capture equal to the byte to the one of the headless window; once more with a 1-sample window (copied into the image, not resolved); lavapipe only, without X, with and without debug | `mvn -o test-compile`, `sdl3`, `vulkan-swrast`, `vulkan-validation-layers` |
| `BackendsTest` | the choice of the backend and the window, the fallback and its announcement with fake providers (no `libvulkan`, no SDL3: the `sdl` window is a fake there) | nothing |
| `SwapchainRulesTest`, `VsyncSettingTest`, `SdlWindowProviderTest`, `GlSwapIntervalTest` | the decisions of the swapchain (format, present mode, images, extent, alpha, what follows an acquisition or a presentation, when a suboptimal swapchain is made again), the vertical sync and its property, the `sdl` provider and its probe (never loads SDL), the macOS main-thread rule, the GLX extension of the swap interval | nothing |
| `BackendSeamRatchetTest` | `render.vk` and `window.sdl` name neither `render.gl` nor `org.lwjgl`; `render.gl` does not name `render.vk` | nothing |
| `tools/shader-lint.sh`, `tools/refresh-shader-fixtures.sh` | the lint report of the legacy shaders (`doc/SHADER_LINT.md`); the committed reflection fixtures | the shader tools |

The reference images of the game (`dementia/tools/reference-images.sh compare`, 5 scenes, `REF_MAX_PIXELS=0 REF_FUZZ=0`) are the
net under any change of the renderer. The GL scripts start their own Xvfb (`-displayfd`) and never use an existing display; the Vulkan ones use none (`DISPLAY` is unset).
