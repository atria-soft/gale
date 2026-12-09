package org.atriasoft.gale.render.nil;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.DeferredDeletions;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderDevice;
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
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.shader.NativeOutputs;

/**
 * The device of the tests: accepts everything the common validation accepts, draws nothing, reads back black, and
 * counts what happens (draws, passes, uploads, destructions). Frames, deferred destruction (an object goes
 * {@code framesInFlight} frames after its destroyLater) and the render thread rule behave as on a real backend, so an
 * application or a resource lifecycle runs in a headless test. The render thread is the thread that makes the device
 * (see {@link #bindRenderThread}).
 */
public final class NullDevice implements RenderDevice {
	/** Window size of a new device. */
	public static final int DEFAULT_WIDTH = 800;
	/** Window size of a new device. */
	public static final int DEFAULT_HEIGHT = 600;
	private static final long RING_REGION_BYTES = 1L << 20;

	private record Retired(NullObject object, long frame) {
	}

	private final DeviceCapabilities caps;
	private final RenderThreadGuard guard = new RenderThreadGuard();
	private final UploadTracker uploads = new UploadTracker();
	private final Set<NullObject> live = ConcurrentHashMap.newKeySet();
	private final ConcurrentLinkedQueue<Retired> retired = new ConcurrentLinkedQueue<>();
	/** What the device deletes for others (deferDestruction). */
	private final DeferredDeletions deletions = new DeferredDeletions();
	private final Map<SamplerDesc, Sampler> samplers = new ConcurrentHashMap<>();
	private final Map<PipelineState, NullPipeline> pipelines = new ConcurrentHashMap<>();
	private final Map<String, ProgramReflection> knownPrograms = new ConcurrentHashMap<>();
	private final Object lifecycleLock = new Object();
	private final AtomicInteger pipelineIds = new AtomicInteger();
	private final AtomicLong destroyed = new AtomicLong();
	private final AtomicLong frames = new AtomicLong();
	private final AtomicLong passes = new AtomicLong();
	private final AtomicLong draws = new AtomicLong();
	private final AtomicLong drawnVertices = new AtomicLong();
	private final AtomicLong uploadedBytes = new AtomicLong();
	private final NullRing vertexRing;
	private final NullRing indexRing;
	private final NullRing uniformRing;
	private volatile long lastBegun;
	private volatile boolean closed;
	private NullFrame current;
	private NullWindowTarget window;
	private int windowWidth = DEFAULT_WIDTH;
	private int windowHeight = DEFAULT_HEIGHT;

	/** A device with {@link #defaultCapabilities()}, rendering on the calling thread. */
	public NullDevice() {
		this(defaultCapabilities());
	}

	/**
	 * A device with given capabilities (to test what a caller does without wireframe, or without a depth format).
	 * @param caps the capabilities
	 */
	public NullDevice(final DeviceCapabilities caps) {
		this.caps = Objects.requireNonNull(caps, "caps");
		this.vertexRing = new NullRing(this, "ring.vertices", BufferUsage.VERTEX, RING_REGION_BYTES, caps.framesInFlight(), 16);
		this.indexRing = new NullRing(this, "ring.indices", BufferUsage.INDEX, RING_REGION_BYTES, caps.framesInFlight(), 16);
		this.uniformRing = new NullRing(this, "ring.uniforms", BufferUsage.UNIFORM, RING_REGION_BYTES, caps.framesInFlight(),
				caps.uniformOffsetAlignment());
	}

	/**
	 * The capabilities of a null device: 2 frames in flight, 16384 textures, 8 samples, 128 bytes of push
	 * constants, 16 KiB blocks aligned on 256, wireframe, wide lines, depth bias clamp, anisotropy 16, every format and
	 * depth resolve mode.
	 * @return the capabilities
	 */
	public static DeviceCapabilities defaultCapabilities() {
		return new DeviceCapabilities("null", "1.0", "null device", 2, 16384, 8, 128, 16384, 256, 16, true, true, true, 16f,
				EnumSet.of(TextureFormat.RGBA8, TextureFormat.RGBA8_SRGB, TextureFormat.BGRA8, TextureFormat.R8, TextureFormat.RG8,
						TextureFormat.RGBA16F, TextureFormat.R32F),
				EnumSet.of(TextureFormat.DEPTH16, TextureFormat.DEPTH24, TextureFormat.DEPTH32F, TextureFormat.DEPTH24_STENCIL8),
				EnumSet.allOf(DepthResolve.class));
	}

	/** Make the calling thread the render thread (a test that builds the device on one thread and draws on another). */
	public void bindRenderThread() {
		this.guard.rebind(Thread.currentThread());
	}

	RenderThreadGuard guard() {
		return this.guard;
	}

	UploadTracker uploads() {
		return this.uploads;
	}

	NullRing vertexRing() {
		return this.vertexRing;
	}

	NullRing indexRing() {
		return this.indexRing;
	}

	NullRing uniformRing() {
		return this.uniformRing;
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
		if (!(object instanceof final NullObject own) || own.owner() != this) {
			throw new IllegalArgumentException(what + ": " + object + " does not belong to this device");
		}
	}

	private <T extends NullObject> T track(final T object) {
		this.live.add(object);
		return object;
	}

	@Override
	public GpuBuffer createBuffer(final BufferDesc desc, final MemorySegment initialData) {
		requireUsable("createBuffer");
		RenderRules.checkBuffer(this.caps, desc, initialData);
		return track(new NullBuffer(this, desc));
	}

	@Override
	public GpuTexture createTexture(final TextureDesc desc) {
		requireUsable("createTexture");
		RenderRules.checkTexture(this.caps, desc);
		return track(new NullTexture(this, desc, false));
	}

	@Override
	public Sampler sampler(final SamplerDesc desc) {
		requireUsable("sampler");
		RenderRules.checkSampler(this.caps, desc);
		return this.samplers.computeIfAbsent(desc, NullSampler::new);
	}

	/**
	 * Tell what a program is made of: {@link #loadProgram} of these two URIs then returns this reflection, whatever the
	 * build outputs next to them say.
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @param reflection what the build would say about the program
	 */
	public void registerProgram(final Uri vertex, final Uri fragment, final ProgramReflection reflection) {
		this.knownPrograms.put(vertex + "|" + fragment, Objects.requireNonNull(reflection, "reflection"));
	}

	/**
	 * Make a program from a reflection, without URIs.
	 * @param label name of the program
	 * @param reflection what the build would say about it
	 * @return the program
	 */
	public ShaderProgram createProgram(final String label, final ProgramReflection reflection) {
		requireUsable("createProgram");
		return track(new NullProgram(this, label, Objects.requireNonNull(reflection, "reflection")));
	}

	/**
	 * A program: the reflection given by {@link #registerProgram}, else the one of the build outputs of a native program
	 * ({@code X.refl.json}, read and checked as the OpenGL device does), else none (a legacy program, whose reflection only
	 * a GL context can give, has nothing to bind; but a {@code #version 450} source with no outputs is refused, as the OpenGL
	 * device does: the shader build did not run).
	 * @throws org.atriasoft.gale.render.RenderException when the build outputs of a native program are missing, stale or
	 *         do not link, or when only one stage is native
	 */
	@Override
	public ShaderProgram loadProgram(final Uri vertex, final Uri fragment) {
		requireUsable("loadProgram");
		ProgramReflection reflection = this.knownPrograms.get(vertex + "|" + fragment);
		if (reflection == null) {
			if (NativeOutputs.isNative(vertex, fragment)) {
				reflection = NativeOutputs.program(vertex, fragment);
			} else {
				// legacy by its outputs: refused as the OpenGL device does when the sources are native (the build did not run)
				NativeOutputs.rejectUnbuilt(vertex + " + " + fragment, sourceOf(vertex), sourceOf(fragment));
				reflection = ProgramReflection.EMPTY;
			}
		}
		return track(new NullProgram(this, vertex + " + " + fragment, reflection));
	}

	/** The text of a shader, null when there is none (a program of a test whose files do not exist is not refused for it). */
	private static String sourceOf(final Uri stage) {
		return stage.exist() ? Uri.getAllDataString(stage) : null;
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
			return this.pipelines.computeIfAbsent(state, key -> track(new NullPipeline(this, key, label, this.pipelineIds.incrementAndGet())));
		}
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
		return track(new NullResourceSet(this, "set" + layout.set(), layout, bindings));
	}

	@Override
	public void upload(final GpuBuffer target, final long offset, final MemorySegment data) {
		requireUsable("upload");
		owned(target, "upload");
		RenderRules.checkBufferUpload(this.uploads, target, offset, data);
		this.uploadedBytes.addAndGet(data.byteSize());
	}

	@Override
	public void upload(final GpuTexture target, final TextureRegion region, final MemorySegment pixels) {
		requireUsable("upload");
		owned(target, "upload");
		RenderRules.checkTextureUpload(this.uploads, target, region, pixels);
		this.uploadedBytes.addAndGet(pixels.byteSize());
	}

	@Override
	public Frame beginFrame() {
		requireUsable("beginFrame");
		if (this.current != null && !this.current.rules().isClosed()) {
			throw new IllegalStateException("beginFrame: frame " + this.current.index() + " is still open");
		}
		final long index = this.lastBegun + 1;
		this.lastBegun = index;
		retire(index);
		this.deletions.runDue(index, this.caps.framesInFlight());
		this.vertexRing.beginFrame();
		this.indexRing.beginFrame();
		this.uniformRing.beginFrame();
		this.frames.incrementAndGet();
		this.current = new NullFrame(this, index);
		return this.current;
	}

	private void retire(final long frameIndex) {
		this.retired.removeIf(entry -> {
			if (entry.frame() + this.caps.framesInFlight() <= frameIndex) {
				this.live.remove(entry.object());
				this.destroyed.incrementAndGet();
				return true;
			}
			return false;
		});
	}

	@Override
	public void destroyLater(final GpuObject object) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return; // release() at shutdown from another thread: everything is gone already
			}
			owned(object, "destroyLater");
			final NullObject own = (NullObject) object;
			if (!own.markDestroyed()) {
				throw new IllegalStateException("destroyLater: " + object + " is already destroyed");
			}
			this.retired.add(new Retired(own, this.lastBegun));
			if (own instanceof final NullPipeline pipeline) {
				this.pipelines.remove(pipeline.state(), pipeline);
			} else if (own instanceof ShaderProgram) {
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

	@Override
	public void close() {
		shutdown(true);
	}

	@Override
	public void abandon() {
		shutdown(false);
	}

	/**
	 * @param contextAlive false when the context is lost: no deferred deletion runs, whichever thread this is
	 */
	private void shutdown(final boolean contextAlive) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return;
			}
			this.closed = true;
			for (final NullObject object : this.live) {
				object.markDestroyed();
				this.destroyed.incrementAndGet();
			}
			this.live.clear();
			this.retired.clear();
			this.pipelines.clear();
		}
		// as on a real backend: what is left runs now on the render thread (out of the lock), is dropped elsewhere
		if (contextAlive && this.guard.isRenderThread()) {
			this.deletions.runAll();
		}
		this.deletions.clear();
	}

	/**
	 * The window of the device: a colour and a depth texture of the window size, made on first use.
	 * @return the window target
	 */
	WindowTarget window() {
		if (this.window == null) {
			buildWindow();
		}
		return this.window;
	}

	private void buildWindow() {
		final NullTexture color = track(new NullTexture(this, new TextureDesc("window.color", TextureKind.TEXTURE_2D, TextureFormat.RGBA8,
				this.windowWidth, this.windowHeight, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)), true));
		final NullTexture depth = track(new NullTexture(this, new TextureDesc("window.depth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24,
				this.windowWidth, this.windowHeight, 1, 1, 1, EnumSet.of(TextureUsage.DEPTH_TARGET)), true));
		this.window = new NullWindowTarget(color, depth, this.windowWidth, this.windowHeight);
	}

	/**
	 * Resize the window: its textures are made again (the old ones go through destroyLater) for the next frame.
	 * @param width new width
	 * @param height new height
	 */
	@Override
	public void setWindowSize(final int width, final int height) {
		requireUsable("setWindowSize");
		if (width <= 0 || height <= 0) {
			throw new IllegalArgumentException("window size " + width + "x" + height);
		}
		if (this.current != null && !this.current.rules().isClosed()) {
			throw new IllegalStateException("setWindowSize: frame " + this.current.index() + " is open");
		}
		if (this.window != null) {
			destroyLater(this.window.color().texture());
			destroyLater(this.window.depth().texture());
			this.window = null;
		}
		this.windowWidth = width;
		this.windowHeight = height;
	}

	void passStarted() {
		this.passes.incrementAndGet();
	}

	void drawn(final int vertices) {
		this.draws.incrementAndGet();
		this.drawnVertices.addAndGet(vertices);
	}

	/**
	 * Number of frames begun.
	 * @return the count
	 */
	public long frameCount() {
		return this.frames.get();
	}

	/**
	 * Number of passes begun.
	 * @return the count
	 */
	public long passCount() {
		return this.passes.get();
	}

	/**
	 * Number of draw calls (draw and drawIndexed) accepted.
	 * @return the count
	 */
	public long drawCalls() {
		return this.draws.get();
	}

	/**
	 * Number of vertices (or indices) sent by the accepted draw calls.
	 * @return the count
	 */
	public long drawnVertexCount() {
		return this.drawnVertices.get();
	}

	/**
	 * Bytes given to upload() so far.
	 * @return the byte count
	 */
	public long uploadedBytes() {
		return this.uploadedBytes.get();
	}

	/**
	 * Objects made and not yet really destroyed (the ones waiting in the destruction queue included; the window
	 * textures too once a frame asked for them).
	 * @return the count
	 */
	public int liveObjectCount() {
		return this.live.size();
	}

	/**
	 * Objects really destroyed: {@code framesInFlight} frames after their destroyLater, or when the device closes.
	 * @return the count
	 */
	public long destroyedObjectCount() {
		return this.destroyed.get();
	}

	/**
	 * Objects whose destroyLater was called and whose destruction is still waiting for the frames in flight.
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

	/**
	 * Number of different pipelines made (the cache size).
	 * @return the count
	 */
	public int pipelineCount() {
		return this.pipelines.size();
	}

	/**
	 * Tell if an object was really destroyed (its destroyLater and {@code framesInFlight} frames are over).
	 * @param object an object of this device
	 * @return true when it is gone for good
	 */
	public boolean isReleased(final GpuObject object) {
		owned(object, "isReleased");
		return object.isDestroyed() && !this.live.contains(object);
	}
}
