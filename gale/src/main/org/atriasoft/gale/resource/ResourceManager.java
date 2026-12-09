package org.atriasoft.gale.resource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.RenderDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registry and life cycle of the resources of a context.
 * <p>
 * A resource registers itself when it is built (count of references 1), is
 * shared by name through {@link #localKeep(String)} (the caller then calls
 * {@link Resource#keep()}), and leaves the registry when its count of
 * references falls to 0 ({@link Resource#release()}). Its clean-up (the
 * deletion of its OpenGL objects) then goes through the deferred destruction of
 * the render device ({@link #setRenderDevice(RenderDevice)}): on the render
 * thread, when the second frame after the release begins, whichever thread
 * released it. Without a device (none made yet, a test) it runs at once on the
 * render thread, otherwise at the next {@link #updateContext()}.
 * <p>
 * Thread safety: every method may be called from any thread. The lists are
 * guarded by one private lock, never held while a resource runs (upload,
 * clean-up) nor while the device is called, so a resource may create, keep or
 * release other resources from its callbacks. {@link #updateContext()} must be
 * called by the thread that owns the OpenGL context.
 */
public class ResourceManager {
	static final Logger LOGGER = LoggerFactory.getLogger(ResourceManager.class);
	private static final int MAX_RESOURCE_LEVEL = 9;
	/** Minimum time between two journal lines about the number of living resources. */
	private static final long COUNT_LOG_PERIOD_NS = 1_000_000_000L;

	/** Guards every list and the reference counts; never held while a resource callback runs. */
	private final Object lock = new Object();
	/** The living resources: registered and not released. */
	private final List<Resource> resourceList = new ArrayList<>();
	/** Resources to send to the graphic card at the next {@link #updateContext()}. */
	private final List<Resource> resourceListToUpdate = new ArrayList<>();
	/** Released resources whose OpenGL objects are deleted at the next {@link #updateContext()}. */
	private final List<Resource> resourceListToDestroy = new ArrayList<>();
	/**
	 * Released resources whose clean-up waits for the frames in flight of the device; whoever takes one out of it (the
	 * device's deletion, an update once the device is gone, a lost context) cleans it up, once.
	 */
	private final Set<Resource> retired = Collections.newSetFromMap(new IdentityHashMap<>());
	/** The device whose frames time the clean-ups; null: at once on the render thread, at the next update otherwise. */
	private volatile RenderDevice device = null;
	/** The works asked off the render thread, run at the next {@link #updateContext()}. */
	private final List<Runnable> glTasks = new ArrayList<>();
	/** The thread that draws, null outside a draw and a close ({@link #enterRenderThread()}). */
	private volatile Thread renderThread;
	private volatile boolean contextHasBeenRemoved = true;
	private volatile boolean exiting = false;
	private int lastLoggedCount = -1;
	private long lastCountLogTime = 0;

	/**
	 * initialize the internal variable
	 */
	public ResourceManager() {

	}

	/**
	 * special end of application
	 */
	public void applicationExiting() {
		contextHasBeenDestroyed();
		this.exiting = true;
	}

	/**
	 * Called by the context after each drawing: runs the pending works for the render thread and
	 * journals (DEBUG) the number of living resources when it changed.
	 */
	public void cleanInternalRemoved() {
		updateContext();
		logLivingCount();
	}

	/**
	 * Time the clean-ups by the frames of {@code device} (the context gives it its render device): a resource released from
	 * now on is cleaned up through {@link RenderDevice#deferDestruction(Runnable)}. Those still waiting for the frames of the
	 * device it replaces wait for the frames of the new one; with null (the device goes: no frame comes any more), they are
	 * cleaned up at the next {@link #updateContext()}, or by {@link #contextHasBeenDestroyed()}.
	 * @param device the render device, null for none
	 */
	public void setRenderDevice(final RenderDevice device) {
		final List<Resource> waiting;
		synchronized (this.lock) {
			if (this.device == device) {
				return;
			}
			this.device = device;
			if (device == null || this.retired.isEmpty()) {
				return;
			}
			waiting = new ArrayList<>(this.retired);
		}
		for (final Resource it : waiting) {
			deferToDevice(device, it);
		}
	}

	/**
	 * The render device the resources make their objects with (textures, buffers, programs of the render API), the one
	 * the context gave; any thread.
	 * @return the device, null when the context has none (no OpenGL context yet, a test, or the application closing)
	 */
	public RenderDevice getRenderDevice() {
		return this.device;
	}

	/**
	 * Queue the clean-up of a retired resource on {@code frames}; a closed device refuses it, and the resource takes the way
	 * it had without a device.
	 */
	private void deferToDevice(final RenderDevice frames, final Resource object) {
		if (frames.deferDestruction(() -> destroyRetired(object, frames))) {
			return;
		}
		final boolean now;
		synchronized (this.lock) {
			if (!this.retired.remove(object)) {
				return; // cleaned up already
			}
			now = isOnRenderThread();
			if (!now) {
				this.resourceListToDestroy.add(object);
			}
		}
		if (now) {
			destroy(object);
		}
	}

	/**
	 * Number of released resources whose clean-up has not run yet (waiting for the frames of the device, or for an update).
	 * @return the count
	 */
	public int getPendingCleanUpCount() {
		synchronized (this.lock) {
			return this.resourceListToDestroy.size() + this.retired.size();
		}
	}

	/**
	 * This is to inform the resources manager that we have no more openGl context ...
	 */
	public void contextHasBeenDestroyed() {
		final List<Resource> living;
		synchronized (this.lock) {
			living = new ArrayList<>(this.resourceList);
		}
		for (final Resource it : living) {
			it.removeContextToLate();
		}
		// The released resources forget their OpenGL ids, then their clean-up runs (it gives back the resources
		// they hold: a program its shaders) until none is left.
		while (true) {
			final List<Resource> destroyed;
			synchronized (this.lock) {
				destroyed = new ArrayList<>(this.resourceListToDestroy);
				this.resourceListToDestroy.clear();
				// those waiting for frames too: their names are gone with the context, the device will find nothing left
				destroyed.addAll(this.retired);
				this.retired.clear();
			}
			if (destroyed.isEmpty()) {
				break;
			}
			for (final Resource it : destroyed) {
				it.removeContextToLate();
				destroy(it);
			}
		}
		synchronized (this.lock) {
			// The OpenGL objects are gone with the context: nothing left to delete.
			this.glTasks.clear();
		}
		// no context preent ...
		this.contextHasBeenRemoved = true;
	}

	/**
	 * display in the log all the resources loaded ...
	 */
	public void display() {
		LOGGER.info("Resources loaded : ");
		for (final Resource it : snapshot()) {
			LOGGER.info("    [{}]{}='{}' {} elements", it.getId(), it.getClass().getCanonicalName(), it.getName(), it.getCount());
		}
		LOGGER.info("Resources ---");
	}

	/**
	 * Number of living resources: registered and not released yet.
	 * @return the number of resources the manager holds.
	 */
	public int getResourceCount() {
		synchronized (this.lock) {
			return this.resourceList.size();
		}
	}

	/**
	 * Register a resource (done by the constructor of {@link Resource}). A
	 * resource registered already, or released, is not added again.
	 * @param object The resource to register.
	 */
	public void localAdd(final Resource object) {
		synchronized (this.lock) {
			if (object.registered || object.released) {
				return;
			}
			object.registered = true;
			this.resourceList.add(object);
		}
	}

	/**
	 * Find a living resource by its name. The reference count is NOT increased:
	 * a factory that hands the resource out calls {@link Resource#keep()}, or
	 * uses {@link #localKeepAndRetain(String)} that does both at once.
	 * @param filename Name of the resource.
	 * @return the resource, or null if no living resource has this name.
	 */
	public Resource localKeep(final String filename) {
		synchronized (this.lock) {
			return find(filename);
		}
	}

	public Resource localKeep(final Uri uri) {
		return localKeep(uri.toString());
	}

	/**
	 * Find a living resource by its name and keep it (reference count + 1), in one
	 * step: it cannot be released by another thread in between.
	 * @param filename Name of the resource.
	 * @return the resource, kept, or null if no living resource has this name.
	 */
	public Resource localKeepAndRetain(final String filename) {
		synchronized (this.lock) {
			final Resource out = find(filename);
			if (out != null) {
				out.count++;
			}
			return out;
		}
	}

	private Resource find(final String filename) {
		if (filename == null || filename.contentEquals(Resource.NO_NAME_RESOURCE)) {
			return null;
		}
		for (final Resource it : this.resourceList) {
			final String name = it.getName();
			if (name == null || name.contentEquals(Resource.NO_NAME_RESOURCE)) {
				continue;
			}
			if (name.contentEquals(filename)) {
				return it;
			}
		}
		return null;
	}

	/** Reference count + 1 (see {@link Resource#keep()}). */
	void keep(final Resource object) {
		synchronized (this.lock) {
			if (object.released) {
				LOGGER.error("keep() on the released resource [{}] '{}': it is not brought back", object.getId(), object.getName(),
						new IllegalStateException("resource already released"));
				return;
			}
			object.count++;
		}
	}

	/**
	 * Reference count - 1 (see {@link Resource#release()}); at 0 the resource leaves
	 * the manager and its OpenGL objects are deleted: on the render thread once the
	 * frames in flight of the device are over; without a device at once on the
	 * OpenGL thread, at the next {@link #updateContext()} otherwise.
	 */
	void release(final Resource object) {
		final RenderDevice frames;
		synchronized (this.lock) {
			if (object.released) {
				LOGGER.warn("release() on the resource [{}] '{}' already released", object.getId(), object.getName(),
						new IllegalStateException("resource released twice"));
				return;
			}
			object.count--;
			if (object.count > 0) {
				return;
			}
			object.released = true;
			removeIdentity(this.resourceList, object);
			removeIdentity(this.resourceListToUpdate, object);
			object.registered = false;
			frames = this.device;
			if (frames != null) {
				this.retired.add(object);
			} else if (!isOnRenderThread()) {
				this.resourceListToDestroy.add(object);
				return;
			}
		}
		if (frames != null) {
			// the frames in flight may still draw with it: cleaned up on the render thread once they are over
			deferToDevice(frames, object);
			return;
		}
		destroy(object);
	}

	/**
	 * The deletion a device runs for a released resource: its clean-up, unless someone did it already, or the manager gave the
	 * resource to another device since (the frames of that one time it; the one it was queued on may close before).
	 */
	private void destroyRetired(final Resource object, final RenderDevice queuedOn) {
		synchronized (this.lock) {
			final RenderDevice current = this.device;
			if (current != null && current != queuedOn) {
				return; // the replacement device's queue owns it
			}
			if (!this.retired.remove(object)) {
				return; // cleaned up already: the device went before its frames, or the context was lost
			}
		}
		destroy(object);
	}

	private static void removeIdentity(final List<Resource> list, final Resource object) {
		for (int iii = list.size() - 1; iii >= 0; iii--) {
			if (list.get(iii) == object) {
				list.remove(iii);
			}
		}
	}

	private static void destroy(final Resource object) {
		LOGGER.trace("Destroy resource [{}] '{}'", object.getId(), object.getName());
		try {
			object.cleanUp();
		} catch (final RuntimeException ex) {
			LOGGER.error("Cannot clean up the resource [{}] '{}'", object.getId(), object.getName(), ex);
		}
	}

	/**
	 * Tell if the caller is the render thread, as the context marks it while it draws and closes ({@link #enterRenderThread()}),
	 * under any backend (it is true in the middle of a Vulkan frame too, see {@link #runOnGlThread(Runnable)}).
	 * @return true on the render thread while gale draws or closes
	 */
	public boolean isOnRenderThread() {
		return Thread.currentThread() == this.renderThread;
	}

	/**
	 * The caller is the render thread from now on, until {@link #leaveRenderThread()}: the context calls it when it draws and when
	 * it closes, on the thread that owns the graphic context.
	 */
	public void enterRenderThread() {
		this.renderThread = Thread.currentThread();
	}

	/** The caller is no longer the render thread ({@link #enterRenderThread()}). */
	public void leaveRenderThread() {
		if (this.renderThread == Thread.currentThread()) {
			this.renderThread = null;
		}
	}

	/**
	 * Run a work on the render thread: at once if the caller is on it, at the next {@link #updateContext()} otherwise. Used to
	 * give the objects of the render device back from a thread that cannot (UI callbacks).
	 * <p>
	 * "On the render thread" is true on every backend, OpenGL, Vulkan and null, for as long as the context draws or closes
	 * ({@link #enterRenderThread()}). Since R4.6h that includes the middle of a Vulkan frame: the work then runs at once, where it
	 * waited for the next update when the facade that told the thread had a context said no under Vulkan. That is safe because
	 * what the callers do there ends in {@link org.atriasoft.gale.render.RenderDevice#destroyLater} (or
	 * {@code deferDestruction}): the device destroys the object once the frames in flight are over, so the open frame is never
	 * cut from an object it recorded; a draw that used an object after it was given back is refused by the rules of the frame, as
	 * on OpenGL, where the work always ran at once. Pinned by {@code ResourceDeviceObjectsTest}.
	 * @param task The work to run, which must only give objects back to the device; its exceptions are journaled.
	 */
	public void runOnGlThread(final Runnable task) {
		if (isOnRenderThread()) {
			runTask(task);
			return;
		}
		synchronized (this.lock) {
			this.glTasks.add(task);
		}
	}

	private static void runTask(final Runnable task) {
		try {
			task.run();
		} catch (final RuntimeException ex) {
			LOGGER.error("OpenGL task failed", ex);
		}
	}

	private void logLivingCount() {
		if (!LOGGER.isDebugEnabled()) {
			return;
		}
		final long now = System.nanoTime();
		final int count;
		synchronized (this.lock) {
			count = this.resourceList.size();
			if (count == this.lastLoggedCount || now - this.lastCountLogTime < COUNT_LOG_PERIOD_NS) {
				return;
			}
			this.lastLoggedCount = count;
			this.lastCountLogTime = now;
		}
		LOGGER.debug("{} resources alive", count);
	}

	/**
	 * Reload all resources from files, and send there in openGL card if needed.
	 * @note If file is reference at THEMEXXX:///filename if the Theme change the file will reload the newOne
	 */
	public void reLoadResources() {
		LOGGER.info("-------------  Resources re-loaded  -------------");
		final List<Resource> living = snapshot();
		for (long jjj = 0; jjj < ResourceManager.MAX_RESOURCE_LEVEL; jjj++) {
			LOGGER.info("    Reload level: {}/{}", jjj, ResourceManager.MAX_RESOURCE_LEVEL - 1);
			for (final Resource it : living) {
				if (jjj == it.getResourceLevel() && !it.isReleased()) {
					it.reload();
					LOGGER.info("        [{}]={}", it.getId(), it.getClass().getCanonicalName());
				}
			}
		}
		LOGGER.info("-------------  Resources  -------------");
	}

	private List<Resource> snapshot() {
		synchronized (this.lock) {
			return new ArrayList<>(this.resourceList);
		}
	}

	/**
	 * remove all resources (un-init) out of the destructor (due to the system implementation)
	 */
	public void unInit() {
		display();
		final List<Resource> living;
		synchronized (this.lock) {
			living = new ArrayList<>(this.resourceList);
			this.resourceListToUpdate.clear();
			this.resourceList.clear();
		}
		for (final Resource it : living) {
			LOGGER.warn("Find a resource that is not removed: [{}]='{}' {} elements", it.getId(), it.getName(), it.getCount());
		}
	}

	/**
	 * Call by the system to send all the needed data on the graphic card chen they change ...
	 * A released resource is not updated any more.
	 * @param object The resources that might be updated
	 */
	public void update(final Resource object) {
		synchronized (this.lock) {
			if (object.isReleased()) {
				LOGGER.debug("Update of the released resource [{}] '{}' ignored", object.getId(), object.getName());
				return;
			}
			for (final Resource it : this.resourceListToUpdate) {
				if (it == object) {
					// just prevent some double add ...
					return;
				}
			}
			this.resourceListToUpdate.add(object);
		}
	}

	/**
	 * Called by the render thread: deletes the objects of the render device of the released
	 * resources that do not wait for the frames of a device, runs the works
	 * for the render thread asked from other threads, then sends to the graphic card the resources that
	 * changed (all of them after a context loss).
	 */
	public void updateContext() {
		if (this.exiting) {
			LOGGER.error("Request update after application EXIT ...");
			return;
		}
		// Deletions first, until none is left: the clean-up of a resource may release others (a program its shaders).
		while (true) {
			final List<Resource> toDestroy;
			final List<Runnable> tasks;
			synchronized (this.lock) {
				toDestroy = new ArrayList<>(this.resourceListToDestroy);
				this.resourceListToDestroy.clear();
				if (this.device == null && !this.retired.isEmpty()) {
					// the device went before their frames (the application closes): cleaned up now, on the render thread
					toDestroy.addAll(this.retired);
					this.retired.clear();
				}
				tasks = new ArrayList<>(this.glTasks);
				this.glTasks.clear();
			}
			if (toDestroy.isEmpty() && tasks.isEmpty()) {
				break;
			}
			for (final Resource it : toDestroy) {
				destroy(it);
			}
			for (final Runnable task : tasks) {
				runTask(task);
			}
		}
		final List<Resource> toUpdate;
		final boolean all = this.contextHasBeenRemoved;
		synchronized (this.lock) {
			if (all) {
				toUpdate = new ArrayList<>(this.resourceList);
			} else {
				toUpdate = new ArrayList<>(this.resourceListToUpdate);
			}
			this.resourceListToUpdate.clear();
		}
		this.contextHasBeenRemoved = false;
		if (toUpdate.isEmpty()) {
			return;
		}
		for (long jjj = 0; jjj < ResourceManager.MAX_RESOURCE_LEVEL; jjj++) {
			LOGGER.trace("    updateContext level ({}): {}/{}", all ? "D" : "U", jjj, ResourceManager.MAX_RESOURCE_LEVEL - 1);
			for (final Resource it : toUpdate) {
				// A resource released by an earlier one of this loop is not sent any more.
				if (jjj != it.getResourceLevel() || it.isReleased()) {
					continue;
				}
				try {
					if (!it.updateContext()) {
						// Lock error ==> postponned
						update(it);
					}
				} catch (final RuntimeException ex) {
					// One faulty resource (a shader file missing) does not stop the others.
					LOGGER.error("Cannot send the resource [{}] '{}' to the graphic card", it.getId(), it.getName(), ex);
				}
			}
		}
	}

}
