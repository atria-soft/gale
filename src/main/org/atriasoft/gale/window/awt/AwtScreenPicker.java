package org.atriasoft.gale.window.awt;

import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.window.pick.OneShot;
import org.atriasoft.gale.window.pick.ScreenPicker;
import org.atriasoft.gale.window.pick.SessionKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Picks a color with a {@link Robot}, on X11, Windows and macOS (not under Wayland, where a client cannot read the screen):
 * the screens are captured first, then one undecorated, always-on-top window per screen shows its capture with a cross
 * cursor and a magnifier of the pixels around the pointer. A click on a screen takes the color of the capture under the
 * pointer, Escape or another button gives up. Working on a capture rather than on the live screen needs no transparent
 * window (so it works under Xvfb and on every window manager) and the color is the one seen when the pick began.
 */
final class AwtScreenPicker implements ScreenPicker {
	private static final Logger LOGGER = LoggerFactory.getLogger(AwtScreenPicker.class);
	/** The pixels shown on a side of the magnifier (odd, so the pointer's pixel is in the middle). */
	private static final int LOUPE_PIXELS = 11;
	/** The size of one pixel in the magnifier. */
	private static final int LOUPE_ZOOM = 10;

	private final SessionKind session;

	/**
	 * Make the picker.
	 * @param session the kind of session: a Robot is of no use under Wayland
	 */
	AwtScreenPicker(final SessionKind session) {
		this.session = session;
	}

	@Override
	public boolean isSupported() {
		return this.session != SessionKind.WAYLAND && !GraphicsEnvironment.isHeadless();
	}

	@Override
	public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
		final OneShot once = new OneShot(onResult);
		final Overlays overlays = new Overlays(once);
		if (!isSupported()) {
			once.accept(ColorPickResult.unsupported());
			return ColorPickHandle.NONE;
		}
		SwingUtilities.invokeLater(overlays::open);
		return () -> {
			once.accept(ColorPickResult.cancelled());
			SwingUtilities.invokeLater(overlays::close);
		};
	}

	/** The windows over the screens of one pick, used on the event dispatch thread. */
	private static final class Overlays {
		private final OneShot once;
		private final List<JFrame> frames = new ArrayList<>();

		Overlays(final OneShot once) {
			this.once = once;
		}

		void open() {
			if (this.once.isDone()) {
				return;
			}
			try {
				final Robot robot = new Robot();
				for (final GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
					final Rectangle bounds = device.getDefaultConfiguration().getBounds();
					final BufferedImage shot = robot.createScreenCapture(bounds);
					this.frames.add(overlay(bounds, shot));
				}
			} catch (final AWTException | SecurityException | UnsupportedOperationException ex) {
				LOGGER.info("a Robot cannot read the screen here: {}", ex.getMessage());
				close();
				this.once.accept(ColorPickResult.unsupported());
				return;
			} catch (final RuntimeException ex) {
				LOGGER.warn("the capture of the screen failed", ex);
				close();
				this.once.accept(ColorPickResult.failed(String.valueOf(ex.getMessage())));
				return;
			}
			for (final JFrame frame : this.frames) {
				frame.setVisible(true);
			}
			if (!this.frames.isEmpty()) {
				this.frames.get(0).toFront();
				this.frames.get(0).requestFocus();
			}
		}

		private JFrame overlay(final Rectangle bounds, final BufferedImage shot) {
			final JFrame frame = new JFrame();
			frame.setUndecorated(true);
			frame.setAlwaysOnTop(true);
			frame.setBounds(bounds);
			final ShotPanel panel = new ShotPanel(shot, this);
			frame.setContentPane(panel);
			final KeyAdapter escape = new KeyAdapter() {
				@Override
				public void keyPressed(final KeyEvent event) {
					if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
						cancelFromUser();
					}
				}
			};
			frame.addKeyListener(escape);
			panel.addKeyListener(escape);
			return frame;
		}

		void picked(final int rgb) {
			this.once.accept(ColorPickResult.pickedRgb(rgb));
			close();
		}

		void cancelFromUser() {
			this.once.accept(ColorPickResult.cancelled());
			close();
		}

		void close() {
			for (final JFrame frame : this.frames) {
				frame.setVisible(false);
				frame.dispose();
			}
			this.frames.clear();
		}
	}

	/** One screen: its capture, the pointer on it, and the magnifier. */
	private static final class ShotPanel extends JPanel {
		private static final long serialVersionUID = 1L;
		private final transient BufferedImage shot;
		private final transient Overlays overlays;
		private Point pointer = null;

		ShotPanel(final BufferedImage shot, final Overlays overlays) {
			this.shot = shot;
			this.overlays = overlays;
			setFocusable(true);
			setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
			final MouseAdapter mouse = new MouseAdapter() {
				@Override
				public void mouseMoved(final MouseEvent event) {
					ShotPanel.this.pointer = event.getPoint();
					repaint();
				}

				@Override
				public void mouseEntered(final MouseEvent event) {
					requestFocusInWindow();
					mouseMoved(event);
				}

				@Override
				public void mousePressed(final MouseEvent event) {
					if (event.getButton() == MouseEvent.BUTTON1) {
						final Point at = pixelOf(event.getPoint());
						ShotPanel.this.overlays.picked(ShotPanel.this.shot.getRGB(at.x, at.y));
					} else {
						ShotPanel.this.overlays.cancelFromUser();
					}
				}
			};
			addMouseListener(mouse);
			addMouseMotionListener(mouse);
		}

		/** The pixel of the capture under a point of the panel (the capture can be bigger than the panel on a scaled screen). */
		private Point pixelOf(final Point point) {
			final int x = Math.max(0, Math.min(this.shot.getWidth() - 1, point.x * this.shot.getWidth() / Math.max(1, getWidth())));
			final int y = Math.max(0, Math.min(this.shot.getHeight() - 1, point.y * this.shot.getHeight() / Math.max(1, getHeight())));
			return new Point(x, y);
		}

		@Override
		protected void paintComponent(final Graphics graphics) {
			final Graphics2D g = (Graphics2D) graphics.create();
			try {
				g.drawImage(this.shot, 0, 0, getWidth(), getHeight(), null);
				if (this.pointer != null) {
					paintLoupe(g);
				}
			} finally {
				g.dispose();
			}
		}

		private void paintLoupe(final Graphics2D g) {
			final Point center = pixelOf(this.pointer);
			final int side = LOUPE_PIXELS * LOUPE_ZOOM;
			final int text = 22;
			int left = this.pointer.x + 24;
			int top = this.pointer.y + 24;
			if (left + side > getWidth()) {
				left = this.pointer.x - 24 - side;
			}
			if (top + side + text > getHeight()) {
				top = this.pointer.y - 24 - side - text;
			}
			for (int dy = 0; dy < LOUPE_PIXELS; dy++) {
				for (int dx = 0; dx < LOUPE_PIXELS; dx++) {
					final int px = Math.max(0, Math.min(this.shot.getWidth() - 1, center.x + dx - LOUPE_PIXELS / 2));
					final int py = Math.max(0, Math.min(this.shot.getHeight() - 1, center.y + dy - LOUPE_PIXELS / 2));
					g.setColor(new Color(this.shot.getRGB(px, py)));
					g.fillRect(left + dx * LOUPE_ZOOM, top + dy * LOUPE_ZOOM, LOUPE_ZOOM, LOUPE_ZOOM);
				}
			}
			final int middle = LOUPE_PIXELS / 2 * LOUPE_ZOOM;
			g.setStroke(new BasicStroke(1.0f));
			g.setColor(Color.BLACK);
			g.drawRect(left + middle - 1, top + middle - 1, LOUPE_ZOOM + 1, LOUPE_ZOOM + 1);
			g.setColor(Color.WHITE);
			g.drawRect(left + middle, top + middle, LOUPE_ZOOM - 1, LOUPE_ZOOM - 1);
			g.setColor(Color.BLACK);
			g.drawRect(left - 1, top - 1, side + 1, side + 1);
			final String label = String.format("#%06X", this.shot.getRGB(center.x, center.y) & 0xFFFFFF);
			g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 13));
			final FontMetrics metrics = g.getFontMetrics();
			g.setColor(Color.BLACK);
			g.fillRect(left - 1, top + side + 1, side + 2, text);
			g.setColor(Color.WHITE);
			g.drawString(label, left + (side - metrics.stringWidth(label)) / 2, top + side + 1 + (text + metrics.getAscent() - metrics.getDescent()) / 2);
		}
	}
}
