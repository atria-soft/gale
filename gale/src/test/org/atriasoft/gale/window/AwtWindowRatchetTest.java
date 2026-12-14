package org.atriasoft.gale.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * The AWT window is gone (lot S5.6, doc/SDL_S5.md section 4): no main source of the four modules of gale (gale, gale-null, gale-vk,
 * gale-gl) imports or writes in full a class of AWT that opens a window, takes an event, reads the screen or the clipboard
 * ({@code javax.swing}, {@code java.awt.event}, {@code java.awt.dnd}, {@code java.awt.datatransfer}, {@code java.awt.im},
 * {@code java.awt.peer}, and {@code java.awt.} followed by {@code Frame}, {@code Window}, {@code Dialog}, {@code Component},
 * {@code Container}, {@code Canvas}, {@code Panel}, {@code Button}, {@code Label}, {@code PopupMenu}, {@code FileDialog},
 * {@code Robot}, {@code Toolkit}, {@code EventQueue}, {@code AWTEvent}, {@code KeyboardFocusManager}, {@code GraphicsEnvironment},
 * {@code GraphicsDevice}, {@code GraphicsConfiguration}, {@code MouseInfo}, {@code Cursor}, {@code Desktop}, {@code Taskbar},
 * {@code SplashScreen}, {@code SystemTray}, {@code TrayIcon}). The images stay allowed: {@code java.awt.image}, {@code java.awt.geom},
 * {@code Graphics}, {@code Graphics2D}, {@code Color}, {@code RenderingHints}, {@code BasicStroke}, {@code Rectangle}, {@code Shape},
 * {@code Dimension}... (the textures, the icons, the drawn cursors, the capture are made on a {@code BufferedImage}, which needs no
 * screen). Ratchet at 0.
 */
class AwtWindowRatchetTest {
	/** The modules of gale, folders of the parent of this module. */
	private static final List<String> MODULES = List.of("gale", "gale-null", "gale-vk", "gale-gl");
	private static final Path MAIN = Path.of("src/main/org/atriasoft/gale");
	/** What a main source of gale never names: the AWT and Swing classes of a window (see the class comment). */
	static final Pattern FORBIDDEN = Pattern.compile("\\bjavax\\.swing\\b|\\bjava\\.awt\\.(?:event|dnd|datatransfer|im|peer)\\b"
			+ "|\\bjava\\.awt\\.(?:Frame|Window|Dialog|Component|Container|Canvas|Panel|Button|Label|PopupMenu|FileDialog|Robot|Toolkit"
			+ "|EventQueue|AWTEvent|KeyboardFocusManager|GraphicsEnvironment|GraphicsDevice|GraphicsConfiguration|MouseInfo|Cursor|Desktop"
			+ "|Taskbar|SplashScreen|SystemTray|TrayIcon)\\b|\\bjava\\.awt\\.\\*");

	@Test
	void noMainSourceOfGaleNamesAWindowClassOfAwtOrSwing() throws IOException {
		final List<String> offenders = new ArrayList<>();
		int files = 0;
		for (final String module : AwtWindowRatchetTest.MODULES) {
			final Path root = Path.of("..", module).resolve(AwtWindowRatchetTest.MAIN);
			if (!Files.isDirectory(root)) {
				continue;
			}
			try (Stream<Path> walk = Files.walk(root)) {
				for (final Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
					files++;
					final List<String> lines = Files.readAllLines(file);
					for (int i = 0; i < lines.size(); i++) {
						if (AwtWindowRatchetTest.FORBIDDEN.matcher(lines.get(i)).find()) {
							offenders.add(module + "/" + root.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
						}
					}
				}
			}
		}
		assertTrue(files > 300, "the scan must see the four modules, saw " + files + " files");
		assertEquals(List.of(), offenders, "a class of the AWT window came back in gale");
	}

	@Test
	void theAwtWindowPackageAndItsServiceAreGone() {
		assertFalse(Files.exists(Path.of("..", "gale").resolve(AwtWindowRatchetTest.MAIN).resolve("window/awt")), "window.awt came back");
		assertFalse(Files.exists(Path.of("..", "gale-gl", "src", "resources", "META-INF", "services", "org.atriasoft.gale.window.awt.AwtSurfaceFactory")),
				"the service of the AWT canvas came back");
		assertFalse(Files.exists(Path.of("..", "gale-gl").resolve(AwtWindowRatchetTest.MAIN).resolve("render/gl/GlAwtSurface.java")), "GlAwtSurface came back");
	}

	@Test
	void theRuleSeesWhatItForbidsAndSparesTheImages() {
		for (final String line : List.of("import javax.swing.JFrame;", "import java.awt.event.KeyEvent;", "import java.awt.dnd.DropTarget;",
				"import java.awt.datatransfer.DataFlavor;", "import java.awt.im.InputContext;", "import java.awt.Toolkit;", "java.awt.Robot r;",
				"import java.awt.Frame;", "import java.awt.Cursor;", "import java.awt.*;", "import java.awt.GraphicsEnvironment;",
				"import java.awt.Desktop;", "import java.awt.Taskbar;", "import java.awt.SplashScreen;", "import java.awt.SystemTray;",
				"import java.awt.TrayIcon;", "import java.awt.FileDialog;", "import java.awt.GraphicsConfiguration;", "import java.awt.Panel;",
				"import java.awt.Button;", "import java.awt.Label;", "import java.awt.PopupMenu;", "import java.awt.AWTEvent;",
				"import java.awt.peer.FramePeer;")) {
			assertTrue(AwtWindowRatchetTest.FORBIDDEN.matcher(line).find(), line);
		}
		for (final String line : List.of("import java.awt.image.BufferedImage;", "import java.awt.geom.Path2D;", "import java.awt.Graphics2D;",
				"import java.awt.Color;", "import java.awt.RenderingHints;", "import java.awt.BasicStroke;", "import java.awt.Rectangle;",
				"import java.awt.Dimension;", "import java.awt.Shape;", "import javax.imageio.ImageIO;", "import org.atriasoft.gale.context.Cursor;")) {
			assertFalse(AwtWindowRatchetTest.FORBIDDEN.matcher(line).find(), line);
		}
	}
}
