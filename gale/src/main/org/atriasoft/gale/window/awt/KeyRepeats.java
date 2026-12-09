package org.atriasoft.gale.window.awt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * The auto-repeat of the keys of the AWT window, pure: a held key gives one press, presses flagged as repeat while held,
 * then one release at the real release; a repeat is never a release.
 * <ul>
 * <li>Windows and macOS repeat a held key as presses alone: a press of a key held already is a repeat.</li>
 * <li>X11 repeats a held key as a release then a press that carry the same time ({@link #PAIR_MS}). The release cannot be
 * told from a real one when it arrives, so it is held back: the press of its pair drops it and is a repeat; any other key
 * event, the start of a frame without the press of the pair waiting in the queue, or the loss of the focus send it.</li>
 * </ul>
 * Used on the GUI thread only. {@code E} is what the window needs to send a release (the AWT event).
 * @param <E> the event of a release
 */
final class KeyRepeats<E> {
	/** Longest time between the release and the press of one auto-repeat of a held key, in milliseconds. */
	static final long PAIR_MS = 2;

	/** A release held back. */
	private record Held<E>(int key, long when, E event) {}

	/** The keys pressed and not released yet (a release held back keeps its key here). */
	private final Set<Integer> down = new HashSet<>();
	/** The releases held back, in their order of arrival. */
	private final List<Held<E>> held = new ArrayList<>();

	/** What to do with a press: the releases to send before it, then the press, flagged as repeat or not. */
	record Press<E>(List<E> releasesFirst, boolean repeat) {}

	/**
	 * A key pressed.
	 * @param key the key (the unique index of the window)
	 * @param when the time of the event, in milliseconds
	 * @return the releases to send first (held back, of other keys, or of this key when the press is not its pair), then
	 *         whether the press is a repeat
	 */
	Press<E> pressed(final int key, final long when) {
		final List<E> first = new ArrayList<>();
		boolean paired = false;
		final Iterator<Held<E>> iterator = this.held.iterator();
		while (iterator.hasNext()) {
			final Held<E> release = iterator.next();
			iterator.remove();
			if (release.key() == key && KeyRepeats.pairs(release.when(), when)) {
				// the release of an X11 auto-repeat: never sent, the key stays down
				paired = true;
				continue;
			}
			this.down.remove(release.key());
			first.add(release.event());
		}
		final boolean repeat = paired || this.down.contains(key);
		this.down.add(key);
		return new Press<>(first, repeat);
	}

	/**
	 * A key released: held back until it is known not to be the first half of an X11 auto-repeat.
	 * @param key the key (the unique index of the window)
	 * @param when the time of the event, in milliseconds
	 * @param event what sends the release later
	 * @return the releases held back before it, to send now (the press of their pair would have come before this event)
	 */
	List<E> released(final int key, final long when, final E event) {
		final List<E> first = takeAll();
		this.held.add(new Held<>(key, when, event));
		return first;
	}

	/**
	 * Before a frame: the releases held back whose pair is not waiting in the queue are real.
	 * @param pairQueued tells whether the press of the pair of a release ({@code key}, {@code when}) waits in the queue
	 * @return the releases to send now, in their order
	 */
	List<E> due(final PairQueued pairQueued) {
		if (this.held.isEmpty()) {
			return List.of();
		}
		final List<E> out = new ArrayList<>();
		final Iterator<Held<E>> iterator = this.held.iterator();
		while (iterator.hasNext()) {
			final Held<E> release = iterator.next();
			if (pairQueued.test(release.key(), release.when())) {
				continue;
			}
			iterator.remove();
			this.down.remove(release.key());
			out.add(release.event());
		}
		return out;
	}

	/**
	 * Every release held back (the focus lost, a release of another key).
	 * @return the releases to send now, in their order
	 */
	List<E> takeAll() {
		if (this.held.isEmpty()) {
			return List.of();
		}
		final List<E> out = new ArrayList<>();
		for (final Held<E> release : this.held) {
			this.down.remove(release.key());
			out.add(release.event());
		}
		this.held.clear();
		return out;
	}

	/** @return true while a release is held back */
	boolean holding() {
		return !this.held.isEmpty();
	}

	/**
	 * Whether a press at {@code pressWhen} is the second half of the auto-repeat of a release at {@code releaseWhen}.
	 * @param releaseWhen time of the release, in milliseconds
	 * @param pressWhen time of the press, in milliseconds
	 * @return true for the pair of one auto-repeat
	 */
	static boolean pairs(final long releaseWhen, final long pressWhen) {
		final long gap = pressWhen - releaseWhen;
		return gap >= 0 && gap <= KeyRepeats.PAIR_MS;
	}

	/** Tells whether the press of the pair of a release held back waits in the event queue. */
	@FunctionalInterface
	interface PairQueued {
		/**
		 * @param key the key released
		 * @param when the time of the release, in milliseconds
		 * @return true when a press of that key, of the same time, waits in the queue
		 */
		boolean test(int key, long when);
	}
}
