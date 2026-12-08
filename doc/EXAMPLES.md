## Complete Rendering Example

An application draws through the render API (`org.atriasoft.gale.render`): each frame gale opens (`context.getFrame()`) takes
passes, and a pass draws with pipelines and resource sets. The example clears the window and draws a rectangle of it, as
`VkWindowDemo` does (test sources); a program is native (`#version 450`, `doc/RUNTIME.md#glsl-shader-conventions`) and a
pipeline is made from `device.loadProgram` (`doc/RENDER_API.md` section 2). The facade of OpenGL that earlier examples used
(`OpenGL.setViewPort`, `ResourceProgram`...) is deleted.

```java
public class MyAppApplication extends GaleApplication {
    @Override
    public void onCreate(final GaleContext context) {
        setTitle("my app");
        setSize(new Vector2f(640, 480));
    }

    @Override
    public void onDraw(final GaleContext context) {
        final Frame frame = context.getFrame();
        final WindowTarget window = frame.window();
        // a pass: clear the colour and the depth of the window, then draw in it
        try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("background",
                List.of(new ColorAttachment(window.color(), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)),
                new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null))) {
            // pass.setPipeline(...), pass.bindSet(...), pass.setVertexBuffer(...), pass.draw(...)
        }
        markDrawingIsNeeded();
    }

    @Override
    public void onKillDemand(final GaleContext context) {
        context.stop();
    }
}
```

The device (`context.getRenderDevice()`) is made when the surface gets a context, so make the buffers, textures and pipelines
from the first `onDraw`. The meshes and textures of a resource (`ResourceVirtualArrayObject`, `ResourceTextureFile`) give the
objects of the device (`drawInfo()`, `getTexture()`); `doc/RESOURCES.md` shows how they live.
