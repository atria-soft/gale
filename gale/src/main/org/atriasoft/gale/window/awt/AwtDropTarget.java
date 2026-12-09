package org.atriasoft.gale.window.awt;

import java.awt.Component;
import java.awt.Point;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.dnd.DropTargetListener;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.window.UriList;
import org.atriasoft.gale.window.WindowListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The drops of other programs on the surface of the AWT window: files (the Java list of files, or the
 * {@code text/uri-list} of X11) and texts. Called by AWT on its event dispatch thread (gale's GUI thread), it gives the
 * {@link WindowListener} the drag as it moves (its kind only) and the drop with its content, the position with its origin
 * at the bottom-left of the surface. The pointer shows a copy or a refusal as the application answered last
 * ({@link #setAccept}).
 */
final class AwtDropTarget implements DropTargetListener {
	private static final Logger LOGGER = LoggerFactory.getLogger(AwtDropTarget.class);
	/** The list of files as X11 gives it (a string of URIs). */
	private static final DataFlavor URI_LIST = uriListFlavor();

	private final Component component;
	private final WindowListener listener;
	/** The answer of the application for where the pointer is: a drop is shown as taken, or refused. */
	private volatile boolean accept = true;

	/**
	 * Take the drops of a surface.
	 * @param component the surface
	 * @param listener what receives the drags
	 */
	AwtDropTarget(final Component component, final WindowListener listener) {
		this.component = component;
		this.listener = listener;
		new DropTarget(component, DnDConstants.ACTION_COPY_OR_MOVE, this, true);
	}

	private static DataFlavor uriListFlavor() {
		try {
			return new DataFlavor("text/uri-list;class=java.lang.String");
		} catch (final ClassNotFoundException ex) {
			return null;
		}
	}

	/**
	 * @param value true when a drop where the pointer is would be taken
	 */
	void setAccept(final boolean value) {
		this.accept = value;
	}

	/**
	 * @param flavors what the drag offers
	 * @return what it carries for gale, null for something else (an image, a link of a browser alone...)
	 */
	private static DropData.Kind kindOf(final DataFlavor[] flavors) {
		boolean text = false;
		for (final DataFlavor flavor : flavors) {
			if (DataFlavor.javaFileListFlavor.equals(flavor) || (URI_LIST != null && URI_LIST.equals(flavor))) {
				return DropData.Kind.FILES;
			}
			if (DataFlavor.stringFlavor.equals(flavor)) {
				text = true;
			}
		}
		return text ? DropData.Kind.TEXT : null;
	}

	private Vector2f position(final Point point) {
		return new Vector2f(point.x, this.component.getHeight() - point.y);
	}

	private void moved(final DropTargetDragEvent event, final DragStatus status) {
		final DropData.Kind kind = kindOf(event.getCurrentDataFlavors());
		if (kind == null) {
			event.rejectDrag();
			return;
		}
		this.listener.drag(status, position(event.getLocation()), kind == DropData.Kind.FILES ? DropData.SOME_FILES
				: DropData.SOME_TEXT);
		if (this.accept) {
			event.acceptDrag(DnDConstants.ACTION_COPY);
		} else {
			event.rejectDrag();
		}
	}

	@Override
	public void dragEnter(final DropTargetDragEvent event) {
		this.accept = true;
		moved(event, DragStatus.ENTER);
	}

	@Override
	public void dragOver(final DropTargetDragEvent event) {
		moved(event, DragStatus.OVER);
	}

	@Override
	public void dropActionChanged(final DropTargetDragEvent event) {
		moved(event, DragStatus.OVER);
	}

	@Override
	public void dragExit(final DropTargetEvent event) {
		this.listener.drag(DragStatus.LEAVE, Vector2f.ZERO, DropData.SOME_FILES);
	}

	@Override
	public void drop(final DropTargetDropEvent event) {
		final Vector2f where = position(event.getLocation());
		final DropData.Kind kind = kindOf(event.getCurrentDataFlavors());
		if (kind == null || !this.accept) {
			event.rejectDrop();
			this.listener.drag(DragStatus.LEAVE, where, DropData.SOME_FILES);
			return;
		}
		event.acceptDrop(DnDConstants.ACTION_COPY);
		DropData data = null;
		try {
			data = read(event.getTransferable(), kind);
		} catch (final UnsupportedFlavorException | IOException | RuntimeException ex) {
			LOGGER.warn("A drop could not be read: {}", ex.getMessage());
		}
		event.dropComplete(data != null);
		if (data == null) {
			this.listener.drag(DragStatus.LEAVE, where, DropData.SOME_FILES);
			return;
		}
		this.listener.drag(DragStatus.DROP, where, data);
	}

	private static DropData read(final Transferable transferable, final DropData.Kind kind)
			throws UnsupportedFlavorException, IOException {
		if (kind == DropData.Kind.TEXT) {
			return DropData.ofText((String) transferable.getTransferData(DataFlavor.stringFlavor));
		}
		if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
			final List<Path> files = new ArrayList<>();
			for (final Object item : (List<?>) transferable.getTransferData(DataFlavor.javaFileListFlavor)) {
				if (item instanceof final File file) {
					files.add(file.toPath().toAbsolutePath());
				}
			}
			return DropData.ofFiles(files);
		}
		return DropData.ofFiles(UriList.parse((String) transferable.getTransferData(URI_LIST)));
	}
}
