package org.atriasoft.gale.window.awt;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

import org.atriasoft.gale.context.Cursor;

/**
 * The mouse cursors of the AWT window: each {@link Cursor} of gale is one of the predefined cursors of AWT, or a shape drawn
 * here (AWT has no double arrow, no hand that grabs, no circle with a bar, and its only way to hide the cursor is an image).
 * The mapping is a switch over the whole enum, without a default: a value added to {@link Cursor} does not compile until it
 * is mapped here. Drawing an image works without a screen ({@link #draw}); making the AWT cursor of it needs one, a headless
 * AWT gets the default arrow.
 */
final class AwtCursors {
	/** A shape drawn here, for the cursors AWT has not. */
	enum Glyph {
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
		NE_SW
	}

	/** What {@link #predefined} gives for a cursor that is drawn. */
	static final int NOT_PREDEFINED = -1;
	/** The side of the grid the shapes are drawn on, in pixels. */
	private static final int GRID = 32;
	private static final Color OUTLINE = Color.WHITE;
	private static final Color FILL = Color.BLACK;

	private final AwtNativeCursors natives = new AwtNativeCursors();

	/**
	 * The predefined AWT cursor of a cursor.
	 * @param cursor the cursor of gale
	 * @return one of the constants {@code AwtNativeCursors} constants, or {@link #NOT_PREDEFINED} when it is drawn
	 */
	static int predefined(final Cursor cursor) {
		return switch (cursor) {
			case arrow, leftArrow, info, help -> AwtNativeCursors.DEFAULT;
			case destroy, spray, crossHair -> AwtNativeCursors.CROSSHAIR;
			case cycle, wait -> AwtNativeCursors.WAIT;
			case text -> AwtNativeCursors.TEXT;
			case resizeUp -> AwtNativeCursors.N_RESIZE;
			case resizeDown -> AwtNativeCursors.S_RESIZE;
			case resizeLeft -> AwtNativeCursors.W_RESIZE;
			case resizeRight -> AwtNativeCursors.E_RESIZE;
			case cornerTopLeft -> AwtNativeCursors.NW_RESIZE;
			case cornerTopRight -> AwtNativeCursors.NE_RESIZE;
			case cornerButtomLeft -> AwtNativeCursors.SW_RESIZE;
			case cornerButtomRight -> AwtNativeCursors.SE_RESIZE;
			case pointer -> AwtNativeCursors.HAND;
			case move -> AwtNativeCursors.MOVE;
			case none, slideUpDown, slideLeftRight, grab, grabbing, notAllowed, resizeColumn, resizeRow, resizeNwSe,
					resizeNeSw -> NOT_PREDEFINED;
		};
	}

	/**
	 * The shape drawn for a cursor.
	 * @param cursor the cursor of gale
	 * @return the shape, null when the cursor is a predefined one of AWT ({@link #predefined})
	 */
	static Glyph glyph(final Cursor cursor) {
		return switch (cursor) {
			case none -> Glyph.TRANSPARENT;
			case grab -> Glyph.GRAB;
			case grabbing -> Glyph.GRABBING;
			case notAllowed -> Glyph.NOT_ALLOWED;
			case slideLeftRight, resizeColumn -> Glyph.COLUMN;
			case slideUpDown, resizeRow -> Glyph.ROW;
			case resizeNwSe -> Glyph.NW_SE;
			case resizeNeSw -> Glyph.NE_SW;
			case arrow, leftArrow, info, destroy, help, cycle, spray, wait, text, crossHair, resizeUp, resizeDown, resizeLeft,
					resizeRight, cornerTopLeft, cornerTopRight, cornerButtomLeft, cornerButtomRight, pointer, move -> null;
		};
	}

	/**
	 * Show a cursor over components (the window and its surface: a cursor of the surface hides the one of the window).
	 * @param cursor the cursor of gale
	 * @param components the components that show it
	 */
	void apply(final Cursor cursor, final Component... components) {
		final Glyph glyph = glyph(cursor);
		// the hand and the arrows point from their middle, the hidden cursor from its corner
		this.natives.apply(cursor.name(), predefined(cursor), size -> draw(glyph, size), glyph != Glyph.TRANSPARENT, components);
	}

	/**
	 * Draw a shape on a transparent image (a black shape with a white outline, readable on any background).
	 * @param glyph the shape
	 * @param size the side of the image, in pixels
	 * @return the image
	 */
	static BufferedImage draw(final Glyph glyph, final int size) {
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
				case TRANSPARENT -> {
				}
			}
		} finally {
			g.dispose();
		}
		return image;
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
