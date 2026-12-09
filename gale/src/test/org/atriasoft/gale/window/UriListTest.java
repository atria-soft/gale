package org.atriasoft.gale.window;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The list of URIs of X11 gives the files it names, and skips its comments and what is not a file. */
class UriListTest {
	@Test
	void theFilesAreReadInOrder() {
		assertEquals(List.of(Path.of("/home/a/b.txt"), Path.of("/tmp/c d.png")),
				UriList.parse("file:///home/a/b.txt\r\nfile:///tmp/c%20d.png\r\n"));
	}

	@Test
	void commentsBlankLinesAndOtherSchemesAreSkipped() {
		assertEquals(List.of(Path.of("/x")),
				UriList.parse("# a comment\n\nhttp://example.org/page\nfile:///x\nnot a uri ::\n"));
	}

	@Test
	void nothingGivesNoFile() {
		assertEquals(List.of(), UriList.parse(null));
		assertEquals(List.of(), UriList.parse(""));
	}
}
