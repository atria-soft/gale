package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;

import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Where the pipeline cache lives (a pure function of the property, the setting, os.name and the environment) and when its data fits. */
class PipelineCacheFilesTest {
	private static final Function<String, String> NO_ENV = name -> null;
	private static final int VENDOR = 0x10005;
	private static final int DEVICE = 0x0;
	private static final byte[] UUID = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, (byte) 0xff };

	private static Function<String, String> env(final String name, final String value) {
		return Map.of(name, value)::get;
	}

	@Test
	void theLinuxFolderFollowsXdg() {
		assertEquals("/home/me/.cache/atriasoft/gale/vulkan", PipelineCacheFiles.platformDirectory("Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"));
		assertEquals("/var/cache/me/atriasoft/gale/vulkan",
				PipelineCacheFiles.platformDirectory("Linux", PipelineCacheFilesTest.env("XDG_CACHE_HOME", "/var/cache/me/"), "/home/me"));
		assertEquals("/home/me/.cache/atriasoft/gale/vulkan",
				PipelineCacheFiles.platformDirectory("Linux", PipelineCacheFilesTest.env("XDG_CACHE_HOME", "relative/cache"), "/home/me"),
				"a relative XDG_CACHE_HOME is ignored (XDG base directory specification)");
		assertEquals("/home/me/.cache/atriasoft/gale/vulkan", PipelineCacheFiles.platformDirectory("FreeBSD", PipelineCacheFilesTest.NO_ENV, "/home/me"));
		assertNull(PipelineCacheFiles.platformDirectory("Linux", PipelineCacheFilesTest.NO_ENV, ""), "no home, no folder");
	}

	@Test
	void theWindowsFolderIsInLocalAppData() {
		assertEquals("C:\\Users\\me\\AppData\\Local\\atriasoft\\gale\\vulkan",
				PipelineCacheFiles.platformDirectory("Windows 11", PipelineCacheFilesTest.env("LOCALAPPDATA", "C:\\Users\\me\\AppData\\Local"), "C:\\Users\\me"));
		assertEquals("D:\\Local\\atriasoft\\gale\\vulkan",
				PipelineCacheFiles.platformDirectory("Windows 10", PipelineCacheFilesTest.env("LOCALAPPDATA", "D:\\Local\\"), "C:\\Users\\me"));
		assertEquals("C:\\Users\\me\\AppData\\Local\\atriasoft\\gale\\vulkan",
				PipelineCacheFiles.platformDirectory("Windows 11", PipelineCacheFilesTest.NO_ENV, "C:\\Users\\me"), "without LOCALAPPDATA, under the home");
		assertNull(PipelineCacheFiles.platformDirectory("Windows 11", PipelineCacheFilesTest.NO_ENV, null));
	}

	@Test
	void theMacFolderIsInLibraryCaches() {
		assertEquals("/Users/me/Library/Caches/atriasoft/gale/vulkan",
				PipelineCacheFiles.platformDirectory("Mac OS X", PipelineCacheFilesTest.env("XDG_CACHE_HOME", "/tmp/xdg"), "/Users/me"), "XDG is not macOS's");
		assertEquals("/Users/me/Library/Caches/atriasoft/gale/vulkan", PipelineCacheFiles.platformDirectory("Darwin", PipelineCacheFilesTest.NO_ENV, "/Users/me"));
	}

	@Test
	void thePropertyWinsOverTheApplicationWhichWinsOverThePlatform() {
		final Path application = Path.of("/games/steam/mygame/cache");
		assertNull(PipelineCacheFiles.directory("off", application, "Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"), "off turns it off, even with a folder given");
		assertNull(PipelineCacheFiles.directory(" OFF ", null, "Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"));
		assertEquals("/tmp/check-cache", PipelineCacheFiles.directory("/tmp/check-cache", application, "Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"));
		assertEquals(application.toString(), PipelineCacheFiles.directory(null, application, "Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"));
		assertEquals(application.toString(), PipelineCacheFiles.directory("  ", application, "Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"), "blank: not given");
		assertEquals("/home/me/.cache/atriasoft/gale/vulkan", PipelineCacheFiles.directory(null, null, "Linux", PipelineCacheFilesTest.NO_ENV, "/home/me"));
	}

	@Test
	void theFileIsNamedAfterTheUuid() {
		assertEquals("0102030405060708090a0b0c0d0e0fff.bin", PipelineCacheFiles.fileName(PipelineCacheFilesTest.UUID));
	}

	/** Data with a header of version one, little-endian, and some bytes after it. */
	private static byte[] data(final int headerSize, final int version, final int vendor, final int device, final byte[] uuid, final int extra) {
		final ByteBuffer out = ByteBuffer.allocate(PipelineCacheFiles.HEADER_BYTES + extra).order(ByteOrder.LITTLE_ENDIAN);
		out.putInt(headerSize).putInt(version).putInt(vendor).putInt(device).put(uuid);
		return out.array();
	}

	@Test
	void theHeaderMustNameTheDevice() {
		final int one = Vk.VK_PIPELINE_CACHE_HEADER_VERSION_ONE;
		final byte[] uuid = PipelineCacheFilesTest.UUID;
		assertNull(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(32, one, PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid, 100),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid));
		assertNull(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(32, one, PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid, 0),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid), "a cache with nothing in it is a cache");
		assertTrue(PipelineCacheFiles.headerProblem(new byte[31], PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("shorter than a header"));
		assertTrue(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(16, one, PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid, 0),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("header size 16"));
		assertTrue(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(64, one, PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid, 8),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("header size 64"), "a header longer than the data: truncated");
		assertTrue(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(32, 2, PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid, 0),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("header version 2"));
		assertTrue(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(32, one, 0x10de, PipelineCacheFilesTest.DEVICE, uuid, 0),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("vendor 0x10de"));
		assertTrue(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(32, one, PipelineCacheFilesTest.VENDOR, 7, uuid, 0),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("device 0x7"));
		final byte[] older = uuid.clone();
		older[3] = 0;
		assertTrue(PipelineCacheFiles.headerProblem(PipelineCacheFilesTest.data(32, one, PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, older, 0),
				PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("another driver version"));
		// the fields are little-endian whatever the host: a big-endian header is another header size
		final ByteBuffer big = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN);
		big.putInt(32).putInt(one).putInt(PipelineCacheFilesTest.VENDOR).putInt(PipelineCacheFilesTest.DEVICE).put(uuid);
		assertTrue(PipelineCacheFiles.headerProblem(big.array(), PipelineCacheFilesTest.VENDOR, PipelineCacheFilesTest.DEVICE, uuid).contains("header size"));
	}

	@Test
	void aFolderThatIsNotAPathTurnsTheCacheOffInsteadOfFailingTheDevice() {
		assertNull(PipelineCacheFiles.path("bad\0folder"), "a NUL character is no path on any platform");
		assertEquals(Path.of("/tmp/gale"), PipelineCacheFiles.path("/tmp/gale"));
		final String before = System.getProperty(PipelineCacheFiles.PROPERTY);
		try {
			System.setProperty(PipelineCacheFiles.PROPERTY, "bad\0folder");
			assertNull(PipelineCacheFiles.configured(), "the device is made without a cache");
			assertNull(PipelineCacheFiles.configured(), "again, said once");
		} finally {
			if (before == null) {
				System.clearProperty(PipelineCacheFiles.PROPERTY);
			} else {
				System.setProperty(PipelineCacheFiles.PROPERTY, before);
			}
		}
	}

	@Test
	void aTemporaryFileOfAKilledWriteIsDeletedOnceStale(@TempDir final Path folder) throws IOException {
		final String name = PipelineCacheFiles.fileName(PipelineCacheFilesTest.UUID);
		final Instant now = Instant.parse("2026-12-04T12:00:00Z");
		final Path old = Files.createFile(folder.resolve(name + "123.tmp"));
		final Path young = Files.createFile(folder.resolve(name + "456.tmp"));
		final Path otherDevice = Files.createFile(folder.resolve("ffff" + name + "789.tmp"));
		final Path cache = Files.createFile(folder.resolve(name));
		final Path unrelated = Files.createFile(folder.resolve(name + ".log"));
		Files.setLastModifiedTime(old, FileTime.from(now.minus(Duration.ofHours(2))));
		Files.setLastModifiedTime(young, FileTime.from(now.minus(Duration.ofMinutes(10))));
		Files.setLastModifiedTime(otherDevice, FileTime.from(now.minus(Duration.ofDays(9))));
		Files.setLastModifiedTime(cache, FileTime.from(now.minus(Duration.ofDays(9))));
		Files.setLastModifiedTime(unrelated, FileTime.from(now.minus(Duration.ofDays(9))));
		assertEquals(1, PipelineCacheFiles.deleteStaleTemporaries(folder, name, now));
		assertFalse(Files.exists(old));
		assertTrue(Files.exists(young) && Files.exists(otherDevice) && Files.exists(cache) && Files.exists(unrelated), "only the stale temporary file of this cache");
		assertEquals(0, PipelineCacheFiles.deleteStaleTemporaries(folder, name, now));
		assertEquals(0, PipelineCacheFiles.deleteStaleTemporaries(folder.resolve("absent"), name, now), "no folder, nothing to clean");
	}
}
