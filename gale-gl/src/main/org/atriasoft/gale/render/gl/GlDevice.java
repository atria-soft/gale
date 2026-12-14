package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.diag.RenderReport;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.DeferredDeletions;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.DeviceLostException;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameFences;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.ImmediateUploads;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.RenderThreadGuard;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.UploadTracker;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.gl.ffi.GlFunctions;
import org.atriasoft.gale.render.gl.ffi.GlProcAddress;
import org.atriasoft.gale.window.GlContextSurface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The OpenGL 4.5 backend of the render API (RENDER_API.md sections 2 and 3): the objects (buffers, textures, samplers,
 * programs, pipelines, resource sets) and the frames. A frame waits for the fence of the frame that used its slot (two
 * frames in flight), recycles its region of the ring, then deletes what {@link #destroyLater} retired
 * {@code framesInFlight} frames ago; closing it puts its fence after its commands.
 * <p>
 * Everything runs on the render thread, the thread that makes the device, whose OpenGL context is current (checked,
 * {@link IllegalStateException}), except {@link #capabilities()}, {@link #destroyLater(GpuObject)} and
 * {@link #deferDestruction(Runnable)}. Objects are made
 * with direct state access: creating or filling one never touches a binding point. The device writes
 * state only through its {@link GlStateCache}.
 */
public final class GlDevice implements RenderDevice, ImmediateUploads {
	private static final Logger LOGGER = LoggerFactory.getLogger(GlDevice.class);
	/** Frames recorded while the GPU works (RENDER_API.md section 2.10): two, in GL too. */
	static final int FRAMES_IN_FLIGHT = 2;
	/** Vertex arrays kept, one per vertex layout (the cap the old vertex array cache had): past it, a RenderException. */
	static final int MAX_VERTEX_INPUTS = 2048;
	/** Region of the ring for one frame, before it grows. */
	static final long RING_REGION_BYTES = 4L << 20;
	private static final int TEXTURE_MAX_ANISOTROPY = 0x84FE;
	private static final int MAX_TEXTURE_MAX_ANISOTROPY = 0x84FF;
	/** Most errors drained before a creation: OpenGL keeps one flag per kind of error, fewer than this. */
	private static final int MAX_PENDING_ERRORS = 16;
	/** The system property that turns the checks of the creations and the labels on ({@code -Dgale.debug=true}, alias {@code gale.glDebug}). */
	public static final String DEBUG_PROPERTY = DebugSetting.PROPERTY;
	/** The system property that links the short calls as critical ({@code -Dgale.gl.critical=true}; they are ordinary calls by default). */
	public static final String CRITICAL_PROPERTY = "gale.gl.critical";

	private record Retired(GlObject object, long frame) {
	}

	private final GlStateCache cache;
	/** The functions of the context of this device and what it says it is. */
	private final GlApi api;
	/** What the state cache writes through: the calls of the functions of this device. */
	private final GlWriter writer;
	private final DeviceCapabilities caps;
	private final boolean anisotropy;
	private final Thread renderThread = Thread.currentThread();
	private final RenderThreadGuard guard = new RenderThreadGuard(this.renderThread);
	private final UploadTracker uploads = new UploadTracker();
	private final Set<GlObject> live = ConcurrentHashMap.newKeySet();
	private final ConcurrentLinkedQueue<Retired> retired = new ConcurrentLinkedQueue<>();
	/** What the device deletes for others (deferDestruction): the OpenGL names of the resources. */
	private final DeferredDeletions deletions = new DeferredDeletions();
	private final Map<SamplerDesc, GlSampler> samplers = new ConcurrentHashMap<>();
	private final Map<PipelineState, GlPipeline> pipelines = new ConcurrentHashMap<>();
	private final AtomicInteger pipelineIds = new AtomicInteger();
	private final Map<VertexLayout, GlVertexInput> vertexInputs = new HashMap<>();
	private final GlFramebuffers framebuffers;
	private final Object lifecycleLock = new Object();
	private final IntConsumer textureGone;
	private final FrameFences fences;
	private final int windowSamples;
	private final TextureFormat windowDepth;
	/** GL_MAX_LABEL_LENGTH: a longer label is an OpenGL error. */
	private final int maxLabelLength;
	/**
	 * Whether the creations read the OpenGL errors and name their objects: only in debug ({@link #wantsChecks}). A glGetError is
	 * a synchronization point of the driver and the resources re-create buffers several times per update: a release build
	 * checks nothing and labels nothing.
	 */
	private final boolean checks;
	/** The debug output of the context (lot S5.9): the callback of the driver's messages, null unless {@code gale.debug} turned it on. */
	private final GlDebugOutput debugOutput;
	/** Owns the upcall stub of {@link #debugOutput}, closed with the device (null when there is none). */
	private final Arena debugArena;
	/** GL_VENDOR, for the journal ({@link #report()}). */
	private final String vendor;
	private int windowWidth;
	private int windowHeight;
	private GlWindowTarget window;
	private GlRing ring;
	private GlFrame current;
	private volatile long lastBegun;
	private volatile boolean closed;

	/** The fences of the frames: glFenceSync, glClientWaitSync, glDeleteSync (a fence is the address of the sync object). */
	private static final class GlFences implements FrameFences.Source {
		private final GlFunctions gl;

		GlFences(final GlFunctions gl) {
			this.gl = gl;
		}

		@Override
		public long insert() {
			return this.gl.glFenceSync(Gl.GL_SYNC_GPU_COMMANDS_COMPLETE, 0).address();
		}

		@Override
		public boolean await(final long fence, final long timeoutNanos) {
			final int result = this.gl.glClientWaitSync(MemorySegment.ofAddress(fence), Gl.GL_SYNC_FLUSH_COMMANDS_BIT, timeoutNanos);
			if (result == Gl.GL_WAIT_FAILED) {
				throw new DeviceLostException("glClientWaitSync failed", "");
			}
			return result != Gl.GL_TIMEOUT_EXPIRED;
		}

		@Override
		public void delete(final long fence) {
			this.gl.glDeleteSync(MemorySegment.ofAddress(fence));
		}
	}

	/**
	 * A device on the context current on this thread, which becomes the render thread: the functions of the context are loaded here.
	 * @param provider where the addresses of the functions come from, asked with the context current (see {@link #loaderOf})
	 * @throws RenderException when the context is older than OpenGL 4.5, or has too few texture units
	 */
	public GlDevice(final GlProcAddress provider) {
		this(provider, new GlStateCache());
	}

	/**
	 * A device on the context current on this thread, which becomes the render thread.
	 * @param provider where the addresses of the functions come from
	 * @param cache the state cache the device writes through (a test gives its own recorder)
	 * @throws RenderException when the context is older than OpenGL 4.5, or has too few texture units
	 */
	GlDevice(final GlProcAddress provider, final GlStateCache cache) {
		this(provider, cache, GlDevice.criticalCallsAllowed() && !DebugSetting.enabled());
	}

	/**
	 * A device on the context current on this thread, which becomes the render thread.
	 * @param provider where the addresses of the functions come from
	 * @param cache the state cache the device writes through
	 * @param criticalCalls whether the short calls (states, bindings, uniforms) are made critical: never when a debug callback is
	 *            set (doc/SDL_S5.md section 3.5), so under {@code gale.debug} a critical table gets no callback (the log says so)
	 * @throws RenderException when the context is older than OpenGL 4.5, or has too few texture units
	 */
	GlDevice(final GlProcAddress provider, final GlStateCache cache, final boolean criticalCalls) {
		this.cache = Objects.requireNonNull(cache, "cache");
		GlApi loaded = GlApi.load(provider, criticalCalls);
		boolean critical = criticalCalls;
		if (critical && GlDevice.callbackSet(loaded)) {
			// a critical table never lives with a callback on its context: the driver may call back during a critical call (JVM crash)
			LOGGER.warn("the context has a debug callback already: this device falls back to calls that are not critical");
			loaded = GlApi.load(provider, false);
			critical = false;
		}
		this.api = loaded;
		this.writer = new GlWriter(this.api.gl);
		this.framebuffers = new GlFramebuffers(cache, this.api);
		this.fences = new FrameFences(new GlFences(this.api.gl), GlDevice.FRAMES_IN_FLIGHT);
		this.textureGone = name -> this.framebuffers.attachmentDeleted(name, false);
		final int combinedUnits = this.api.integer(Gl.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
		if (combinedUnits < 32) {
			throw new RenderException("device", "the slot scheme needs 32 texture units, the context has " + combinedUnits + " ("
					+ this.api.caps.describe() + ")", "");
		}
		// the same two enums in the EXT and ARB extensions, core in OpenGL 4.6
		final GlCaps context = this.api.caps;
		this.anisotropy = context.atLeast(46) || context.has(Gl.GL_ARB_TEXTURE_FILTER_ANISOTROPIC_EXTENSION_NAME)
				|| context.has(Gl.GL_EXT_TEXTURE_FILTER_ANISOTROPIC_EXTENSION_NAME);
		this.caps = queryCapabilities(this.api, this.anisotropy, context);
		this.maxLabelLength = this.api.integer(Gl.GL_MAX_LABEL_LENGTH);
		this.checks = GlDevice.wantsChecks(DebugSetting.enabled(), this.api.integer(Gl.GL_CONTEXT_FLAGS));
		final long foreign = DebugSetting.enabled() ? this.api.pointer(Gl.GL_DEBUG_CALLBACK_FUNCTION) : 0L;
		if (DebugSetting.enabled() && !critical && foreign == 0L) {
			this.debugArena = Arena.ofShared();
			this.debugOutput = new GlDebugOutput(this.debugArena);
			this.debugOutput.install(this.api.gl);
			LOGGER.info("OpenGL debug output on ({}context)", (this.api.integer(Gl.GL_CONTEXT_FLAGS) & Gl.GL_CONTEXT_FLAG_DEBUG_BIT) != 0 ? "debug " : "non-debug ");
		} else {
			this.debugArena = null;
			this.debugOutput = null;
			if (DebugSetting.enabled()) {
				// one callback per context: the output of a second device belongs to the device that set it (it stops with that device)
				LOGGER.info("OpenGL debug output is not set by this device: {}", critical ? "its short calls are critical, which a debug callback forbids"
						: "the context has a callback already (one per context: the messages go to the device that set it)");
			}
		}
		final String vendorName = this.api.string(Gl.GL_VENDOR);
		this.vendor = vendorName == null ? "" : vendorName;
		// OpenGL starts with dithering on and the pipelines of the API do not model it: it is off once for the context (no caller asks for it),
		// instead of every frame
		this.api.gl.glDisable(Gl.GL_DITHER);
		// the window: framebuffer 0, the size of the first viewport the context had (setWindowSize when it changes)
		final int[] viewport = new int[4];
		this.api.integers(Gl.GL_VIEWPORT, viewport);
		this.windowWidth = Math.max(1, viewport[2]);
		this.windowHeight = Math.max(1, viewport[3]);
		this.windowSamples = Math.max(1, this.api.framebufferParameter(0, Gl.GL_SAMPLES));
		this.windowDepth = windowDepthFormat();
		// a new context: what the API alone touches is unknown, the first draw writes what it needs
		this.cache.forgetApiState();
		// a texture deleted takes the framebuffers that use its name with it: the name may be a new texture tomorrow
		cache.addTextureDeletedListener(this.textureGone);
	}

	/** The depth format of the window, null when it has no depth buffer. */
	private TextureFormat windowDepthFormat() {
		if (this.api.framebufferAttachmentParameter(0, Gl.GL_DEPTH, Gl.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == Gl.GL_NONE) {
			return null;
		}
		final int depthBits = this.api.framebufferAttachmentParameter(0, Gl.GL_DEPTH, Gl.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE);
		int stencilBits = 0;
		if (this.api.framebufferAttachmentParameter(0, Gl.GL_STENCIL, Gl.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != Gl.GL_NONE) {
			stencilBits = this.api.framebufferAttachmentParameter(0, Gl.GL_STENCIL, Gl.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE);
		}
		if (depthBits >= 32) {
			return TextureFormat.DEPTH32F;
		}
		if (stencilBits > 0) {
			return TextureFormat.DEPTH24_STENCIL8;
		}
		return depthBits <= 16 ? TextureFormat.DEPTH16 : TextureFormat.DEPTH24;
	}

	private static DeviceCapabilities queryCapabilities(final GlApi api, final boolean anisotropy, final GlCaps context) {
		final float[] lineRange = new float[2];
		api.floats(Gl.GL_ALIASED_LINE_WIDTH_RANGE, lineRange);
		final Set<TextureFormat> color = EnumSet.noneOf(TextureFormat.class);
		final Set<TextureFormat> depth = EnumSet.noneOf(TextureFormat.class);
		for (final TextureFormat format : TextureFormat.values()) {
			(format.isDepth() ? depth : color).add(format);
		}
		// glPolygonOffsetClamp: core in 4.6, the same entry point in ARB_polygon_offset_clamp
		final boolean biasClamp = context.atLeast(46) || context.has(Gl.GL_ARB_POLYGON_OFFSET_CLAMP_EXTENSION_NAME);
		final float maxAnisotropy = anisotropy ? Math.max(1f, Math.min(16f, api.floating(GlDevice.MAX_TEXTURE_MAX_ANISOTROPY))) : 1f;
		// every power of two up to GL_MAX_SAMPLES: a renderbuffer takes any count the implementation has below its maximum
		final int maxSamples = Integer.highestOneBit(Math.max(1, api.integer(Gl.GL_MAX_SAMPLES)));
		return new DeviceCapabilities("gl", api.string(Gl.GL_VERSION), api.string(Gl.GL_RENDERER),
				GlDevice.FRAMES_IN_FLIGHT, api.integer(Gl.GL_MAX_TEXTURE_SIZE), maxSamples, 128,
				api.integer(Gl.GL_MAX_UNIFORM_BLOCK_SIZE), api.integer(Gl.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT),
				Math.min(16, api.integer(Gl.GL_MAX_TEXTURE_IMAGE_UNITS)), true, lineRange[1] > 1f, biasClamp, maxAnisotropy, color,
				depth, EnumSet.of(DepthResolve.ANY), DeviceCapabilities.powersOfTwoUpTo(maxSamples), color,
				// glBlitFramebuffer reads and writes every format; a depth blit is NEAREST (FrameRules), the colour ones filter linearly;
				// every format is sampled linearly, a depth texture too when it is not compared (the thumbnails of ege's shadow maps)
				EnumSet.allOf(TextureFormat.class), EnumSet.allOf(TextureFormat.class), EnumSet.allOf(TextureFormat.class));
	}

	/**
	 * Whether the short calls of a device are linked as critical: no, unless {@code -Dgale.gl.critical=true}. With a threaded driver
	 * (Mesa glthread, radeonsi) a state call is marshalled and may wait for room in the batch queue, behind draws that compile shader
	 * variants: a critical call would then hold back every safepoint of the JVM (doc/SDL_S5.md section 3.5). The critical table stays
	 * for the measure of S5.11 on a real GPU; a debug callback, which the drivers may call during a call, always rules it out.
	 * @return true only when the property says true
	 */
	/** @return whether the context has a debug callback (a debug context, or any call to glDebugMessageCallback), whoever set it */
	private static boolean callbackSet(final GlApi api) {
		final boolean debugContext = (api.integer(Gl.GL_CONTEXT_FLAGS) & Gl.GL_CONTEXT_FLAG_DEBUG_BIT) != 0;
		return (DebugSetting.enabled() || debugContext) && api.pointer(Gl.GL_DEBUG_CALLBACK_FUNCTION) != 0L;
	}

	/**
	 * Whether the arena of the debug stub may close: only when the callback was taken away on the render thread with the context current.
	 * Never after an abandon (the context may live on, with the callback set, until its window closes) nor from another thread.
	 * @param contextAlive false for an abandon
	 * @param onRenderThread whether the closing thread is the render thread
	 * @return true when the driver can no longer call the stub
	 */
	static boolean mayFreeDebugStub(final boolean contextAlive, final boolean onRenderThread) {
		return contextAlive && onRenderThread;
	}

	static boolean criticalCallsAllowed() {
		return "true".equalsIgnoreCase(System.getProperty(GlDevice.CRITICAL_PROPERTY));
	}

	/**
	 * The loader of the functions of the context of a window: {@code SDL_GL_GetProcAddress}, the window system's own, which on Wayland is
	 * EGL where the platform library would be GLX.
	 * @param surface the surface of a window that made its OpenGL context
	 * @return the loader, to ask with the context current on the calling thread
	 */
	public static GlProcAddress loaderOf(final GlContextSurface surface) {
		Objects.requireNonNull(surface, "surface");
		return name -> MemorySegment.ofAddress(surface.procAddress(name));
	}

	/**
	 * The functions of this device's context and what they came with.
	 * @return the table
	 */
	GlApi api() {
		return this.api;
	}

	/**
	 * The writer of the state cache of this device.
	 * @return the writer
	 */
	GlWriter writer() {
		return this.writer;
	}

	/**
	 * The state cache the device writes through.
	 * @return the cache
	 */
	public GlStateCache stateCache() {
		return this.cache;
	}

	GlStateCache cache() {
		return this.cache;
	}

	RenderThreadGuard guard() {
		return this.guard;
	}

	UploadTracker uploads() {
		return this.uploads;
	}

	@Override
	public DeviceCapabilities capabilities() {
		return this.caps;
	}

	private void requireUsable(final String operation) {
		this.guard.require(operation);
		if (this.closed) {
			throw new IllegalStateException(operation + ": the device is closed");
		}
	}

	/**
	 * Refuse an object that is not one of this device (or null).
	 * @param object the object
	 * @param what what it is used for, for the message
	 */
	void owned(final GpuObject object, final String what) {
		if (!(object instanceof final GlObject own) || own.owner() != this) {
			throw new IllegalArgumentException(what + ": " + object + " does not belong to this device");
		}
	}

	private <T extends GlObject> T track(final T object) {
		this.live.add(object);
		return object;
	}

	/**
	 * Count an object the device made for itself (the ring buffer) among the live ones, deleted when the device closes.
	 * @param object the object
	 * @return the object
	 */
	<T extends GlObject> T adopt(final T object) {
		return track(object);
	}

	/**
	 * Delete an object of the device itself once the frames in flight are over, without marking it destroyed: the slices of
	 * the ring buffer taken in the current frame stay usable until it ends.
	 * @param object the object
	 */
	void retireInternal(final GlObject object) {
		this.retired.add(new Retired(object, this.lastBegun));
	}

	/**
	 * Whether the creations check the OpenGL errors and label their objects.
	 * @param debug whether {@link DebugSetting#enabled()} (gale.debug or its alias gale.glDebug)
	 * @param contextFlags GL_CONTEXT_FLAGS of the context
	 * @return true when the property is {@code true} or the context is a debug context (KHR_debug is then active)
	 */
	static boolean wantsChecks(final boolean debug, final int contextFlags) {
		return debug || (contextFlags & Gl.GL_CONTEXT_FLAG_DEBUG_BIT) != 0;
	}

	/**
	 * The device for the journal: GL_RENDERER, GL_VENDOR, GL_VERSION and the driver's part of it, the debug output.
	 * @return the report of this device
	 */
	@Override
	public RenderReport report() {
		final String version = this.caps.apiVersion() == null ? "" : this.caps.apiVersion();
		return new RenderReport("gl", this.caps.deviceName(), "", this.vendor, "", GlDevice.driverInfo(version), "OpenGL " + version, this.checks, List.of(),
				Set.of());
	}

	/**
	 * The driver's part of GL_VERSION: what follows the version number and the profile ({@code 4.6 (Core Profile) Mesa 26.3.1} gives
	 * {@code Mesa 26.3.1}, {@code 4.6.0 NVIDIA 550.54.14} gives {@code NVIDIA 550.54.14}).
	 * @param version GL_VERSION
	 * @return the driver's part, empty when there is none
	 */
	static String driverInfo(final String version) {
		String rest = version.strip();
		final int space = rest.indexOf(' ');
		if (space < 0) {
			return "";
		}
		rest = rest.substring(space + 1).strip();
		if (rest.startsWith("(")) {
			final int close = rest.indexOf(')');
			rest = close < 0 ? "" : rest.substring(close + 1).strip();
		}
		return rest;
	}

	/**
	 * The debug output of the context: the counts of what the driver reported, under {@code -Dgale.debug=true}.
	 * @return the callback, null when the debug mode is off
	 */
	public GlDebugOutput debugOutput() {
		return this.debugOutput;
	}

	/** @return whether the creations check the OpenGL errors and label their objects (debug only) */
	public boolean checksCreations() {
		return this.checks;
	}

	/**
	 * Forget the OpenGL errors left by earlier calls before a creation: nothing else reads them, so without
	 * this a creation would take the error of some earlier call for its own.
	 */
	private void drainErrors() {
		if (!this.checks) {
			return;
		}
		for (int i = 0; i < GlDevice.MAX_PENDING_ERRORS; i++) {
			final int error = this.api.gl.glGetError();
			if (error == Gl.GL_NO_ERROR) {
				return;
			}
			LOGGER.debug("OpenGL error 0x{} left by an earlier call, before a creation of the device", Integer.toHexString(error));
		}
	}

	/** Raise a RenderException for an OpenGL error left by a creation call (out of memory...). */
	private void checkCreation(final String label) {
		if (!this.checks) {
			return;
		}
		final int error = this.api.gl.glGetError();
		if (error != Gl.GL_NO_ERROR) {
			throw new RenderException(label, "OpenGL error 0x" + Integer.toHexString(error) + " while creating the object", "");
		}
	}

	/** Name an object for the debug tools; a label the driver finds too long is cut (a longer one is an OpenGL error). */
	void objectLabel(final int identifier, final int name, final String label) {
		if (!this.checks) {
			return;
		}
		final String fitted = fitLabel(label, this.maxLabelLength);
		this.api.objectLabel(identifier, name, fitted);
		if (this.debugOutput != null) {
			this.debugOutput.label(identifier, name, fitted);
		}
	}

	/**
	 * Cut a label to what OpenGL takes: its UTF-8 bytes must be fewer than {@code maxLength}.
	 * @param label the label
	 * @param maxLength GL_MAX_LABEL_LENGTH
	 * @return the label, or its beginning
	 */
	static String fitLabel(final String label, final int maxLength) {
		if (label.getBytes(StandardCharsets.UTF_8).length < maxLength) {
			return label;
		}
		int end = Math.min(label.length(), Math.max(0, maxLength - 1));
		while (end > 0 && (Character.isHighSurrogate(label.charAt(end - 1))
				|| label.substring(0, end).getBytes(StandardCharsets.UTF_8).length >= maxLength)) {
			end--;
		}
		return label.substring(0, end);
	}

	/**
	 * Run something on native memory holding the data: a native segment is used where it is, a heap one is copied first (a call of
	 * OpenGL takes a pointer, which a heap segment is not). The native segment itself goes to the downcall: one from a confined arena
	 * owned by another thread throws a WrongThreadException, as in the Vulkan device.
	 * @param data the data
	 * @param use what to run on the native segment, which is valid during the call only
	 */
	static void withNative(final MemorySegment data, final Consumer<MemorySegment> use) {
		if (!data.scope().isAlive()) {
			throw new IllegalStateException("the memory segment of the data is closed (its arena was closed before the upload)");
		}
		if (data.isNative()) {
			use.accept(data);
			return;
		}
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment copy = arena.allocate(Math.max(1, data.byteSize()));
			copy.copyFrom(data);
			use.accept(copy);
		}
	}

	@Override
	public GpuBuffer createBuffer(final BufferDesc desc, final MemorySegment initialData) {
		requireUsable("createBuffer");
		RenderRules.checkBuffer(this.caps, desc, initialData);
		drainErrors();
		final int name = this.api.createBuffer();
		final boolean dynamic = desc.update() == BufferUpdate.DYNAMIC;
		final int flags = dynamic ? Gl.GL_DYNAMIC_STORAGE_BIT : 0;
		if (initialData != null && !dynamic) {
			withNative(initialData, data -> this.api.gl.glNamedBufferStorage(name, desc.size(), data, flags));
		} else {
			this.api.gl.glNamedBufferStorage(name, desc.size(), MemorySegment.NULL, flags);
			if (initialData != null && initialData.byteSize() > 0) {
				withNative(initialData, data -> this.api.gl.glNamedBufferSubData(name, 0L, initialData.byteSize(), data));
			}
		}
		try {
			checkCreation(desc.label());
		} catch (final RenderException e) {
			this.api.deleteBuffer(name);
			throw e;
		}
		objectLabel(Gl.GL_BUFFER, name, desc.label());
		return track(new GlBuffer(this, desc, name));
	}

	@Override
	public GpuTexture createTexture(final TextureDesc desc) {
		requireUsable("createTexture");
		RenderRules.checkTexture(this.caps, desc);
		final GlFormats.PixelFormat format = GlFormats.pixelFormat(desc.format());
		drainErrors();
		if (GlFormats.isRenderbuffer(desc)) {
			final int name = this.api.createRenderbuffer();
			if (desc.samples() > 1) {
				this.api.gl.glNamedRenderbufferStorageMultisample(name, desc.samples(), format.internalFormat(), desc.width(), desc.height());
			} else {
				this.api.gl.glNamedRenderbufferStorage(name, format.internalFormat(), desc.width(), desc.height());
			}
			try {
				checkCreation(desc.label());
			} catch (final RenderException e) {
				this.api.deleteRenderbuffer(name);
				throw e;
			}
			objectLabel(Gl.GL_RENDERBUFFER, name, desc.label());
			return track(new GlTexture(this, desc, name, 0, true));
		}
		final int target = GlFormats.target(desc.kind());
		final int name = this.api.createTexture(target);
		final int levels = desc.levelCount();
		switch (desc.kind()) {
		case TEXTURE_2D, CUBE -> this.api.gl.glTextureStorage2D(name, levels, format.internalFormat(), desc.width(), desc.height());
		case TEXTURE_2D_ARRAY -> this.api.gl.glTextureStorage3D(name, levels, format.internalFormat(), desc.width(), desc.height(), desc.layers());
		}
		// a texture is complete without a sampler (a draw without sampler samples it with these parameters)
		this.api.gl.glTextureParameteri(name, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_LINEAR);
		this.api.gl.glTextureParameteri(name, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_LINEAR);
		this.api.gl.glTextureParameteri(name, Gl.GL_TEXTURE_WRAP_S, Gl.GL_CLAMP_TO_EDGE);
		this.api.gl.glTextureParameteri(name, Gl.GL_TEXTURE_WRAP_T, Gl.GL_CLAMP_TO_EDGE);
		try {
			checkCreation(desc.label());
		} catch (final RenderException e) {
			this.api.deleteTexture(name);
			throw e;
		}
		objectLabel(Gl.GL_TEXTURE, name, desc.label());
		return track(new GlTexture(this, desc, name, target, false));
	}

	@Override
	public Sampler sampler(final SamplerDesc desc) {
		requireUsable("sampler");
		RenderRules.checkSampler(this.caps, desc);
		return this.samplers.computeIfAbsent(desc, this::createSampler);
	}

	private GlSampler createSampler(final SamplerDesc desc) {
		drainErrors();
		final int name = this.api.createSampler();
		samplerParameters(desc, new SamplerParameters() {
			@Override
			public void set(final int parameter, final int value) {
				GlDevice.this.api.gl.glSamplerParameteri(name, parameter, value);
			}

			@Override
			public void set(final int parameter, final float value) {
				GlDevice.this.api.gl.glSamplerParameterf(name, parameter, value);
			}

			@Override
			public void set(final int parameter, final float[] value) {
				try (GlScratch.Mark mark = GlDevice.this.api.scratch.mark()) {
					final MemorySegment data = GlDevice.this.api.scratch.allocate(4L * value.length, 4L);
					MemorySegment.copy(value, 0, data, ValueLayout.JAVA_FLOAT, 0L, value.length);
					GlDevice.this.api.gl.glSamplerParameterfv(name, parameter, data);
				}
			}
		});
		checkCreation("sampler");
		return new GlSampler(desc, name);
	}

	/** Where the parameters of a sampler go: a sampler object, or a texture object. */
	interface SamplerParameters {
		void set(int parameter, int value);

		void set(int parameter, float value);

		void set(int parameter, float[] value);
	}

	/**
	 * Write the parameters of a sampler description.
	 * @param desc the description
	 * @param target where they go
	 */
	void samplerParameters(final SamplerDesc desc, final SamplerParameters target) {
		target.set(Gl.GL_TEXTURE_MIN_FILTER, GlFormats.minFilter(desc.minFilter(), desc.mipFilter()));
		target.set(Gl.GL_TEXTURE_MAG_FILTER, GlFormats.magFilter(desc.magFilter()));
		target.set(Gl.GL_TEXTURE_WRAP_S, GlFormats.wrap(desc.wrapU()));
		target.set(Gl.GL_TEXTURE_WRAP_T, GlFormats.wrap(desc.wrapV()));
		target.set(Gl.GL_TEXTURE_WRAP_R, GlFormats.wrap(desc.wrapW()));
		target.set(Gl.GL_TEXTURE_BORDER_COLOR, GlFormats.borderColor(desc.border()));
		if (desc.compare() != null) {
			target.set(Gl.GL_TEXTURE_COMPARE_MODE, Gl.GL_COMPARE_REF_TO_TEXTURE);
			target.set(Gl.GL_TEXTURE_COMPARE_FUNC, GlFormats.compare(desc.compare()));
		} else {
			target.set(Gl.GL_TEXTURE_COMPARE_MODE, Gl.GL_NONE);
		}
		if (this.anisotropy && desc.maxAnisotropy() > 1f) {
			// at most caps.maxAnisotropy() (RenderRules.checkSampler)
			target.set(GlDevice.TEXTURE_MAX_ANISOTROPY, desc.maxAnisotropy());
		}
	}

	@Override
	public ShaderProgram loadProgram(final Uri vertex, final Uri fragment) {
		requireUsable("loadProgram");
		Objects.requireNonNull(vertex, "vertex");
		Objects.requireNonNull(fragment, "fragment");
		drainErrors();
		final long start = System.nanoTime();
		final GlProgram program = GlProgram.load(this, vertex, fragment);
		// a program compiled while the game runs costs a frame (the Perf: and Hitch: lines)
		Diagnostics.perf().compiled(System.nanoTime() - start);
		try {
			checkCreation(program.label());
		} catch (final RenderException e) {
			this.api.gl.glDeleteProgram(program.name());
			throw e;
		}
		objectLabel(Gl.GL_PROGRAM, program.name(), program.label());
		return track(program);
	}

	@Override
	public Pipeline pipeline(final PipelineState state, final String label) {
		requireUsable("pipeline");
		Objects.requireNonNull(label, "label");
		owned(state.program(), "pipeline program");
		RenderRules.checkPipeline(this.caps, state);
		synchronized (this.lifecycleLock) {
			// the program may have been sent to destroyLater from another thread since checkPipeline: look again under the lock
			RenderRules.requireAlive(state.program(), "pipeline program");
			return this.pipelines.computeIfAbsent(state, key -> track(
					new GlPipeline(this, key, GlPipelineState.of(((GlProgram) key.program()).name(), key), label, this.pipelineIds.incrementAndGet())));
		}
	}

	/**
	 * The vertex array object of a layout, made on first use; the draws bind their buffers into it by difference.
	 * @param layout the vertex layout of a pipeline
	 * @return its vertex input
	 */
	GlVertexInput vertexInput(final VertexLayout layout) {
		requireUsable("vertexInput");
		GlVertexInput input = this.vertexInputs.get(layout);
		if (input == null) {
			if (this.vertexInputs.size() >= GlDevice.MAX_VERTEX_INPUTS) {
				throw new RenderException("vertexInput", "more than " + GlDevice.MAX_VERTEX_INPUTS
						+ " distinct vertex layouts: a layout is shared by every pipeline that reads the same attributes, something makes one per object", "");
			}
			input = new GlVertexInput(this.api, layout);
			this.vertexInputs.put(layout, input);
		}
		return input;
	}

	/**
	 * Number of vertex arrays made (one per vertex layout).
	 * @return the count
	 */
	int vertexInputCount() {
		return this.vertexInputs.size();
	}

	/**
	 * The framebuffers of the passes, blits and readbacks, made on first use per set of attachments.
	 * @return the cache
	 */
	GlFramebuffers framebuffers() {
		return this.framebuffers;
	}

	@Override
	public ResourceSet createResourceSet(final SetLayout layout, final List<ResourceBinding> bindings) {
		requireUsable("createResourceSet");
		RenderRules.checkResourceSet(this.caps, layout, bindings);
		for (final ResourceBinding binding : bindings) {
			switch (binding) {
			case final ResourceBinding.Textures textures -> textures.textures().forEach(texture -> owned(texture, "resource set"));
			case final ResourceBinding.Block block -> owned(block.buffer(), "resource set");
			case final ResourceBinding.Ring ring -> {
			}
			}
		}
		return track(new GlResourceSet(this, "set" + layout.set(), layout, bindings));
	}

	/** The immediate uploads of gale's resources ({@link GlUploads#uploadTexture}). */
	@Override
	public void uploadTextureNow(final GpuTexture texture, final TextureRegion region, final MemorySegment pixels) {
		GlUploads.uploadTexture(texture, region, pixels);
	}

	/** The size of a buffer made for updates ({@link GlUploads#capacityFor}). */
	@Override
	public long updatableBufferSize(final long bytes) {
		return GlUploads.capacityFor(bytes);
	}

	/** Whether a buffer takes an update in place ({@link GlUploads#fitsInPlace}). */
	@Override
	public boolean fitsInPlace(final GpuBuffer buffer, final long bytes) {
		return GlUploads.fitsInPlace(buffer, bytes);
	}

	/** The immediate update of a DYNAMIC buffer ({@link GlUploads#uploadBuffer}). */
	@Override
	public void uploadBufferNow(final GpuBuffer buffer, final MemorySegment data) {
		GlUploads.uploadBuffer(buffer, data);
	}

	@Override
	public void upload(final GpuBuffer target, final long offset, final MemorySegment data) {
		requireUsable("upload");
		owned(target, "upload");
		if (((GlBuffer) target).isRing()) {
			throw new IllegalArgumentException("upload: " + target + " is the ring of the device, written through its transient slices");
		}
		RenderRules.checkBufferUpload(this.uploads, target, offset, data);
		if (data.byteSize() > 0) {
			withNative(data, segment -> this.api.gl.glNamedBufferSubData(((GlBuffer) target).name(), offset, data.byteSize(), segment));
		}
	}

	@Override
	public void upload(final GpuTexture target, final TextureRegion region, final MemorySegment pixels) {
		requireUsable("upload");
		owned(target, "upload");
		if (target.isWindow()) {
			throw new IllegalArgumentException("upload: " + target + " is a framebuffer the device does not own");
		}
		RenderRules.checkTextureUpload(this.uploads, target, region, pixels);
		final GlTexture texture = (GlTexture) target;
		final TextureDesc desc = texture.desc();
		final GlFormats.PixelFormat format = GlFormats.pixelFormat(desc.format());
		// the pixel storage state is global: the cache writes 1 only when it differs
		this.cache.unpackAlignment(1, this.writer);
		final int name = texture.name();
		withNative(pixels, data -> {
			switch (desc.kind()) {
			case TEXTURE_2D -> this.api.gl.glTextureSubImage2D(name, region.mipLevel(), region.x(), region.y(), region.width(), region.height(),
					format.format(), format.type(), data);
			case TEXTURE_2D_ARRAY, CUBE -> this.api.gl.glTextureSubImage3D(name, region.mipLevel(), region.x(), region.y(), region.layer(),
					region.width(), region.height(), 1, format.format(), format.type(), data);
			}
		});
	}

	/**
	 * Tell the device the size of the window (the surface it draws into): the window target of the next frame has it.
	 * @param width width in pixels
	 * @param height height in pixels
	 */
	@Override
	public void setWindowSize(final int width, final int height) {
		requireUsable("setWindowSize");
		if (width <= 0 || height <= 0) {
			throw new IllegalArgumentException("window size " + width + "x" + height);
		}
		if (this.current != null) {
			throw new IllegalStateException("setWindowSize: frame " + this.current.index() + " is open");
		}
		if (width != this.windowWidth || height != this.windowHeight) {
			final int previousWidth = this.windowWidth;
			final int previousHeight = this.windowHeight;
			this.windowWidth = width;
			this.windowHeight = height;
			this.window = null;
			followWindow(previousWidth, previousHeight, width, height);
		}
	}

	/**
	 * OpenGL sets the viewport and the scissor box once, when the context meets its window: a resize leaves them at the old
	 * size, and a draw of the API takes its viewport from the pass, but the tracker would keep the old rectangle of a larger window. A viewport (or a scissor box) that covered the whole window
	 * follows it; one the application chose, or that the tracker never saw while OpenGL has
	 * a chosen one, stays. Render thread, the context current (the window is resized between two frames).
	 * @param previousWidth the width of the window before
	 * @param previousHeight the height of the window before
	 * @param width the new width
	 * @param height the new height
	 */
	private void followWindow(final int previousWidth, final int previousHeight, final int width, final int height) {
		final GlState tracker = this.cache.tracker();
		final PixelRect viewport = tracker.getViewport();
		if (viewport == null ? GlDevice.coversWindow(glBox(Gl.GL_VIEWPORT), previousWidth, previousHeight)
				: GlDevice.coversWindow(viewport, previousWidth, previousHeight)) {
			this.api.gl.glViewport(0, 0, width, height);
			tracker.setViewport(0, 0, width, height);
		}
		final PixelRect scissor = tracker.getScissor();
		if (scissor == null ? GlDevice.coversWindow(glBox(Gl.GL_SCISSOR_BOX), previousWidth, previousHeight)
				: GlDevice.coversWindow(scissor, previousWidth, previousHeight)) {
			this.api.gl.glScissor(0, 0, width, height);
			tracker.setScissor(0, 0, width, height);
		}
	}

	private PixelRect glBox(final int parameter) {
		final int[] box = new int[4];
		this.api.integers(parameter, box);
		return new PixelRect(box[0], box[1], box[2], box[3]);
	}

	private static boolean coversWindow(final PixelRect box, final int width, final int height) {
		return box.x() == 0 && box.y() == 0 && box.width() == width && box.height() == height;
	}

	/**
	 * The window of the device as it is now (the target of the next frame), made again when its size changed.
	 * @return the window
	 */
	GlWindowTarget window() {
		if (this.window == null) {
			final GlTexture color = new GlTexture(this, new TextureDesc("window.color", TextureKind.TEXTURE_2D, TextureFormat.RGBA8,
					this.windowWidth, this.windowHeight, 1, 1, this.windowSamples,
					this.windowSamples > 1 ? EnumSet.of(TextureUsage.COLOR_TARGET) : EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_DST)));
			final GlTexture depth = this.windowDepth == null ? null
					: new GlTexture(this, new TextureDesc("window.depth", TextureKind.TEXTURE_2D, this.windowDepth, this.windowWidth,
							this.windowHeight, 1, 1, this.windowSamples, EnumSet.of(TextureUsage.DEPTH_TARGET)));
			this.window = new GlWindowTarget(color, depth, this.windowWidth, this.windowHeight, this.windowSamples);
		}
		return this.window;
	}

	/**
	 * The ring of the frames, made on the first slice a frame takes: a frame that takes none costs no
	 * ring. Render thread, a frame open.
	 * @return the ring
	 */
	GlRing ring() {
		if (this.ring == null) {
			this.ring = new GlRing(this, GlDevice.RING_REGION_BYTES, GlDevice.FRAMES_IN_FLIGHT);
			this.ring.beginFrame(this.lastBegun);
		}
		return this.ring;
	}

	@Override
	public Frame beginFrame() {
		requireUsable("beginFrame");
		if (this.current != null) {
			throw new IllegalStateException("beginFrame: frame " + this.current.index() + " is still open");
		}
		final long index = this.lastBegun + 1;
		// the frame that used this slot (index - framesInFlight) must be over before its region of the ring is written
		this.fences.awaitSlot(index);
		this.lastBegun = index;
		collectRetired(index);
		this.deletions.runDue(index, this.caps.framesInFlight());
		if (this.ring != null) {
			this.ring.beginFrame(index);
		}
		this.current = new GlFrame(this, index, window());
		return this.current;
	}

	/**
	 * Number of the last frame begun.
	 * @return the index, 0 before the first frame
	 */
	public long lastFrameIndex() {
		return this.lastBegun;
	}

	/**
	 * Number of frames whose fence the device has not waited for yet.
	 * @return 0 to framesInFlight
	 */
	public int framesInFlight() {
		return this.fences.inFlight();
	}

	/**
	 * Read the window as it is now (the back buffer: what the frame drew), rows top-down.
	 * @param target the window
	 * @return the pixels, RGBA8
	 */
	PixelData readWindow(final GlWindowTarget target) {
		final int width = target.width();
		final int height = target.height();
		final int previous = this.cache.tracker().getReadFramebuffer();
		this.cache.bindReadFramebuffer(0, this.writer);
		this.cache.packAlignment(1, this.writer);
		final int rowBytes = width * 4;
		final byte[] pixels = new byte[rowBytes * height];
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment read = arena.allocate((long) rowBytes * height);
			this.api.gl.glReadPixels(0, 0, width, height, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE, read);
			for (int row = 0; row < height; row++) {
				// OpenGL gives the bottom row first, PixelData starts at the top
				MemorySegment.copy(read, ValueLayout.JAVA_BYTE, (long) (height - 1 - row) * rowBytes, pixels, row * rowBytes, rowBytes);
			}
		} finally {
			this.cache.bindReadFramebuffer(previous, this.writer);
		}
		return new PixelData(width, height, TextureFormat.RGBA8, pixels);
	}

	/**
	 * A frame closed: its fence goes after its commands, the upload rule starts over.
	 * @param frame the frame
	 */
	void frameEnded(final GlFrame frame) {
		if (this.current == frame) {
			this.current = null;
		}
		this.fences.frameEnded(frame.index());
		frameEnded();
	}

	@Override
	public void destroyLater(final GpuObject object) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return; // release() at shutdown from another thread: everything is gone already
			}
			owned(object, "destroyLater");
			if (object instanceof final GlBuffer buffer && buffer.isRing() || object instanceof final GlTexture texture && texture.isWindow()) {
				throw new IllegalArgumentException("destroyLater: " + object + " belongs to the device");
			}
			final GlObject own = (GlObject) object;
			if (!own.markDestroyed()) {
				throw new IllegalStateException("destroyLater: " + object + " is already destroyed");
			}
			this.retired.add(new Retired(own, this.lastBegun));
			if (own instanceof final GlPipeline pipeline) {
				this.pipelines.remove(pipeline.state(), pipeline);
			} else if (own instanceof GlProgram) {
				// the pipelines of a program go with it
				this.pipelines.values().removeIf(pipeline -> {
					if (pipeline.state().program() == own && pipeline.markDestroyed()) {
						this.retired.add(new Retired(pipeline, this.lastBegun));
						return true;
					}
					return false;
				});
			}
		}
	}

	@Override
	public boolean deferDestruction(final Runnable deletion) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return false; // a release at shutdown from another thread: the caller does it
			}
			this.deletions.add(deletion, this.lastBegun);
			return true;
		}
	}

	/**
	 * Delete the objects whose {@code destroyLater} is {@code framesInFlight} frames old: {@link #beginFrame()} calls it,
	 * once the fence of the frame {@code frameIndex - framesInFlight} was waited for.
	 * @param frameIndex the frame that begins
	 */
	void collectRetired(final long frameIndex) {
		this.guard.require("collectRetired");
		this.retired.removeIf(entry -> {
			if (entry.frame() + this.caps.framesInFlight() <= frameIndex) {
				this.live.remove(entry.object());
				entry.object().release();
				return true;
			}
			return false;
		});
	}

	/** The frame is over: the next uploads start from scratch (a frame calls it when it closes). */
	void frameEnded() {
		this.uploads.frameEnded();
	}

	void bufferReleased(final GlBuffer buffer) {
		this.cache.bufferDeleted(buffer.name());
		for (final GlVertexInput input : this.vertexInputs.values()) {
			input.bufferDeleted(buffer.name());
		}
	}

	void programReleased(final GlProgram program) {
		this.cache.programDeleted(program.name());
	}

	void textureReleased(final GlTexture texture) {
		this.cache.textureDeleted(texture.name());
		this.framebuffers.attachmentDeleted(texture.name(), false);
	}

	/**
	 * A renderbuffer goes: the framebuffers that use it go with it.
	 * @param texture the attachment
	 */
	void attachmentReleased(final GlTexture texture) {
		this.framebuffers.attachmentDeleted(texture.name(), texture.isRenderbuffer());
	}

	/**
	 * Number of objects made and not yet deleted (the ones waiting in the destruction queue included).
	 * @return the count
	 */
	public int liveObjectCount() {
		return this.live.size();
	}

	/**
	 * Number of objects whose destroyLater was called and whose deletion waits for the frames in flight.
	 * @return the count
	 */
	public int pendingDestroyCount() {
		return this.retired.size();
	}

	/**
	 * Number of deletions given by {@link #deferDestruction(Runnable)} that wait for the frames in flight.
	 * @return the count
	 */
	public int pendingDeletionCount() {
		return this.deletions.size();
	}

	@Override
	public void close() {
		shutdown(true);
	}

	@Override
	public void abandon() {
		shutdown(false);
	}

	/**
	 * @param contextAlive false when the context is lost: no OpenGL call, no deferred deletion runs, whichever thread this
	 *            is (a new context may be current on the render thread, where these names mean other objects)
	 */
	private void shutdown(final boolean contextAlive) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return;
			}
			this.closed = true;
			this.cache.removeTextureDeletedListener(this.textureGone);
			final boolean onRenderThread = contextAlive && Thread.currentThread() == this.renderThread;
			for (final GlObject object : this.live) {
				object.markDestroyed();
				if (onRenderThread) {
					object.release();
				}
			}
			if (onRenderThread) {
				for (final GlSampler sampler : this.samplers.values()) {
					this.cache.samplerDeleted(sampler.name());
					this.api.deleteSampler(sampler.name());
				}
			}
			this.samplers.clear();
			if (onRenderThread) {
				for (final GlVertexInput input : this.vertexInputs.values()) {
					input.delete(this.cache);
				}
				this.framebuffers.clear();
				this.fences.close();
			}
			this.current = null;
			this.vertexInputs.clear();
			this.pipelines.clear();
			this.live.clear();
			this.retired.clear();
		}
		// the deletions given by others: now, with the context, on the render thread (out of the lock: one may release more,
		// refused now that the device is closed); dropped elsewhere, the context is going away
		if (contextAlive && Thread.currentThread() == this.renderThread) {
			this.deletions.runAll();
		}
		this.deletions.clear();
		this.closeDebugOutput(contextAlive);
	}

	/**
	 * Take the debug callback away and free its stub, after everything the device called (the deletions may produce messages). The stub is
	 * freed only when the callback was removed on the render thread with the context current; otherwise (abandon, which leaves a context
	 * that lives on until its window closes; another thread) it leaks, a few bytes, rather than leave the driver a dangling callback.
	 */
	private void closeDebugOutput(final boolean contextAlive) {
		if (this.debugOutput == null) {
			return;
		}
		final boolean safeToFree = GlDevice.mayFreeDebugStub(contextAlive, Thread.currentThread() == this.renderThread);
		if (safeToFree) {
			this.debugOutput.remove(this.api.gl, this.api.pointer(Gl.GL_DEBUG_CALLBACK_FUNCTION));
		}
		LOGGER.info(this.debugOutput.summary());
		if (safeToFree) {
			this.debugArena.close();
		} else {
			LOGGER.debug("the debug callback stub is left allocated (a few bytes): the context may still call it");
		}
	}
}
