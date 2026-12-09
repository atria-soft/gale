package org.atriasoft.gale.window;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads a {@code text/uri-list} (RFC 2483): the files a file manager of X11 gives when the Java list of files is not
 * offered. One URI per line, the lines that start with {@code #} are comments; only the {@code file:} URIs are files, the
 * others are skipped.
 */
public final class UriList {
	private UriList() {}

	/**
	 * @param uriList the text of the list (null gives none)
	 * @return the files it names, in its order
	 */
	public static List<Path> parse(final String uriList) {
		final List<Path> out = new ArrayList<>();
		if (uriList == null) {
			return out;
		}
		for (final String raw : uriList.split("\r?\n")) {
			final String line = raw.strip();
			if (line.isEmpty() || line.startsWith("#")) {
				continue;
			}
			try {
				final URI uri = new URI(line);
				if ("file".equalsIgnoreCase(uri.getScheme())) {
					out.add(Path.of(uri));
				}
			} catch (final URISyntaxException | IllegalArgumentException ex) {
				// not a URI of a file: skipped
			}
		}
		return out;
	}
}
