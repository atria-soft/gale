package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.diag.RenderReport;

/** Entry point of a backend: makes the objects and runs the frames. Render thread only, unless said otherwise. */
public interface RenderDevice extends AutoCloseable {
	/**
	 * Limits, optional features and formats of the backend. Any thread.
	 * @return the capabilities
	 */
	DeviceCapabilities capabilities();

	/**
	 * The device for the journal: backend, device, driver, API, debug layer (the {@code Render:} lines, doc/RUNTIME.md
	 * "Diagnostics"). By default what {@link #capabilities()} says; a backend gives more (Vulkan: the type of the device, its
	 * driver and its version; OpenGL: GL_VENDOR). Render thread.
	 * @return the report
	 */
	default RenderReport report() {
		final DeviceCapabilities caps = capabilities();
		return RenderReport.basic(caps.backend(), caps.deviceName(), caps.apiVersion());
	}

	/**
	 * A buffer; STATIC takes its whole content here, DYNAMIC may start empty (initialData null).
	 * @param desc what to make
	 * @param initialData the content, null for an empty DYNAMIC buffer
	 * @return the buffer
	 */
	GpuBuffer createBuffer(final BufferDesc desc, final MemorySegment initialData);

	/**
	 * A texture, empty (render target) or filled later by upload().
	 * @param desc what to make
	 * @return the texture
	 */
	GpuTexture createTexture(final TextureDesc desc);

	/**
	 * A sampler, cached by its description: shared, never destroyed by the caller.
	 * @param desc what to make
	 * @return the sampler
	 */
	Sampler sampler(final SamplerDesc desc);

	/**
	 * A program from its two stages: build outputs (native), or GLSL source on GL (legacy, §5.4).
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return the program
	 */
	ShaderProgram loadProgram(final Uri vertex, final Uri fragment);

	/**
	 * An immutable pipeline, cached by its description (record equality; the label is not part of it).
	 * @param state what to make
	 * @param label name shown by the debug tools, the first one given wins
	 * @return the pipeline
	 */
	Pipeline pipeline(final PipelineState state, final String label);

	/**
	 * Have a pipeline compiled for passes of some formats before its first draw in one: a driver takes from some milliseconds
	 * to some tenths of a second for it, that the first frame that draws with it waits for otherwise. A hint: it changes nothing
	 * that is drawn, and a pair not told is compiled at its first draw. A program tells the ones it will need as soon as it has
	 * made its pipelines, while it loads the rest. Render thread, inside a frame or outside; it does not wait. The Vulkan
	 * backend compiles on other threads; the others, which have nothing to compile per pass, do nothing.
	 * @param pipeline the pipeline, of this device
	 * @param formats what the passes draw into
	 * @throws IllegalArgumentException for formats the device cannot draw into (Vulkan)
	 */
	default void prepare(final Pipeline pipeline, final PassFormats formats) {
	}

	/**
	 * The resources of one set of a program layout (textures + samplers, static blocks, ring blocks).
	 * @param layout the layout of the set
	 * @param bindings one binding per binding of the layout
	 * @return the set
	 */
	ResourceSet createResourceSet(final SetLayout layout, final List<ResourceBinding> bindings);

	/**
	 * Replace part of a DYNAMIC buffer, at most once per frame (rule of §2.2: Vulkan applies it to the whole frame).
	 * @param target the buffer
	 * @param offset byte offset
	 * @param data the new content
	 */
	void upload(final GpuBuffer target, final long offset, final MemorySegment data);

	/**
	 * Replace a region of a texture: rows tightly packed, row 0 first, in the texture's format.
	 * @param target the texture
	 * @param region the region
	 * @param pixels the pixels
	 */
	void upload(final GpuTexture target, final TextureRegion region, final MemorySegment pixels);

	/**
	 * Tell the device the size of the window it draws into (the window system knows it, the device does not): the window
	 * target of the next frame has it.
	 * @param width width in pixels, more than 0
	 * @param height height in pixels, more than 0
	 * @throws IllegalStateException when a frame is open
	 */
	void setWindowSize(final int width, final int height);

	/**
	 * Start a frame: waits for its slot, recycles its ring, destroys what is retired.
	 * @return the frame, to close at the end
	 */
	Frame beginFrame();

	/**
	 * Deliver the window captures still pending ({@link Frame#captureWindow}): a backend that delivers them late (Vulkan, once the
	 * GPU finished their frame) waits for the frames submitted and runs their consumers now. Gale calls it when the application
	 * ends, before {@code onDestroy}, so that every consumer has run by then. Render thread, outside a frame. Nothing to do by
	 * default: OpenGL and the null device deliver in {@link Frame#close()}.
	 */
	default void flushCaptures() {
	}

	/**
	 * Destroy an object once no frame in flight can use it. Any thread.
	 * @param object the object, unusable from now on
	 */
	void destroyLater(final GpuObject object);

	/**
	 * Run the deletion of what the device does not own (the OpenGL names of a resource) once no frame in flight can
	 * use it, as {@link #destroyLater(GpuObject)} does for an object: on the render thread, when the frame
	 * {@code index + framesInFlight} begins, {@code index} being the last frame begun now. Deletions run in the order they
	 * were given; one asked while they run (a deletion that releases another resource) waits for its own frames. Any
	 * thread. Without frames nothing runs; {@link #close()} on the render thread runs what is left. Once the device is
	 * closed (or abandoned) the deletion is refused: the caller does the work itself.
	 * @param deletion the work, short, on the render thread; an exception it throws is logged
	 * @return true when the device took it, false when it is closed and will never run it
	 */
	boolean deferDestruction(final Runnable deletion);

	/** Destroy everything at once (the context is going away). */
	@Override
	void close();

	/**
	 * Drop the device without a single call to the graphic API: its context is lost or gone (the window recreates its
	 * canvas, the application ends without a context). Every object is marked destroyed, what waited for the frames is
	 * forgotten, and whatever the device registered elsewhere (a listener on a shared state cache) is removed. Any
	 * thread, even one with another context current; the device is closed afterwards.
	 * <p>
	 * A backend whose handles do not depend on a context (Vulkan) has nothing to fear from a lost one: it refuses every later call
	 * from any thread, and destroys its objects on the render thread, at once when abandoned there, else at the next
	 * {@link #close()} on it (RENDER_API.md section 2.1, "Fermer et abandonner").
	 */
	void abandon();
}
