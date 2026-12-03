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
| `-Dgale.backend` | `gl` (OpenGL 4.5, `render.gl`), `null` (`render.nil.NullDevice`, draws nothing) | `gl`: the highest priority that draws, never `null` |
| `-Dgale.window` | `awt` (`window.awt.AwtWindow`), `headless` (`window.headless.HeadlessWindow`) | the highest priority that shows the API of the backend: `awt` for `gl`, `headless` for `null` |

An unknown name, or a window that cannot show the backend (`headless` with `gl`, `awt` with `null`), is refused before
anything starts: `Gale.run` throws a `GaleStartException` (unchecked, the reason with the names available; a class path without
the `META-INF/services` files says so), so a `main` that ignores the result still dies with a failure. The window opens with the size,
position and monitor the application asked (`GaleApplication.setSize` & co before `Gale.run`); the AWT window asks the
backend for its canvas (`window.awt.AwtSurfaceFactory`: `render.gl.GlAwtSurface`, the `AWTGLCanvas`, 4 samples, no vsync).
The render device is made each time the surface gets a context (`FrameDriver.surfaceCreated`, before the first
`updateContext` of the resources); below OpenGL 4.5 the application stops without drawing.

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

Shaders use GLSL version 400 core with GL_ES compatibility guards:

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

