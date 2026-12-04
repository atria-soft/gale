package org.atriasoft.gale.render.vk;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.atriasoft.gale.render.DeviceLostException;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceProperties;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceProperties2;
import org.atriasoft.gale.render.vk.ffi.VkPipelineCacheCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The VkPipelineCache of a device and its file (RENDER_VULKAN.md section 6, decision V4): made at the first pipeline, from
 * {@code <folder>/<pipelineCacheUUID>.bin} when its header names this device (else the file is ignored, said once), written back
 * every {@link PipelineCacheFiles#SAVE_EVERY} pipelines made and when the device closes, through a temporary file renamed over the
 * old one ({@link PipelineCacheFiles#MAX_BYTES} at most). The folder: {@link PipelineCacheFiles#configured()}; none = off, no
 * VkPipelineCache at all. A failure to read or write the file is logged, never thrown: the cache only saves time. Render thread
 * only.
 */
final class VkPipelineCache {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkPipelineCache.class);

	private final VulkanDevice device;
	private final Path directory;
	private boolean opened;
	private long handle;
	private Path file;
	private long loadedBytes;
	private String ignored;
	private int sinceSave;
	private int saves;
	private long savedBytes;
	private int problems;
	private int forcedFailures;

	/**
	 * @param device the device
	 * @param directory the folder of the cache, null for none (off)
	 */
	VkPipelineCache(final VulkanDevice device, final Path directory) {
		this.device = device;
		this.directory = directory;
	}

	/**
	 * The VkPipelineCache, made (and the file read) on the first call.
	 * @return its handle, 0 (VK_NULL_HANDLE) when the cache is off
	 */
	long handle() {
		if (!this.opened) {
			this.opened = true;
			if (this.directory != null) {
				this.open();
			}
		}
		return this.handle;
	}

	private void open() {
		final int vendorId;
		final int deviceId;
		final byte[] uuid;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment properties2 = VkPhysicalDeviceProperties2.allocate(this.device.scratch());
			this.device.instance().functions().vkGetPhysicalDeviceProperties2(this.device.physicalDevice(), properties2);
			final MemorySegment properties = VkPhysicalDeviceProperties2.properties(properties2);
			vendorId = VkPhysicalDeviceProperties.vendorID(properties);
			deviceId = VkPhysicalDeviceProperties.deviceID(properties);
			uuid = VkPhysicalDeviceProperties.pipelineCacheUUID(properties).toArray(ValueLayout.JAVA_BYTE);
		}
		this.file = this.directory.resolve(PipelineCacheFiles.fileName(uuid));
		final byte[] data = this.read(vendorId, deviceId, uuid);
		long made = 0;
		long usedBytes = 0;
		try {
			made = this.create(data);
			usedBytes = data == null ? 0 : data.length;
		} catch (final DeviceLostException e) {
			throw e;
		} catch (final RuntimeException e) {
			// the cache only saves time: the data the driver refused are dropped, and without a VkPipelineCache the pipelines are made all the same
			this.problems++;
			if (data == null) {
				LOGGER.warn("The Vulkan pipeline cache could not be made ({}): the pipelines are made without it", e.toString());
			} else {
				this.ignored = "refused by the driver: " + e;
				try {
					made = this.create(null);
					LOGGER.warn("The driver refused the data of the Vulkan pipeline cache {} ({}): the pipelines are compiled again and the file written anew",
							this.file, e.toString());
				} catch (final DeviceLostException lost) {
					throw lost;
				} catch (final RuntimeException again) {
					LOGGER.warn("The Vulkan pipeline cache could not be made ({}): the pipelines are made without it", again.toString());
				}
			}
		}
		this.handle = made;
		this.loadedBytes = usedBytes;
		this.device.instance().raiseIfFatal("vkCreatePipelineCache");
		if (made == 0) {
			return;
		}
		this.device.name(Vk.VK_OBJECT_TYPE_PIPELINE_CACHE, this.handle, "gale pipeline cache");
		LOGGER.debug("Vulkan pipeline cache {}: {} bytes read{}", this.file, this.loadedBytes, this.ignored == null ? "" : " (" + this.ignored + ")");
	}

	/** One VkPipelineCache, from data (null: empty). Fails when the driver does (a forced failure of the checks counts). */
	private long create(final byte[] data) {
		if (this.forcedFailures > 0) {
			this.forcedFailures--;
			throw new RenderException("pipeline cache", "vkCreatePipelineCache: forced failure", "");
		}
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment info = VkPipelineCacheCreateInfo.allocate(call);
			if (data != null) {
				VkPipelineCacheCreateInfo.initialDataSize(info, data.length);
				VkPipelineCacheCreateInfo.pInitialData(info, call.allocateFrom(ValueLayout.JAVA_BYTE, data));
			}
			final MemorySegment out = call.allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.device.functions().vkCreatePipelineCache(this.device.handle(), info, MemorySegment.NULL, out), "pipeline cache",
					"vkCreatePipelineCache");
			return out.get(ValueLayout.JAVA_LONG, 0);
		}
	}

	/** The data of the file when it fits the device, null when there is none (absent, too big, unreadable, of another device). */
	private byte[] read(final int vendorId, final int deviceId, final byte[] uuid) {
		try {
			if (!Files.isRegularFile(this.file)) {
				return null;
			}
			final long size = Files.size(this.file);
			if (size > PipelineCacheFiles.MAX_BYTES) {
				this.ignored = size + " bytes, more than " + PipelineCacheFiles.MAX_BYTES;
			} else {
				final byte[] data = Files.readAllBytes(this.file);
				this.ignored = PipelineCacheFiles.headerProblem(data, vendorId, deviceId, uuid);
				if (this.ignored == null) {
					return data;
				}
			}
		} catch (final IOException | RuntimeException e) {
			this.ignored = "unreadable: " + e;
		}
		LOGGER.info("The Vulkan pipeline cache {} is ignored ({}): the pipelines are compiled again and the file written anew", this.file, this.ignored);
		return null;
	}

	/** A pipeline was made through the cache: every SAVE_EVERY of them the file is written. */
	void created() {
		if (this.handle == 0) {
			return;
		}
		this.sinceSave++;
		if (this.sinceSave >= PipelineCacheFiles.SAVE_EVERY) {
			this.save();
		}
	}

	/** Write the data of the cache to its file (a temporary file, renamed over the old one); nothing when it is off. */
	void save() {
		if (this.handle == 0) {
			return;
		}
		this.sinceSave = 0;
		final byte[] data = this.data();
		if (data == null) {
			return;
		}
		Path temporary = null;
		try {
			Files.createDirectories(this.directory);
			temporary = Files.createTempFile(this.directory, this.file.getFileName().toString(), ".tmp");
			Files.write(temporary, data);
			try {
				Files.move(temporary, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (final AtomicMoveNotSupportedException e) {
				Files.move(temporary, this.file, StandardCopyOption.REPLACE_EXISTING);
			}
			temporary = null;
			this.saves++;
			this.savedBytes = data.length;
			LOGGER.debug("Vulkan pipeline cache {}: {} bytes written", this.file, data.length);
		} catch (final IOException | RuntimeException e) {
			LOGGER.warn("The Vulkan pipeline cache could not be written to {}: {}", this.file, e.toString());
		} finally {
			if (temporary != null) {
				try {
					Files.deleteIfExists(temporary);
				} catch (final IOException e) {
					LOGGER.debug("The temporary file {} stays: {}", temporary, e.toString());
				}
			}
		}
	}

	/** The data of the VkPipelineCache, null when it is too big to keep or cannot be read. */
	private byte[] data() {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment size = call.allocate(ValueLayout.JAVA_LONG);
			for (int attempt = 0; attempt < 3; attempt++) {
				VkErrors.check(this.device.functions().vkGetPipelineCacheData(this.device.handle(), this.handle, size, MemorySegment.NULL), "pipeline cache",
						"vkGetPipelineCacheData");
				final long bytes = size.get(ValueLayout.JAVA_LONG, 0);
				if (bytes > PipelineCacheFiles.MAX_BYTES) {
					LOGGER.warn("The Vulkan pipeline cache holds {} bytes, more than {}: not written", bytes, PipelineCacheFiles.MAX_BYTES);
					return null;
				}
				final MemorySegment data = call.allocate(Math.max(bytes, 1));
				final int result = this.device.functions().vkGetPipelineCacheData(this.device.handle(), this.handle, size, data);
				if (result == Vk.VK_SUCCESS) {
					return data.asSlice(0, size.get(ValueLayout.JAVA_LONG, 0)).toArray(ValueLayout.JAVA_BYTE);
				}
				if (result != Vk.VK_INCOMPLETE) {
					VkErrors.check(result, "pipeline cache", "vkGetPipelineCacheData");
				}
				// VK_INCOMPLETE: it grew between the two calls, ask again
			}
		} catch (final RuntimeException e) {
			LOGGER.warn("The data of the Vulkan pipeline cache could not be read: {}", e.toString());
			return null;
		}
		LOGGER.warn("The data of the Vulkan pipeline cache kept growing while it was read: not written");
		return null;
	}

	/**
	 * Write the file (when asked) and destroy the VkPipelineCache. Render thread, before the device.
	 * @param save whether the file is written (a close: yes; an abandon: no)
	 */
	void close(final boolean save) {
		if (this.handle == 0) {
			return;
		}
		try {
			if (save) {
				this.save();
			}
		} finally {
			this.device.functions().vkDestroyPipelineCache(this.device.handle(), this.handle, MemorySegment.NULL);
			this.handle = 0;
		}
	}

	/**
	 * The folder of the cache.
	 * @return it, null when the cache is off
	 */
	Path directory() {
		return this.directory;
	}

	/**
	 * The file of the cache.
	 * @return it, null before the first pipeline or when off
	 */
	Path file() {
		return this.file;
	}

	/**
	 * Bytes given to the VkPipelineCache at its creation.
	 * @return 0 when no file fitted
	 */
	long loadedBytes() {
		return this.loadedBytes;
	}

	/**
	 * Why the file was not given to the device.
	 * @return the reason, null when it was (or when there was none)
	 */
	String ignored() {
		return this.ignored;
	}

	/**
	 * Make the next creations of the VkPipelineCache fail (the checks of the failure path), before its first use.
	 * @param count how many of them
	 */
	void failNextCreations(final int count) {
		this.forcedFailures = count;
	}

	/**
	 * Number of times the cache could not be made (each said once in the log).
	 * @return the count
	 */
	int problems() {
		return this.problems;
	}

	/**
	 * Number of times the file was written.
	 * @return the count
	 */
	int saves() {
		return this.saves;
	}

	/**
	 * Bytes written the last time.
	 * @return the count
	 */
	long savedBytes() {
		return this.savedBytes;
	}
}
