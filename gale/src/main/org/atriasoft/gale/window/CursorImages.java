package org.atriasoft.gale.window;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * The shapes of mouse cursor that no window system has by name, drawn here (the hands that grab, the double arrows, the circle with a
 * bar, the hidden cursor, the arrow that points left, the arrow with an "i" and the arrow with a "?") on an image: Java2D on a
 * {@link BufferedImage}, which needs no screen. The SDL window (lot S5.1) makes the two hands and the three arrows of them.
 * Pure: tested without a window ({@code CursorImagesTest}).
 */
public final class CursorImages {
	/** A shape drawn here, for the cursors a window system has not. */
	public enum Glyph {
		/** Nothing: the cursor is hidden. */
		TRANSPARENT,
		/** The open hand. */
		GRAB,
		/** The closed hand. */
		GRABBING,
		/** The circle with a bar. */
		NOT_ALLOWED,
		/** The double arrow left-right. */
		COLUMN,
		/** The double arrow up-down. */
		ROW,
		/** The double arrow from the top left to the bottom right. */
		NW_SE,
		/** The double arrow from the top right to the bottom left. */
		NE_SW,
		/** The arrow whose tip points left (the hotspot is the tip). */
		LEFT_ARROW,
		/** The usual arrow with a small "i" in a disc beside it (the hotspot is the tip). */
		INFO,
		/** The usual arrow with a "?" in a disc beside it (the hotspot is the tip). */
		HELP
	}

	/** The side of the grid the shapes are drawn on, in pixels. */
	private static final int GRID = 32;
	/** The tip of the usual arrow (info, help), on the grid. */
	private static final float TIP_X = 4;
	private static final float TIP_Y = 3;
	/** The tip of the arrow that points left, on the grid: at the left, half way down. */
	private static final float LEFT_TIP_X = 4;
	private static final float LEFT_TIP_Y = GRID / 2;
	private static final Color OUTLINE = Color.WHITE;
	private static final Color FILL = Color.BLACK;

	private CursorImages() {
	}

	/**
	 * Draw a shape on a transparent image (a black shape with a white outline, readable on any background).
	 * @param glyph the shape
	 * @param size the side of the image, in pixels
	 * @return the image
	 */
	public static BufferedImage draw(final Glyph glyph, final int size) {
		final BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		if (glyph == Glyph.TRANSPARENT) {
			return image;
		}
		final Graphics2D g = image.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
			final double scale = (double) size / GRID;
			g.scale(scale, scale);
			switch (glyph) {
				case GRAB -> paintHand(g, false);
				case GRABBING -> paintHand(g, true);
				case NOT_ALLOWED -> paintNotAllowed(g);
				case COLUMN -> paintDoubleArrow(g, 0.0);
				case ROW -> paintDoubleArrow(g, Math.PI / 2.0);
				case NW_SE -> paintDoubleArrow(g, Math.PI / 4.0);
				case NE_SW -> paintDoubleArrow(g, -Math.PI / 4.0);
				case LEFT_ARROW -> paintLeftArrow(g);
				case INFO -> paintArrowWithDisc(g, false);
				case HELP -> paintArrowWithDisc(g, true);
				case TRANSPARENT -> {
				}
			}
		} finally {
			g.dispose();
		}
		return image;
	}

	/**
	 * The pointing spot of a shape: the tip for the arrows, the middle of the image for the others.
	 * @param glyph the shape
	 * @param size the side of the image, in pixels
	 * @return the column of the spot
	 */
	public static int hotspotX(final Glyph glyph, final int size) {
		return switch (glyph) {
			case LEFT_ARROW -> Math.round(LEFT_TIP_X * size / GRID);
			case INFO, HELP -> Math.round(TIP_X * size / GRID);
			default -> size / 2;
		};
	}

	/**
	 * The pointing spot of a shape: the tip for the arrows, the middle of the image for the others.
	 * @param glyph the shape
	 * @param size the side of the image, in pixels
	 * @return the row of the spot
	 */
	public static int hotspotY(final Glyph glyph, final int size) {
		return switch (glyph) {
			case LEFT_ARROW -> Math.round(LEFT_TIP_Y * size / GRID);
			case INFO, HELP -> Math.round(TIP_Y * size / GRID);
			default -> size / 2;
		};
	}

	/** The arrow that points left: a head, a shaft. */
	private static void paintLeftArrow(final Graphics2D g) {
		final Path2D.Float arrow = new Path2D.Float();
		arrow.moveTo(LEFT_TIP_X, LEFT_TIP_Y);
		arrow.lineTo(14, 6);
		arrow.lineTo(14, 12);
		arrow.lineTo(28, 12);
		arrow.lineTo(28, 20);
		arrow.lineTo(14, 20);
		arrow.lineTo(14, 26);
		arrow.closePath();
		paintShape(g, arrow);
	}

	/** The usual arrow, its tip at the top left, and a disc at the bottom right with an "i" or a "?" in white. */
	private static void paintArrowWithDisc(final Graphics2D g, final boolean question) {
		final Path2D.Float arrow = new Path2D.Float();
		arrow.moveTo(TIP_X, TIP_Y);
		arrow.lineTo(TIP_X, 21);
		arrow.lineTo(8.5f, 17);
		arrow.lineTo(11.5f, 23.5f);
		arrow.lineTo(14.5f, 22);
		arrow.lineTo(11.5f, 15.5f);
		arrow.lineTo(17, 15.5f);
		arrow.closePath();
		paintShape(g, arrow);
		paintShape(g, new Ellipse2D.Float(16.5f, 16.5f, 13, 13));
		g.setColor(OUTLINE);
		if (question) {
			g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
			g.draw(new Arc2D.Float(20.5f, 18.1f, 5, 5, 160, -250, Arc2D.OPEN));
			g.draw(new Line2D.Float(23, 23.1f, 23, 24.6f));
			g.fill(new Ellipse2D.Float(22.1f, 25.4f, 1.8f, 1.8f));
		} else {
			g.fill(new Ellipse2D.Float(22, 18.4f, 2, 2));
			g.fill(new Rectangle2D.Float(22, 21.4f, 2, 5.4f));
		}
	}

	/** A shape filled in black with a white outline around it. */
	private static void paintShape(final Graphics2D g, final Shape shape) {
		g.setColor(OUTLINE);
		g.setStroke(new BasicStroke(3.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(shape);
		g.setColor(FILL);
		g.fill(shape);
	}

	private static void paintDoubleArrow(final Graphics2D g, final double angle) {
		final Path2D.Float arrow = new Path2D.Float();
		arrow.moveTo(3, 16);
		arrow.lineTo(11, 8);
		arrow.lineTo(11, 13.5f);
		arrow.lineTo(21, 13.5f);
		arrow.lineTo(21, 8);
		arrow.lineTo(29, 16);
		arrow.lineTo(21, 24);
		arrow.lineTo(21, 18.5f);
		arrow.lineTo(11, 18.5f);
		arrow.lineTo(11, 24);
		arrow.closePath();
		paintShape(g, AffineTransform.getRotateInstance(angle, GRID / 2.0, GRID / 2.0).createTransformedShape(arrow));
	}

	private static void paintNotAllowed(final Graphics2D g) {
		final Area sign = new Area(new Ellipse2D.Float(5, 5, 22, 22));
		sign.subtract(new Area(new Ellipse2D.Float(9, 9, 14, 14)));
		final Path2D.Float bar = new Path2D.Float();
		bar.moveTo(8.5f, 11.5f);
		bar.lineTo(11.5f, 8.5f);
		bar.lineTo(23.5f, 20.5f);
		bar.lineTo(20.5f, 23.5f);
		bar.closePath();
		sign.add(new Area(bar));
		paintShape(g, sign);
	}

	/** The hand of a grab: open with its four fingers up, closed with the knuckles of the fist. */
	private static void paintHand(final Graphics2D g, final boolean closed) {
		final Area hand = new Area();
		if (closed) {
			hand.add(new Area(new RoundRectangle2D.Float(7, 14, 18, 12, 6, 6)));
			for (int finger = 0; finger < 4; finger++) {
				hand.add(new Area(new RoundRectangle2D.Float(8 + finger * 4.2f, 10, 4.6f, 8, 4, 4)));
			}
			hand.add(new Area(new RoundRectangle2D.Float(4, 15, 8, 5, 5, 5)));
		} else {
			hand.add(new Area(new RoundRectangle2D.Float(8, 14, 17, 13, 7, 7)));
			final float[] tops = {7, 4, 5, 8};
			for (int finger = 0; finger < 4; finger++) {
				hand.add(new Area(new RoundRectangle2D.Float(8.5f + finger * 4.1f, tops[finger], 3.8f, 14, 3.8f, 3.8f)));
			}
			final Path2D.Float thumb = new Path2D.Float();
			thumb.moveTo(9, 20);
			thumb.lineTo(3.5f, 14.5f);
			thumb.lineTo(6.5f, 12.5f);
			thumb.lineTo(12, 17);
			thumb.closePath();
			hand.add(new Area(thumb));
		}
		paintShape(g, hand);
	}
}
