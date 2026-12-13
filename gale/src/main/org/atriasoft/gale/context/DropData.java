package org.atriasoft.gale.context;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * What a drag from another program carries: files (from the file manager) or a text. While the drag moves
 * ({@link DragStatus#ENTER}, {@link DragStatus#OVER}) only its kind is known, its content is empty (the window system gives
 * it at the drop); at {@link DragStatus#DROP} it holds the files or the text. The SDL window does not even know the kind while the
 * drag moves ({@link Kind#UNKNOWN}, {@link #SOME_DATA}): SDL says it at the drop only.
 * @param kind files, text, or unknown while the drag moves over an SDL window
 * @param files the files, absolute paths (empty for a text, and before the drop)
 * @param text the text ("" for files, and before the drop)
 */
public record DropData(
		Kind kind,
		List<Path> files,
		String text) {
	/** What a drag carries. */
	public enum Kind {
		/** Files or folders. */
		FILES,
		/** A text. */
		TEXT,
		/** Not known yet: the window system tells what a drag carries at the drop only (SDL). Never at {@link DragStatus#DROP}. */
		UNKNOWN
	}

	/** Files whose names are not known yet: a drag of files that moves over the window. */
	public static final DropData SOME_FILES = new DropData(Kind.FILES, List.of(), "");
	/** A text not known yet: a drag of text that moves over the window. */
	public static final DropData SOME_TEXT = new DropData(Kind.TEXT, List.of(), "");
	/** A drag whose kind is not known yet: files or a text that moves over a window whose system does not say (SDL). */
	public static final DropData SOME_DATA = new DropData(Kind.UNKNOWN, List.of(), "");

	/**
	 * @param kind files, text or unknown
	 * @param files the files (copied)
	 * @param text the text
	 * @throws NullPointerException for a null value
	 */
	public DropData {
		Objects.requireNonNull(kind, "kind");
		files = List.copyOf(files);
		Objects.requireNonNull(text, "text");
	}

	/**
	 * @param files the files dropped
	 * @return a drop of files
	 */
	public static DropData ofFiles(final List<Path> files) {
		return new DropData(Kind.FILES, files, "");
	}

	/**
	 * @param text the text dropped
	 * @return a drop of text
	 */
	public static DropData ofText(final String text) {
		return new DropData(Kind.TEXT, List.of(), text);
	}

	/**
	 * @return true for files
	 */
	public boolean isFiles() {
		return this.kind == Kind.FILES;
	}

	/**
	 * @return true for a text
	 */
	public boolean isText() {
		return this.kind == Kind.TEXT;
	}
}
