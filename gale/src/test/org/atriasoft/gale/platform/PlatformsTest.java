package org.atriasoft.gale.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import ch.qos.logback.classic.Level;

/** The choice of the platform (doc/PLATFORM_S2.md section 2.6) with fake providers, as {@code BackendsTest} does for the backends. */
class PlatformsTest {
	/** A fake provider. */
	private static final class Fake implements PlatformProvider {
		private final String name;
		private final int priority;
		private final Supplier<String> unavailable;
		private final Supplier<PlatformDriver> opening;
		int opened = 0;

		Fake(final String name, final int priority, final Supplier<String> unavailable, final Supplier<PlatformDriver> opening) {
			this.name = name;
			this.priority = priority;
			this.unavailable = unavailable;
			this.opening = opening;
		}

		@Override
		public String name() {
			return this.name;
		}

		@Override
		public int priority() {
			return this.priority;
		}

		@Override
		public String unavailable() {
			return this.unavailable.get();
		}

		@Override
		public PlatformDriver open() {
			this.opened++;
			return this.opening.get();
		}
	}

	private static Fake store(final String name, final int priority, final Supplier<String> unavailable) {
		return new Fake(name, priority, unavailable, RecordingPlatform::new);
	}

	private static List<PlatformProvider> sorted(final PlatformProvider... providers) {
		final List<PlatformProvider> list = new ArrayList<>(List.of(providers));
		list.add(new NullPlatformProvider());
		list.sort((a, b) -> Integer.compare(b.priority(), a.priority()));
		return list;
	}

	@AfterEach
	void reset() {
		Platforms.reset();
		System.clearProperty(Platforms.PROPERTY);
	}

	@Test
	void theServiceFileOfTheBaseDeclaresTheNullProvider() {
		final List<String> declared = new ArrayList<>();
		ServiceLoader.load(PlatformProvider.class, PlatformProvider.class.getClassLoader()).forEach(p -> declared.add(p.getClass().getName()));
		assertEquals(List.of(NullPlatformProvider.class.getName()), declared);
	}

	@Test
	void withGaleAloneTheDefaultIsTheNullPlatformWithoutAWarning() {
		final List<String> announced = new ArrayList<>();
		assertEquals(List.of("null"), Platforms.providers().stream().map(PlatformProvider::name).toList());
		assertSame(NullPlatform.INSTANCE, Platforms.select(null, Platforms.providers(), announced::add));
		assertSame(NullPlatform.INSTANCE, Platforms.select("  ", Platforms.providers(), announced::add));
		assertTrue(announced.isEmpty());
	}

	@Test
	void theHighestPriorityThatCanOpenWins() {
		final Fake low = store("low", 10, () -> null);
		final Fake high = store("high", 50, () -> null);
		final List<String> announced = new ArrayList<>();
		final PlatformDriver chosen = Platforms.select(null, sorted(low, high), announced::add);
		assertEquals("record", chosen.name());
		assertEquals(1, high.opened);
		assertEquals(0, low.opened);
		assertTrue(announced.isEmpty());
	}

	@Test
	void aPlatformThatCannotOpenIsSkippedAndTheFallbackIsAnnouncedOnce() {
		final Fake steam = store("steam", 50, () -> "Steam is not running");
		final List<String> announced = new ArrayList<>();
		assertSame(NullPlatform.INSTANCE, Platforms.select(null, sorted(steam), announced::add));
		assertEquals(List.of("Platform: steam unavailable (Steam is not running), the game runs without it"), announced);
		assertEquals(0, steam.opened, "a platform with a reason is not even opened");
	}

	@Test
	void aPlatformThatThrowsWhenOpeningOrWhenProbedIsSkipped() {
		final Fake throwing = new Fake("steam", 50, () -> null, () -> {
			throw new IllegalStateException("no appid");
		});
		final Fake probing = new Fake("other", 40, () -> {
			throw new IllegalStateException("probe broke");
		}, RecordingPlatform::new);
		final List<String> announced = new ArrayList<>();
		assertSame(NullPlatform.INSTANCE, Platforms.select(null, sorted(throwing, probing), announced::add));
		assertEquals(1, announced.size());
		assertTrue(announced.get(0).contains("steam unavailable (no appid)"), announced.get(0));
		assertTrue(announced.get(0).contains("other unavailable (the probe of the platform failed"), announced.get(0));
		assertTrue(announced.get(0).endsWith("the game runs without it"));
	}

	@Test
	void aSkippedPlatformInFavourOfAnotherNamesTheOneUsed() {
		final Fake steam = store("steam", 50, () -> "Steam is not running");
		final Fake other = store("other", 20, () -> null);
		final List<String> announced = new ArrayList<>();
		assertEquals("record", Platforms.select(null, sorted(steam, other), announced::add).name());
		assertEquals(List.of("Platform: steam unavailable (Steam is not running), record is used instead"), announced);
	}

	@Test
	void aReasonOnSeveralLinesIsMadeOneLine() {
		final Fake steam = store("steam", 50, () -> "first\nsecond");
		final List<String> announced = new ArrayList<>();
		Platforms.select(null, sorted(steam), announced::add);
		assertTrue(announced.get(0).contains("(first; second)"), announced.get(0));
	}

	@Test
	void aNameAskedForIsOpenedWhateverThePriority() {
		final Fake steam = store("steam", 50, () -> null);
		final List<String> announced = new ArrayList<>();
		assertSame(NullPlatform.INSTANCE, Platforms.select(" NULL ", sorted(steam), announced::add));
		assertEquals(0, steam.opened);
		assertEquals("record", Platforms.select("steam", sorted(steam), announced::add).name());
		assertTrue(announced.isEmpty());
	}

	@Test
	void aNameAskedForThatCannotOpenIsRefusedWithTheReasonAndNeverReplaced() {
		final Fake steam = store("steam", 50, () -> "Steam is not running");
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> Platforms.select("steam", sorted(steam), line -> {
				}));
		assertTrue(refused.getMessage().contains("Steam is not running"), refused.getMessage());
		assertTrue(refused.getMessage().contains("-Dgale.platform"), refused.getMessage());
		final Fake throwing = new Fake("steam", 50, () -> null, () -> {
			throw new IllegalStateException("no appid");
		});
		final IllegalArgumentException refusedOpen = assertThrows(IllegalArgumentException.class,
				() -> Platforms.select("steam", sorted(throwing), line -> {
				}));
		assertTrue(refusedOpen.getMessage().contains("no appid"), refusedOpen.getMessage());
	}

	@Test
	void aKnownNameWithoutItsModuleNamesTheModuleToAdd() {
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> Platforms.select("steam", sorted(), line -> {
				}));
		assertTrue(refused.getMessage().contains("org.atriasoft:gale-steam"), refused.getMessage());
		assertTrue(refused.getMessage().contains("runtime"), refused.getMessage());
	}

	@Test
	void anUnknownNameIsRefusedWithTheNamesAvailable() {
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> Platforms.select("epic", sorted(store("steam", 50, () -> null)), line -> {
				}));
		assertTrue(refused.getMessage().contains("Unknown platform 'epic'"), refused.getMessage());
		assertTrue(refused.getMessage().contains("steam, null"), refused.getMessage());
	}

	@Test
	void theSystemPropertyChoosesAndAnUnknownNameFailsHard() {
		System.setProperty(Platforms.PROPERTY, "null");
		assertSame(NullPlatform.INSTANCE, Platforms.select());
		System.setProperty(Platforms.PROPERTY, "steam");
		assertTrue(assertThrows(IllegalArgumentException.class, Platforms::select).getMessage().contains("gale-steam"));
	}

	/** A provider whose name tells the loader what it is, for the names of the classes the tests make fail. */
	private static final class SteamPlatformProvider implements PlatformProvider {
		@Override
		public String name() {
			return "steam";
		}

		@Override
		public int priority() {
			return 50;
		}

		@Override
		public String unavailable() {
			return null;
		}

		@Override
		public PlatformDriver open() {
			return new RecordingPlatform();
		}
	}

	private static ServiceLoader.Provider<PlatformProvider> loaded(final PlatformProvider provider) {
		return declared(provider.getClass(), () -> provider);
	}

	@SuppressWarnings("unchecked")
	private static ServiceLoader.Provider<PlatformProvider> declared(final Class<?> type, final Supplier<PlatformProvider> make) {
		return new ServiceLoader.Provider<>() {
			@Override
			public Class<? extends PlatformProvider> type() {
				return (Class<? extends PlatformProvider>) type;
			}

			@Override
			public PlatformProvider get() {
				return make.get();
			}
		};
	}

	private static ServiceLoader.Provider<PlatformProvider> broken(final Class<?> type, final Throwable failure) {
		return declared(type, () -> {
			if (failure instanceof Error error) {
				throw error;
			}
			throw (RuntimeException) failure;
		});
	}

	@Test
	void aProviderThatCannotBeLoadedIsSkippedWithTheReasonAndTheOthersStay() {
		final List<String> warned = new ArrayList<>();
		final List<ServiceLoader.Provider<PlatformProvider>> found = List.of(
				broken(SteamPlatformProvider.class, new ServiceConfigurationError("constructor threw: no library")),
				loaded(store("other", 20, () -> null)),
				declared(PlatformProvider.class, () -> new PlatformProvider() {
					@Override
					public String name() {
						throw new IllegalStateException("name broke");
					}

					@Override
					public int priority() {
						return 10;
					}

					@Override
					public String unavailable() {
						return null;
					}

					@Override
					public PlatformDriver open() {
						return new RecordingPlatform();
					}
				}));
		final List<PlatformProvider> providers = Platforms.providers(found.iterator(), null, warned::add);
		assertEquals(List.of("other", "null"), providers.stream().map(PlatformProvider::name).toList());
		assertEquals(2, warned.size(), warned.toString());
		assertTrue(warned.get(0).contains("SteamPlatformProvider") && warned.get(0).contains("constructor threw: no library"), warned.get(0));
		assertTrue(warned.get(1).contains("name broke"), warned.get(1));
	}

	@Test
	void aLoaderThatFailsOnAnEntryGoesOnWithTheNextOne() {
		final List<String> warned = new ArrayList<>();
		final List<ServiceLoader.Provider<PlatformProvider>> found = new ArrayList<>(List.of(loaded(store("other", 20, () -> null))));
		final Iterator<ServiceLoader.Provider<PlatformProvider>> real = found.iterator();
		final int[] calls = { 0 };
		final Iterator<ServiceLoader.Provider<PlatformProvider>> flaky = new Iterator<>() {
			@Override
			public boolean hasNext() {
				if (calls[0]++ == 0) {
					throw new ServiceConfigurationError("org.atriasoft.gale.platform.PlatformProvider: Provider x.Missing not found");
				}
				return real.hasNext();
			}

			@Override
			public ServiceLoader.Provider<PlatformProvider> next() {
				return real.next();
			}
		};
		assertEquals(List.of("other", "null"), Platforms.providers(flaky, null, warned::add).stream().map(PlatformProvider::name).toList());
		assertEquals(1, warned.size());
		assertTrue(warned.get(0).contains("x.Missing not found"), warned.get(0));
	}

	@Test
	void aLoaderThatAlwaysFailsEndsTheSearchAndTheNullPlatformIsLeft() {
		final List<String> warned = new ArrayList<>();
		final Iterator<ServiceLoader.Provider<PlatformProvider>> never = new Iterator<>() {
			@Override
			public boolean hasNext() {
				throw new ServiceConfigurationError("the service file is unreadable");
			}

			@Override
			public ServiceLoader.Provider<PlatformProvider> next() {
				throw new IllegalStateException();
			}
		};
		assertEquals(List.of("null"), Platforms.providers(never, null, warned::add).stream().map(PlatformProvider::name).toList());
		assertFalse(warned.isEmpty());
		assertTrue(warned.size() <= 32, "the search is bounded: " + warned.size());
	}

	@Test
	void aFailureOfTheProviderNamedBySystemPropertyIsFatalOthersAreNot() {
		final ServiceLoader.Provider<PlatformProvider> steam = broken(SteamPlatformProvider.class, new ServiceConfigurationError("no appid"));
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> Platforms.providers(List.of(steam).iterator(), " Steam ", line -> {
				}));
		assertTrue(refused.getMessage().contains("'steam'") && refused.getMessage().contains("no appid")
				&& refused.getMessage().contains("-Dgale.platform"), refused.getMessage());
		final List<String> warned = new ArrayList<>();
		assertEquals(List.of("null"), Platforms.providers(List.of(steam).iterator(), "null", warned::add).stream()
				.map(PlatformProvider::name).toList(), "the null platform asked for does not depend on the others");
		assertEquals(1, warned.size());
		assertEquals(List.of("null"), Platforms.providers(List.of(steam).iterator(), "other", warned::add).stream()
				.map(PlatformProvider::name).toList(), "a failure of another provider is not the one asked for (select() refuses the name)");
	}

	@Test
	void anEntryThatCannotBeIdentifiedIsFatalWhenAStoreIsAskedFor() {
		final Iterator<ServiceLoader.Provider<PlatformProvider>> unreadable = new Iterator<>() {
			private boolean given;

			@Override
			public boolean hasNext() {
				if (this.given) {
					return false;
				}
				this.given = true;
				throw new ServiceConfigurationError("the service file is unreadable");
			}

			@Override
			public ServiceLoader.Provider<PlatformProvider> next() {
				throw new IllegalStateException();
			}
		};
		assertTrue(assertThrows(IllegalArgumentException.class, () -> Platforms.providers(unreadable, "steam", line -> {
		})).getMessage().contains("unreadable"));
	}

	@Test
	void currentOpensNothingAndGivesTheNullPlatformUntilTheOpening() {
		try (LogWatch watch = new LogWatch(Platforms.class)) {
			assertSame(NullPlatform.INSTANCE, Platforms.current());
			assertSame(NullPlatform.INSTANCE, Platforms.current(), "still nothing opened by the second call");
			assertFalse(Platforms.pump(), "nothing is open, nothing to pump");
			assertTrue(watch.all().isEmpty(), "no opening, no line: " + watch.all());
			final Platform opened = Platforms.open();
			assertSame(opened, Platforms.current());
			assertEquals("null", opened.name());
			assertEquals(List.of("Platform: null"), watch.lines(Level.INFO));
			assertTrue(watch.lines(Level.WARN).isEmpty());
		}
	}

	@Test
	void currentNeverStartsThePlatformTheSystemPropertyNames() {
		System.setProperty(Platforms.PROPERTY, "steam");
		assertSame(NullPlatform.INSTANCE, Platforms.current(), "no module of Steam, and nothing asked to open it");
		assertSame(NullPlatform.INSTANCE, org.atriasoft.gale.Gale.platform());
	}

	@Test
	void anInstalledPlatformIsAnnouncedWithoutTheNameOfTheUser() {
		final RecordingPlatform recording = new RecordingPlatform();
		recording.setUser(new PlatformUser("Secret Name", java.util.Locale.FRENCH));
		recording.setFormFactor(FormFactor.HANDHELD);
		try (LogWatch watch = new LogWatch(Platforms.class)) {
			final Platform installed = Platforms.install(recording);
			assertEquals(List.of("Platform: record (form factor handheld, language fr)"), watch.lines(Level.INFO));
			assertFalse(watch.all().toString().contains("Secret"));
			assertEquals("Secret Name", installed.user().displayName());
		}
	}

	@Test
	void theClosingPumpsNothingAfterwardsAndGivesTheNullPlatform() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		recording.setOverlay(true);
		assertTrue(Platforms.pump());
		Platforms.close();
		assertTrue(recording.isClosed());
		assertSame(NullPlatform.INSTANCE, Platforms.current());
		assertFalse(Platforms.pump());
		assertEquals(1, recording.pumps());
		Platforms.close();
	}

	@Test
	void theClosingIsToldOnceAndNothingIsToldWhenNothingWasOpen() {
		Platforms.reset();
		try (LogWatch watch = new LogWatch(Platforms.class)) {
			Platforms.close();
			assertTrue(watch.lines(Level.INFO).isEmpty(), "nothing was open");
			Platforms.reset();
			Platforms.open();
			Platforms.close();
			Platforms.close();
			assertEquals(List.of("Platform: null", "Platform: null closed"), watch.lines(Level.INFO));
		}
	}

	@Test
	void anOpenAfterTheClosingStartsAgainAndAResetClosesWhatIsOpen() {
		final RecordingPlatform first = new RecordingPlatform();
		Platforms.install(first);
		Platforms.close();
		assertTrue(first.isClosed());
		assertSame(NullPlatform.INSTANCE, Platforms.current());
		final Platform reopened = Platforms.open();
		assertNotSame(NullPlatform.INSTANCE, reopened, "a platform of the process is open again");
		assertSame(reopened, Platforms.current());
		final RecordingPlatform second = new RecordingPlatform();
		Platforms.install(second);
		Platforms.reset();
		assertTrue(second.isClosed(), "reset closes the platform that is open");
	}

	@Test
	void aSecondOpenKeepsThePlatformThatIsAlreadyOpen() {
		final RecordingPlatform recording = new RecordingPlatform();
		final Platform installed = Platforms.install(recording);
		recording.setOverlay(true);
		try (LogWatch watch = new LogWatch(Platforms.class)) {
			assertSame(installed, Platforms.open());
			assertSame(installed, Platforms.open());
			assertFalse(recording.isClosed(), "the platform the loop pumps is not closed by another open");
			assertSame(installed, Platforms.current());
			assertTrue(Platforms.pump(), "and it is still the one pumped");
			assertTrue(watch.all().isEmpty(), "nothing closed, nothing announced again: " + watch.all());
		}
	}

	@Test
	void anOpenOfAnEndedPlatformOpensAnotherOne() {
		final RecordingPlatform recording = new RecordingPlatform();
		final Platform installed = Platforms.install(recording);
		Platforms.close();
		final Platform again = Platforms.open();
		assertNotSame(installed, again);
		assertSame(again, Platforms.current());
	}

	@Test
	void aListenerToldOfTheClosingMeetsTheNullPlatformAndNothingOpensAnother() {
		final RecordingPlatform recording = new RecordingPlatform();
		final Platform installed = Platforms.install(recording);
		recording.setOverlay(true);
		assertTrue(Platforms.pump());
		final List<Platform> seen = new ArrayList<>();
		installed.onOverlay(open -> seen.add(Platforms.current()));
		try (LogWatch watch = new LogWatch(Platforms.class)) {
			Platforms.close();
			assertEquals(1, seen.size(), "the listener is told the overlay closed");
			assertSame(NullPlatform.INSTANCE, seen.get(0), "not the platform that is closing, not a new one");
			assertEquals(List.of("Platform: record closed"), watch.all(), "nothing opened during the closing");
		}
		assertSame(NullPlatform.INSTANCE, Platforms.current());
	}

	@Test
	void pumpWithNothingOpenDoesNothing() {
		Platforms.close();
		assertFalse(Platforms.pump());
	}
}
