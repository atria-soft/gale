package org.atriasoft.gale.render.vk;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.atriasoft.gale.render.RenderSettings;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where the pipeline cache of the Vulkan device lives on disk and when its data fits the device (RENDER_VULKAN.md section 6,
 * decision V4). The folder: {@code -Dgale.vk.pipelineCache} ({@code off}, or a folder), else the one the application gave at
 * start-up ({@link RenderSettings#setPipelineCacheDirectory}), else the cache folder of the platform: Linux
 * {@code $XDG_CACHE_HOME/atriasoft/gale/vulkan} ({@code ~/.cache} without it), Windows
 * {@code %LOCALAPPDATA%\atriasoft\gale\vulkan}, macOS {@code ~/Library/Caches/atriasoft/gale/vulkan}. The file:
 * {@code <pipelineCacheUUID>.bin}, its header checked against the device (vendor, device, UUID). Pure, but for
 * {@link #configured()}, which reads the process, and {@link #deleteStaleTemporaries}, which cleans a folder.
 */
final class PipelineCacheFiles {
	/** The system property: {@code off}, or the folder of the cache. */
	static final String PROPERTY = "gale.vk.pipelineCache";
	/** The value of {@link #PROPERTY} that turns the cache off (the checks run with it). */
	static final String OFF = "off";
	/** Largest cache read or written. */
	static final long MAX_BYTES = 64L << 20;
	/** The cache is written every so many pipelines made (and when the device closes). */
	static final int SAVE_EVERY = 64;
	/** A temporary file of a write is stale (its writer was killed) once it is this old. */
	static final Duration STALE_TEMPORARY = Duration.ofHours(1);
	/** Size of the header of version one: headerSize, headerVersion, vendorID, deviceID, pipelineCacheUUID. */
	static final int HEADER_BYTES = 16 + Vk.VK_UUID_SIZE;
	/** The folders under the cache folder of the platform. */
	private static final String[] UNDER = { "atriasoft", "gale", "vulkan" };

	private static final Logger LOGGER = LoggerFactory.getLogger(PipelineCacheFiles.class);
	/** Set by the first invalid folder, so that it is said once. */
	private static final AtomicBoolean invalidSaid = new AtomicBoolean();

	private PipelineCacheFiles() {
	}

	/**
	 * The folder of the cache of this process: the system property, the setting of the application, the platform.
	 * @return the folder, null when the cache is off (or no folder can be found)
	 */
	static Path configured() {
		final String folder = PipelineCacheFiles.directory(System.getProperty(PipelineCacheFiles.PROPERTY), RenderSettings.pipelineCacheDirectory(),
				System.getProperty("os.name", ""), System::getenv, System.getProperty("user.home"));
		return folder == null ? null : PipelineCacheFiles.path(folder);
	}

	/**
	 * The folder as a path. A folder that is not a valid path (a {@code -Dgale.vk.pipelineCache} with a NUL character, characters
	 * the platform refuses) turns the cache off, said once: the device starts all the same.
	 * @param folder the folder
	 * @return the path, null when {@code folder} is not one
	 */
	static Path path(final String folder) {
		try {
			return Path.of(folder);
		} catch (final InvalidPathException e) {
			if (PipelineCacheFiles.invalidSaid.compareAndSet(false, true)) {
				LOGGER.warn("The Vulkan pipeline cache folder '{}' is not a valid path ({}): the pipelines are made without a disk cache", folder, e.getMessage());
			}
			return null;
		}
	}

	/**
	 * The folder of the cache.
	 * @param property the value of {@code gale.vk.pipelineCache}: {@code off} (any case), a folder, or null or blank
	 * @param application the folder the application gave, null when none
	 * @param osName the {@code os.name} of the platform
	 * @param env the environment ({@code XDG_CACHE_HOME}, {@code LOCALAPPDATA})
	 * @param userHome the {@code user.home}
	 * @return the folder, written with the separator of the platform; null when the cache is off, or when the platform's is asked
	 *         and there is no home to put it under
	 */
	static String directory(final String property, final Path application, final String osName, final Function<String, String> env,
			final String userHome) {
		if (property != null && !property.isBlank()) {
			final String value = property.strip();
			return PipelineCacheFiles.OFF.equalsIgnoreCase(value) ? null : value;
		}
		if (application != null) {
			return application.toString();
		}
		return PipelineCacheFiles.platformDirectory(osName, env, userHome);
	}

	/**
	 * The cache folder of the platform, with {@code atriasoft/gale/vulkan} under it.
	 * @param osName the {@code os.name}: Windows..., Mac OS X / Darwin, anything else is a Unix (XDG)
	 * @param env the environment
	 * @param userHome the {@code user.home}
	 * @return the folder, null when there is no base for it (no home, and on Windows no {@code LOCALAPPDATA})
	 */
	static String platformDirectory(final String osName, final Function<String, String> env, final String userHome) {
		final String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		final boolean home = userHome != null && !userHome.isBlank();
		if (os.startsWith("windows")) {
			final String local = env.apply("LOCALAPPDATA");
			if (local != null && !local.isBlank()) {
				return PipelineCacheFiles.join(local, "\\");
			}
			return home ? PipelineCacheFiles.join(userHome + "\\AppData\\Local", "\\") : null;
		}
		if (!home) {
			return null;
		}
		if (os.startsWith("mac") || os.startsWith("darwin")) {
			return PipelineCacheFiles.join(userHome + "/Library/Caches", "/");
		}
		// the XDG base directory specification: a relative XDG_CACHE_HOME is invalid and ignored
		final String xdg = env.apply("XDG_CACHE_HOME");
		if (xdg != null && xdg.startsWith("/")) {
			return PipelineCacheFiles.join(xdg, "/");
		}
		return PipelineCacheFiles.join(userHome + "/.cache", "/");
	}

	private static String join(final String base, final String separator) {
		final StringBuilder out = new StringBuilder(base);
		if (base.endsWith(separator)) {
			out.setLength(out.length() - 1);
		}
		for (final String one : PipelineCacheFiles.UNDER) {
			out.append(separator).append(one);
		}
		return out.toString();
	}

	/**
	 * Delete the temporary files a write that was killed left beside the cache file of a device ({@code <file>*.tmp}), older than
	 * {@link #STALE_TEMPORARY}: a younger one may be the write of another process. A failure is ignored (the file stays).
	 * @param directory the folder of the cache
	 * @param fileName the name of the cache file ({@link #fileName})
	 * @param now the time to compare with
	 * @return how many files were deleted
	 */
	static int deleteStaleTemporaries(final Path directory, final String fileName, final Instant now) {
		int deleted = 0;
		if (!Files.isDirectory(directory)) {
			return 0;
		}
		try (DirectoryStream<Path> stale = Files.newDirectoryStream(directory, entry -> {
			final String name = entry.getFileName().toString();
			return name.startsWith(fileName) && name.endsWith(".tmp") && Files.isRegularFile(entry);
		})) {
			for (final Path entry : stale) {
				try {
					if (Files.getLastModifiedTime(entry).toInstant().plus(PipelineCacheFiles.STALE_TEMPORARY).isBefore(now)) {
						Files.delete(entry);
						deleted++;
					}
				} catch (final IOException e) {
					LOGGER.debug("The stale temporary file {} stays: {}", entry, e.toString());
				}
			}
		} catch (final IOException | RuntimeException e) {
			LOGGER.debug("The folder {} could not be listed for stale temporary files: {}", directory, e.toString());
		}
		return deleted;
	}

	/**
	 * The name of the cache file of a device.
	 * @param uuid its pipelineCacheUUID
	 * @return the UUID in hexadecimal, then {@code .bin}
	 */
	static String fileName(final byte[] uuid) {
		return HexFormat.of().formatHex(uuid) + ".bin";
	}

	/**
	 * Why cache data cannot be given to a device: the header of version one (fields little-endian whatever the host,
	 * VkPipelineCacheHeaderVersionOne) must name the device. A driver ignores data that is not its own, but gale does not lean on
	 * it: an other driver's data, a truncated file or a cache of an older driver version is dropped here.
	 * @param data the data
	 * @param vendorId the vendorID of the device
	 * @param deviceId the deviceID of the device
	 * @param uuid the pipelineCacheUUID of the device
	 * @return the reason, null when the data fits
	 */
	static String headerProblem(final byte[] data, final int vendorId, final int deviceId, final byte[] uuid) {
		if (data.length < PipelineCacheFiles.HEADER_BYTES) {
			return data.length + " bytes, shorter than a header (" + PipelineCacheFiles.HEADER_BYTES + ")";
		}
		final ByteBuffer header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		final long headerSize = Integer.toUnsignedLong(header.getInt(0));
		if (headerSize < PipelineCacheFiles.HEADER_BYTES || headerSize > data.length) {
			return "header size " + headerSize + " (at least " + PipelineCacheFiles.HEADER_BYTES + ", at most the " + data.length + " bytes of the data)";
		}
		final int version = header.getInt(4);
		if (version != Vk.VK_PIPELINE_CACHE_HEADER_VERSION_ONE) {
			return "header version " + Integer.toUnsignedString(version) + ", expected " + Vk.VK_PIPELINE_CACHE_HEADER_VERSION_ONE;
		}
		final int vendor = header.getInt(8);
		if (vendor != vendorId) {
			return "vendor 0x" + Integer.toHexString(vendor) + ", this device is 0x" + Integer.toHexString(vendorId);
		}
		final int device = header.getInt(12);
		if (device != deviceId) {
			return "device 0x" + Integer.toHexString(device) + ", this device is 0x" + Integer.toHexString(deviceId);
		}
		final byte[] found = Arrays.copyOfRange(data, 16, 16 + Vk.VK_UUID_SIZE);
		if (!Arrays.equals(found, uuid)) {
			return "pipelineCacheUUID " + HexFormat.of().formatHex(found) + ", this device is " + HexFormat.of().formatHex(uuid)
					+ " (another driver version)";
		}
		return null;
	}
}
