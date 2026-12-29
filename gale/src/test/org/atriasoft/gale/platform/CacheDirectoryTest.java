package org.atriasoft.gale.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

/**
 * The cache folder of each system, for any name under it.
 */
class CacheDirectoryTest {
	private static final Function<String, String> NO_ENV = _ -> null;

	@Test
	void eachSystemHasItsFolder() {
		assertEquals("/home/me/.cache/atriasoft/ewol", CacheDirectory.of("Linux", CacheDirectoryTest.NO_ENV, "/home/me", "atriasoft", "ewol"));
		assertEquals("/fast/atriasoft/ewol",
				CacheDirectory.of("Linux", Map.of("XDG_CACHE_HOME", "/fast")::get, "/home/me", "atriasoft", "ewol"));
		assertEquals("D:\\Local\\atriasoft\\ewol",
				CacheDirectory.of("Windows 11", Map.of("LOCALAPPDATA", "D:\\Local")::get, "C:\\Users\\me", "atriasoft", "ewol"));
		assertEquals("/Users/me/Library/Caches/atriasoft/ewol", CacheDirectory.of("Mac OS X", CacheDirectoryTest.NO_ENV, "/Users/me", "atriasoft", "ewol"));
	}

	@Test
	void withoutAHomeThereIsNone() {
		assertNull(CacheDirectory.of("Linux", CacheDirectoryTest.NO_ENV, null, "atriasoft"));
		assertNull(CacheDirectory.of(null, CacheDirectoryTest.NO_ENV, " ", "atriasoft"));
	}
}
