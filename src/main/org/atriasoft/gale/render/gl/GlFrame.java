package org.atriasoft.gale.render.gl;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameRules;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.WindowTarget;

/**
 * A frame of the OpenGL device (RENDER_API.md section 2.10): the common rules of the frame, its slices of the ring, the
 * window captures served when it closes. GL runs each command at once; {@link #close()} reads the captures, then puts the
 * fence of the frame after its commands. Render thread only.
 */
final class GlFrame implements Frame {
	/** Alignment of the vertex and index slices of the ring. */
	private static final long VERTEX_ALIGNMENT = 16L;

	private final GlDevice device;
	private final FrameRules rules;
	private final long index;
	private final GlWindowTarget window;
	private final long uniformAlignment;
	private final List<Consumer<PixelData>> captures = new ArrayList<>();

	GlFrame(final GlDevice device, final long index, final GlWindowTarget window) {
		this.device = device;
		this.index = index;
		this.window = window;
		this.rules = new FrameRules(device.capabilities(), index, device.uploads(), device.guard());
		this.uniformAlignment = Math.max(GlFrame.VERTEX_ALIGNMENT, device.capabilities().uniformOffsetAlignment());
	}

	FrameRules rules() {
		return this.rules;
	}

	@Override
	public long index() {
		return this.index;
	}

	@Override
	public WindowTarget window() {
		this.rules.requireOpen("window");
		return this.window;
	}

	@Override
	public CommandEncoder encoder() {
		this.rules.requireOpen("encoder");
		throw new UnsupportedOperationException("the commands of a GL frame are not recorded yet");
	}

	@Override
	public TransientSlice transientVertices(final long bytes) {
		this.rules.checkTransient(bytes, "Vertices");
		return this.device.ring().allocate(this.index, bytes, GlFrame.VERTEX_ALIGNMENT);
	}

	@Override
	public TransientSlice transientIndices(final long bytes) {
		this.rules.checkTransient(bytes, "Indices");
		return this.device.ring().allocate(this.index, bytes, GlFrame.VERTEX_ALIGNMENT);
	}

	@Override
	public TransientSlice transientUniforms(final long bytes) {
		this.rules.checkTransient(bytes, "Uniforms");
		return this.device.ring().allocate(this.index, bytes, this.uniformAlignment);
	}

	@Override
	public void captureWindow(final Consumer<PixelData> consumer) {
		this.rules.requireOpen("captureWindow");
		this.captures.add(Objects.requireNonNull(consumer, "consumer"));
	}

	@Override
	public void close() {
		if (this.rules.isClosed()) {
			this.rules.close();
			return;
		}
		try {
			this.rules.close();
		} finally {
			try {
				if (!this.captures.isEmpty()) {
					final PixelData pixels = this.device.readWindow(this.window);
					for (final Consumer<PixelData> capture : this.captures) {
						capture.accept(pixels);
					}
				}
			} finally {
				// the facade draws what follows (the widgets, the next frame of a legacy caller): it gets its state back
				this.device.cache().restoreForFacade(GlWriter.INSTANCE);
				this.device.frameEnded(this);
			}
		}
	}
}
