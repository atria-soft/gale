# Gale - Graphic Abstraction Layer for Ewol

Gale is the low-level windowing and rendering layer used by Ewol. It provides application lifecycle management, input event handling, a backend-neutral render API (OpenGL and null backends, Vulkan in progress) with the deprecated `OpenGL` wrapper beside it, a native shader build chain, and a resource management system for GPU objects (shaders, textures, buffers).

**Backends:** a window (`-Dgale.window`: `awt`, `headless`, `sdl`) and a render backend (`-Dgale.backend`: `gl` through LWJGL, `vulkan` in the SDL3 window `sdl` by default or off screen with `-Dgale.window=headless`, `null`), found by `ServiceLoader` and chosen at `Gale.run` (AWT + OpenGL by default; doc/RUNTIME.md). The vertical sync is a setting of the application (`GaleApplication.setVsync`, off by default, `-Dgale.vsync=true|false` forces it): the swap interval under OpenGL (`GlSwapInterval`), the present mode under Vulkan. New code draws through the render API (`org.atriasoft.gale.render`: device, frames, passes; `context.getRenderDevice()` / `getFrame()`); the `OpenGL` facade is deprecated, does nothing under `null` and throws under Vulkan (doc/API.md).
**Vulkan (lot R6, doc/RENDER_VULKAN.md), in progress:** `org.atriasoft.gale.render.vk`, FFM only (no LWJGL, `BackendSeamRatchetTest`): the generated bindings `render.vk.ffi` (committed, do not edit), the loader, `VulkanInstance` (`-Dgale.debug=true`: validation layer and messenger), the pure choice of the device (`GpuChoice`, `-Dgale.vk.device`), a raw `VulkanDevice` (queue, command pool, timeline), and `VkRenderDevice` (R6.2: `BlockAllocator` and `VkMemory`, buffers, textures and their views, samplers, staged uploads in `VkUploads`, `VkCapabilities`/`VkFormats`; R6.3: the frames in `VkFrame` on the timeline, with the pure `FrameQueue`, `PendingCaptures`, `TimelineSource`, `VkReadbacks`, the rings `VkRing`, the window `VkWindow`, readbacks `VkTicket`, barriers `VkBarriers`; R6.4: native programs and their `VkPipeline`s in `VkPipelines`, layouts interned in `VkLayouts`, the pure `VkPipelineKey`/`PassLayout`/`VkStates`/`PipelineCacheFiles`, the disk cache `VkPipelineCache` (`-Dgale.vk.pipelineCache=off|FOLDER`, `Gale.setPipelineCacheDirectory`; doc/RUNTIME.md); R6.5: the passes that draw in `VkPass`, their barriers planned by the pure `BarrierPlanner`, Y and rectangles by the pure `VkRects`, descriptor sets in durable pools `VkDescriptors` and `VulkanResourceSet` (a variant per ring buffer for a ring block); R6.6: copies, blits and mip chains in `VkTransfers`, their barriers planned by `BarrierPlanner`, shared rules and `DeviceCapabilities` blit sets; the messenger adds the open debug groups to a message; R6.7: the swapchain `VkSwapchain`, its pure decisions `SwapchainRules`, late acquisition and presentation in `endFrame`); `VkBackendProvider` (`vulkan`, priority 50) is registered. `org.atriasoft.gale.window.sdl` (R6.7): the minimal SDL3 window, its few functions bound by hand through FFM (`Sdl`), Vulkan only, the inputs are lot S1.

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
`tools/gl-device-check.sh` (after `mvn -o test-compile`) makes a `render.gl.GlDevice` on a real context under Xvfb + llvmpipe and one object of each kind (and, since R6.6, the mip chains, copies and blits of `TransferScenarios`, compared to numbers computed in Java); it builds the native sample shader (a test resource) into `target/gl-device-check/shaders` first, so it needs `glslc` and `spirv-cross`.
`tools/vk-bindings.sh` regenerates `render.vk.ffi` from `/usr/share/vulkan/registry/vk.xml` (package `vulkan-headers`) and the committed list `tools/vk-subset.txt` (functions, chained structures, extensions), after checking every layout and constant of the output against `cc` on the Vulkan headers (nothing written on a difference); `VkBindingsFreshTest` fails, without `vk.xml`, when the list, `VkBindgen` or `VkRegistry` (test sources, `render.vk.gen`: a hash of their sources is in `Vk.BINDINGS_FINGERPRINT`) changed without regenerating, or when a generated file was edited by hand (`Vk.BINDINGS_CONTENT_HASH` covers every file of `render.vk.ffi` but its own line); with the `vk.xml` of the bindings' version (1.4.363) it also regenerates in memory and compares to the byte.
`tools/vk-device-check.sh` (after `mvn -o test-compile`, under `lourd -c`) runs `VkDeviceSmoke` on lavapipe only (`VK_DRIVER_FILES`, implicit layers off: never the NVIDIA driver; a device that is not a CPU is refused unless `GALE_VK_ALLOW_GPU=1`), without X: capabilities printed, a 64x64 image cleared by `vkCmdBeginRendering` and read back to the byte, 0 validation message with the synchronization validation, and a missing barrier the layer must report; then the R6.2 checks of a `VkRenderDevice` (`VkRenderDeviceChecks`: buffers and textures read back to the byte, depth targets, 1000 objects with the allocator back to 0, the closed device), the R6.3 checks of its frames (`VkFrameChecks`: the timeline, destruction at n + 2, the frame ring that grows, the window cleared and captured to the byte, uploads inside a frame, abandon from another thread), the R6.4 checks of its programs and pipelines (`VkPipelineChecks`: the native shaders of the test resources built into `$OUT/shaders`, so `glslc` and `spirv-cross` are needed; two pass layouts, a legacy program refused, the disk cache written, read back and off; every run under `-Dgale.vk.pipelineCache=off`; the shader tools by `-Dgale.glslc=PATH -Dgale.spirvcross=PATH` as arguments or `GALE_GLSLC` / `GALE_SPIRVCROSS`) the R6.5 checks of its passes (`VkPassChecks`: the same draws in an off-screen target and in the window read back to the pixel, the sets, textures made, attached and destroyed in one frame, and without debug the cost of a draw with the vkCmd* functions critical then normal) the R6.6 checks of its copies (`VkTransferChecks`: `TransferScenarios`, the same code as `GlDeviceSmoke` runs on GL, reads back the mips of a checkerboard level by level, texture copies and blits and compares them to numbers of `MipReference`; buffer copies, depth copies, 0 validation message, and the names of an object and of debug groups in a message it provokes) and an application cleared through `Gale.run` headless under `-Dgale.backend=vulkan` (`VkClearRun`); then again without debug.
`tools/vk-fallback-check.sh` (after `mvn -o test-compile`, under `lourd -c`, no X, lavapipe or a missing driver file) runs `VkFallbackRun` for the lot R6.8 choice: `Backends` asks the backend it takes `RenderBackendProvider.unavailable()` before the window opens (Vulkan: an instance and the device choice, destroyed at once); a backend named with `-Dgale.backend` that cannot run throws a `GaleStartException` with the reason, the default choice takes the next one and logs one `WARN` line (doc/RUNTIME.md, "Choice and fallback"; `BackendsTest` tests it with fake providers).
`tools/vk-swapchain-check.sh` (after `mvn -o test-compile`, under `lourd -c`, no X: SDL's `offscreen` video driver and `VK_EXT_headless_surface`, lavapipe only) runs `VkSwapchainRun` in the `sdl` window (lot R6.7): 300 frames, three resizes, a minimisation (events pushed, the offscreen driver cannot minimise), the vertical sync turned on while it runs, 0 validation message, a capture equal to the byte to the one of the headless window; then without debug. `VkWindowDemo` (test sources) is the manual check on a real screen, never run by a tool (doc/RENDER_VULKAN.md, R6.7 facts).
`tools/render-api-check.sh` (same needs) draws the feature grid of `test/apicheck/RenderApiCheck` through the facade and through the render API, and requires 0 px of difference, twice. It then runs the API mode (`ApiCheckRun`: `Gale.run`, the native twins of the programs in `data/apicheck/native`, the window read by `captureWindow`) twice and requires its `api-mode.rgba` to equal the legacy API grid outside cell 7 (`ApiCheckCompare`), to the pixel. With `--backend vulkan` the API mode then runs on lavapipe without a window (debug, then without) and is compared to the GL one cell by cell, to the pixel (the window has 1 sample, `-Dgale.vk.windowSamples=1`, a test knob; only the alpha of cell 4 has a rule: 191 in the blended rectangle, 255 elsewhere), 0 validation message required, then again with the default 4 samples (compared to the 1-sample picture, cell 3's edges aside).

## Where to find what (`doc/`, read on demand: `cs PATTERN doc/`)

| File | Content |
|------|---------|
| `doc/ARCHITECTURE.md` | Architecture tree, key packages, source file structure |
| `doc/API.md` | Application lifecycle (closing, render and input callbacks, window methods), the render API in short (device, frames, passes, `GlInterop`), input system (KeyKeyboard, KeyStatus, KeyType, KeySpecial), OpenGL wrapper (deprecated; what it does under the null backend and under Vulkan; clear, viewport, matrix stack, flags, drawing, shader/program/buffer/texture operations, thread safety) |
| `doc/RESOURCES.md` | Resource system and lifecycle (`create()`/`keep()`/`release()`), ResourceShader, Program, Texture2, TextureFile, VAO, VBO, Colored3DObject |
| `doc/RUNTIME.md` | Thread safety, startup (choice of the window and of the render backend), render loop, frame rate control, URI system, GLSL shader conventions (native and legacy dialects, attributes, uniforms), checks and ratchets |
| `doc/EXAMPLES.md` | Complete rendering example |
| `doc/RENDER_BACKENDS.md` | Plan (2026-12-02) for a modular renderer: GL inventory of every module, target API, lots R0-R7 towards OpenGL + Vulkan + null backends (R0-R2 done) |
| `doc/RENDER_API.md` | Lot R2 (done 2026-12-03): the backend-neutral render API (device, buffers, textures, pipelines, sets 0/1/2 + push constants, passes, frames, deferred destruction), its GL and null backends, the deprecated facade beside it (shared state, hand-back, `GlInterop`), the shader build chain, the window split, and the facts of each lot (R2.1-R2.10, R4 pre-pilot, R4 pilot 1: ege's shadow maps, R4 pilot 3: dementia's scene target and fog) with what the next pilots need. French |
| `doc/RENDER_VULKAN.md` | Lot R6 design (2026-12-03, validated 2026-12-04): the Vulkan backend in FFM (bindings generated from `vk.xml`, Java memory allocator, timeline frames, late swapchain acquisition), the minimal SDL3 window, what can be checked on lavapipe before R4 ends, lots R6.0-R6.10 and the facts of each one done (section 9.1: R6.0, R6.1 with what lavapipe showed, R6.2, R6.3 with what R6.4, R6.5 and R6.7 must know, R6.4 with what lavapipe's pipeline cache does and what R6.5 must know, R6.5 with the per-cell tolerances against GL, the cost of a draw and what R6.6 and R6.7 must know, R6.6 with the copy rules, the barriers of the copies and mips, and the tolerance of the mips against GL, R6.7 with its deviations, the manual check on a screen and what R6.9 and S1 must know, R6.8), decisions V1-V11, what to install. French |
| `doc/SHADER_LINT.md` | Generated (`tools/shader-lint.sh`): what each legacy shader of the checkout needs to become native, ported mechanically or with care |

## Native shaders (`#version 450`)

`org.atriasoft.gale.render.shader.ShaderBuild` (run by the `shader-build` execution of the pom, phase `compile` after the compiler, so `mvn compile exec:java`, `mvn test` and later phases find the outputs) turns `X.vert` / `X.frag` that start with `#version 450` into `X.vert.spv`, `X.vert.refl.json` and `X.vert.gl` (plus an `X.vert.chain` fingerprint of the tools and rules) in `target/classes`, next to the source (nothing is committed); outputs of deleted shaders are removed. It needs `glslc` (`shaderc`) and `spirv-cross` (`mvn -Dgale.glslc=PATH -Dgale.spirvcross=PATH`, or `-Dexec.skip=true` to skip the step), only when the module's main resources have native shaders: gale's own sample is a test resource, so gale's jar needs no tool. A module with native shaders (dementia) also runs a `shader-check` execution (`exec:java` of `ShaderCheck`, bound to `validate`): without the tools the build stops there, before the compilation, and the last `[ERROR]` line of Maven names the missing tool and how to install, point to or skip it. gale's tests that build the sample are skipped without the tools. `#include "lib:path"` (`gale:view_scene.glsl` is the shared set 0 of the 3D modules). Reflection tests read committed fixtures: after changing `src/test/resources/.../sample/litShadow.*` or `.../apicheck/native/*`, an include they use or the reflection format, run `tools/refresh-shader-fixtures.sh`. Legacy shaders (any other version) are untouched by the build.

## Dependencies

| Library | Usage |
|---------|-------|
| `etk` | Core utilities (Uri, Color, Vector2f/3f, Matrix4f, Dimension) |
| `egami` | Image data types + ImageIO load/store (ToolImage) |
| `esvg` | SVG rendering (EsvgDocument) for texture loading |
| `LWJGL` | Native OpenGL, AWT integration (modules `lwjgl`, `lwjgl-opengl`, `lwjgl-jawt` pinned to the core version, `lwjgl3-awt`; no glfw, openal, stb, assimp) |
| `jackson-databind` | Reflection files of the shader build (`render.shader`) |
| `SLF4J` | Logging |

## Common Pitfalls

### OpenGL state management
- **Always restore `blendFunc` after changing it.** Non-standard blending (e.g., additive `GL_SRC_ALPHA, GL_ONE`) leaks into subsequent passes if not reset. Call `OpenGL.blendFuncAuto()` to restore default alpha blending (`GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA`).
- **General rule:** any OpenGL state changed during a render pass (`blendFunc`, `depthFunc`, `stencilOp`, `cullFace`, etc.) must be restored before returning. OpenGL is global mutable state.
- **Flags use deferred state management** — changes are batched. Call `OpenGL.updateAllFlags()` to flush pending state changes before drawing.
- Resource lifecycle and thread-safety details: → doc/RESOURCES.md#resource-lifecycle, doc/RUNTIME.md#thread-safety
