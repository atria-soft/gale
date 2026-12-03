# Gale - Graphic Abstraction Layer for Ewol

Gale is the low-level windowing and OpenGL rendering layer used by Ewol. It provides application lifecycle management, input event handling, OpenGL wrappers, and a resource management system for GPU objects (shaders, textures, buffers).

**Backends:** a window (`-Dgale.window`: `awt`, `headless`) and a render backend (`-Dgale.backend`: `gl` through LWJGL, `null`), found by `ServiceLoader` and chosen at `Gale.run` (AWT + OpenGL by default; doc/RUNTIME.md).

## Quick Start

### Minimal Application

```java
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;

public class MyApp {
    public static void main(String[] args) {
        Gale.init();
        // Register resource path for DATA:// URIs
        Uri.setApplication(MyApp.class, "/com/example/myapp/");
        Gale.run(new MyAppApplication(), args);
    }
}
```

### Application Class

```java
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.backend3d.OpenGL;

public class MyAppApplication extends GaleApplication {

    @Override
    public void onCreate(GaleContext context) {
        // Initialize resources (shaders, textures, VBOs)
    }

    @Override
    public void onDraw(GaleContext context) {
        // Render frame
        OpenGL.setViewPort(Vector2f.ZERO, getSize());
        OpenGL.clearColor(Color.BLACK);
        OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
        // ... draw ...
        markDrawingIsNeeded(); // Request next frame
    }

    @Override
    public void onDestroy(GaleContext context) {
        // Clean up resources
    }
}
```

## Build / test

Maven module of the multi-module project (see the root `CLAUDE.md` for the build order and commit format):
`. .island/manifest/java-home.sh && /usr/bin/mvn install -DskipTests`.
`tools/gl-device-check.sh` (after `mvn -o test-compile`) makes a `render.gl.GlDevice` on a real context under Xvfb + llvmpipe and one object of each kind; it builds the native sample shader (a test resource) into `target/gl-device-check/shaders` first, so it needs `glslc` and `spirv-cross`.
`tools/render-api-check.sh` (same needs) draws the feature grid of `test/apicheck/RenderApiCheck` through the facade and through the render API, and requires 0 px of difference, twice.

## Where to find what (`doc/`, read on demand: `cs PATTERN doc/`)

| File | Content |
|------|---------|
| `doc/ARCHITECTURE.md` | Architecture tree, key packages, source file structure |
| `doc/API.md` | Application lifecycle (closing, render and input callbacks, window methods), input system (KeyKeyboard, KeyStatus, KeyType, KeySpecial), OpenGL wrapper (deprecated; what it does under the null backend and under Vulkan; clear, viewport, matrix stack, flags, drawing, shader/program/buffer/texture operations, thread safety) |
| `doc/RESOURCES.md` | Resource system and lifecycle (`create()`/`keep()`/`release()`), ResourceShader, Program, Texture2, TextureFile, VAO, VBO, Colored3DObject |
| `doc/RUNTIME.md` | Thread safety, startup (choice of the window and of the render backend), render loop, frame rate control, URI system, GLSL shader conventions (attributes, uniforms) |
| `doc/EXAMPLES.md` | Complete rendering example |
| `doc/RENDER_BACKENDS.md` | Plan (2026-12-02) for a modular renderer: GL inventory of every module, target API, lots R0-R7 towards OpenGL + Vulkan + null backends |
| `doc/RENDER_API.md` | Design of lot R2 (accepted 2026-12-02; R2.1 done: packages render, render.nil; R2.2 done: render.shader, the native shader build chain, section 5.2; R2.3 done: render.gl, the GL device objects; R2.4 done: frames, passes, draws, the hand-back to the facade, `GlInterop`; R2.5 done: `GaleContext` drives the frames of the device, released resources cleaned up through `RenderDevice.deferDestruction`, the capture through `captureWindow`; R2.6 done: gale's resources hold textures, buffers, vertex arrays and adopted programs of the device through `resource.DeviceObjects` and `GlInterop`, the device is required, the application stops below OpenGL 4.5; R2.7 done: the window apart from the renderer, `window` (`WindowBackend`, `AwtWindow`, `HeadlessWindow`), `RenderBackendProvider` (`gl`, `null`), both found by `ServiceLoader` and chosen by `-Dgale.backend`/`-Dgale.window`, `Gale.run` through `context.WindowContext`; R2.8 done: the facade `OpenGL` is `@Deprecated`, does nothing under the null backend and throws under Vulkan (`backend3d.FacadeMode`), a `FacadeRatchetTest` per module counts `OpenGL.` and `GlInterop.`; R2.9 done: dementia's sky draws through the API, `NullDevice` reads the reflection of native programs (`render.shader.NativeOutputs`); R4 pre-pilot done: `GlInterop.Target` carries the facade's scissor, `currentTarget` reads the tracker and keeps the views of the facade's framebuffers (`ForeignTargets`), `GlStateCache.handBackCount()`, the pass belongs to the view (dementia `ViewPass`), what pilot 3 still needs): the backend-neutral API (device, buffers, textures, pipelines, sets 0/1/2 + push constants, passes, frames), GL/Vulkan mapping, coexistence with the facade, shader build chain, window split, R2 lots |

| `doc/SHADER_LINT.md` | Generated (`tools/shader-lint.sh`): what each legacy shader of the checkout needs to become native, ported mechanically or with care |

## Native shaders (`#version 450`)

`org.atriasoft.gale.render.shader.ShaderBuild` (run by the `shader-build` execution of the pom, phase `compile` after the compiler, so `mvn compile exec:java`, `mvn test` and later phases find the outputs) turns `X.vert` / `X.frag` that start with `#version 450` into `X.vert.spv`, `X.vert.refl.json` and `X.vert.gl` (plus an `X.vert.chain` fingerprint of the tools and rules) in `target/classes`, next to the source (nothing is committed); outputs of deleted shaders are removed. It needs `glslc` (`shaderc`) and `spirv-cross` (`mvn -Dgale.glslc=PATH -Dgale.spirvcross=PATH`, or `-Dexec.skip=true` to skip the step), only when the module's main resources have native shaders: gale's own sample is a test resource, so gale's jar needs no tool. A module with native shaders (dementia) also runs a `shader-check` execution (`exec:java` of `ShaderCheck`, bound to `validate`): without the tools the build stops there, before the compilation, and the last `[ERROR]` line of Maven names the missing tool and how to install, point to or skip it. gale's tests that build the sample are skipped without the tools. `#include "lib:path"` (`gale:view_scene.glsl` is the shared set 0 of the 3D modules). Reflection tests read committed fixtures: after changing `src/test/resources/.../sample/litShadow.*`, an include it uses or the reflection format, run `tools/refresh-shader-fixtures.sh`. Legacy shaders (any other version) are untouched by the build.

## Dependencies

| Library | Usage |
|---------|-------|
| `etk` | Core utilities (Uri, Color, Vector2f/3f, Matrix4f, Dimension) |
| `egami` | Image data types + ImageIO load/store (ToolImage) |
| `esvg` | SVG rendering (EsvgDocument) for texture loading |
| `LWJGL` | Native OpenGL, AWT integration |
| `jackson-databind` | Reflection files of the shader build (`render.shader`) |
| `SLF4J` | Logging |

## Common Pitfalls

### OpenGL state management
- **Always restore `blendFunc` after changing it.** Non-standard blending (e.g., additive `GL_SRC_ALPHA, GL_ONE`) leaks into subsequent passes if not reset. Call `OpenGL.blendFuncAuto()` to restore default alpha blending (`GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA`).
- **General rule:** any OpenGL state changed during a render pass (`blendFunc`, `depthFunc`, `stencilOp`, `cullFace`, etc.) must be restored before returning. OpenGL is global mutable state.
- **Flags use deferred state management** — changes are batched. Call `OpenGL.updateAllFlags()` to flush pending state changes before drawing.
- Resource lifecycle and thread-safety details: → doc/RESOURCES.md#resource-lifecycle, doc/RUNTIME.md#thread-safety
