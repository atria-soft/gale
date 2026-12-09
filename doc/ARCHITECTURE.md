## Architecture

```
Gale (entry point: Gale.run → WindowContext, chosen by -Dgale.backend / -Dgale.window)
 └─ GaleContext (abstract context, render loop, resource management)
     ├─ WindowContext (a WindowBackend + a RenderBackendProvider, found by ServiceLoader)
     │   ├─ window.awt.AwtWindow (JFrame, input, EDT loop) + render.gl.GlAwtSurface (AWTGLCanvas, module gale-gl)
     │   ├─ window.sdl.SdlWindow (SDL3 through FFM) + render.vk (module gale-vk) or render.gl
     │   └─ window.headless.HeadlessWindow (no screen, loop on the caller) + render.nil (NullDevice, module gale-null)
     ├─ ResourceManager (GPU resource lifecycle)
     ├─ MessageSystem (thread-safe async/GUI message queue)
     └─ PeriodicThread (periodic callback timer)
         └─ GaleApplication (user application callbacks)
             ├─ Lifecycle: onCreate → onStart → onResume → onPause → onStop → onDestroy
             ├─ Rendering: onDraw, onRegenerateDisplay
             └─ Input: onKeyboard, onPointer
```

## Key Packages

| Package | Description |
|---------|-------------|
| `org.atriasoft.gale` | Entry point (`Gale`), application base (`GaleApplication`), enums |
| `org.atriasoft.gale.context` | Context management (`GaleContext`, `WindowContext`), choice of the backends (`Backends`) |
| `org.atriasoft.gale.window` | Window systems: `WindowBackend` and its provider, `awt` (`AwtWindow`), `headless` (`HeadlessWindow`) |
| `org.atriasoft.gale.render` | Backend-neutral render API (`RenderDevice`, `RenderBackendProvider`); the backends are modules of their own: `render.gl` OpenGL (`gale-gl`), `render.vk` Vulkan (`gale-vk`), `render.nil` null (`gale-null`) |
| `org.atriasoft.gale.resource` | GPU resource management (textures, VAOs) |
| `org.atriasoft.gale.key` | Input event types (keyboard, mouse, pointer) |
| `org.atriasoft.gale.tools` | Image loading utilities |


## File Structure

The repository is the parent `gale-parent` of four modules (doc/RENDER_R5.md); `doc/` and `tools/` stay at its root:

```
gale/
├── pom.xml                        # gale-parent: the modules, the shared plugins
├── doc/, tools/                   # the documents, the check scripts (tools/classpath.sh: the test class path of a module)
├── gale/                          # the base, artifact gale (below)
├── gale-null/src/main/org/atriasoft/gale/render/nil/ # null backend
├── gale-vk/src/main/org/atriasoft/gale/render/vk/   # Vulkan backend, FFM (ffi generated)
└── gale-gl/src/main/org/atriasoft/gale/render/gl/   # OpenGL backend, the only module with LWJGL
```

The base, `gale/gale`:

```
gale/gale/
├── src/main/org/atriasoft/gale/
│   ├── Gale.java                  # Entry point: init(), run()
│   ├── GaleApplication.java       # Application base class (lifecycle + events)
│   ├── TextureFilter.java         # Enum: LINEAR, NEAREST
│   ├── context/
│   │   ├── GaleContext.java        # Abstract context (render loop, resources)
│   │   ├── WindowContext.java      # Context of Gale.run: a window + a render backend
│   │   └── Backends.java           # -Dgale.backend / -Dgale.window, ServiceLoader
│   ├── platform/                   # Platform services (lot S2): Platform, PlatformProvider, Platforms, NullPlatform, GuardedPlatform, RecordingPlatform
│   ├── window/                     # WindowBackend, FrameDriver, WindowListener, RenderSurface
│   │   ├── awt/AwtWindow.java      # JFrame, input listeners, EDT loop (canvas from AwtSurfaceFactory)
│   │   └── headless/HeadlessWindow.java # No screen: loop on the calling thread
│   ├── key/
│   │   ├── KeyKeyboard.java        # Keyboard key enum
│   │   ├── KeyStatus.java          # Input event status enum
│   │   ├── KeyType.java            # Input device type (mouse/finger/stylet)
│   │   └── KeySpecial.java         # Modifier key state tracker
│   ├── resource/
│   │   ├── Resource.java                      # Base resource (uid, name, level, refcount)
│   │   ├── ResourceManager.java               # Resource lifecycle manager
│   │   ├── ResourceTexture2.java              # Modern texture resource
│   │   ├── ResourceTextureFile.java           # File-based texture (PNG, SVG)
│   │   └── ResourceVirtualArrayObject.java    # Vertex streams on the buffers of the device
│   ├── tools/
│   │   ├── ImageLoader.java        # Image decoding via javax.imageio
│   │   └── ImageRawData.java       # Raw image data container
│   └── test/
│       ├── sample1/                # Triangle rendering sample
│       └── sample2/                # Advanced sample
└── src/test/resources/resources/gale/data/
    ├── simple3D.vert               # Legacy-dialect sample program of the checks of the OpenGL device (test resource)
    └── simple3D.frag               # idem
```
