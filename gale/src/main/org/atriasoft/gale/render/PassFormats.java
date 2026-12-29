package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.List;

/**
 * What a pass draws into, without the textures: the formats of its attachments and their samples. The part of a pass a pipeline
 * is compiled for, by which {@link RenderDevice#prepare} compiles it before the pass exists.
 * @param colors the formats of the colour attachments, in order (none for a depth-only pass)
 * @param depth the format of the depth attachment, null when there is none
 * @param samples the samples of the attachments, 1 without multisampling
 */
public record PassFormats(List<TextureFormat> colors, TextureFormat depth, int samples) {
	/** Copies the list. */
	public PassFormats {
		colors = List.copyOf(colors);
	}

	/**
	 * The formats of a pass.
	 * @param desc the pass
	 * @return its formats
	 */
	public static PassFormats of(final RenderPassDesc desc) {
		final List<TextureFormat> colors = new ArrayList<>();
		int samples = 1;
		for (final ColorAttachment color : desc.colors()) {
			colors.add(color.view().texture().desc().format());
			samples = color.view().texture().desc().samples();
		}
		TextureFormat depth = null;
		if (desc.depth() != null) {
			depth = desc.depth().view().texture().desc().format();
			samples = desc.depth().view().texture().desc().samples();
		}
		return new PassFormats(colors, depth, samples);
	}

	/**
	 * The formats of a pass that draws into the whole of an off-screen target.
	 * @param target the target
	 * @return its formats
	 */
	public static PassFormats of(final RenderTargetDesc target) {
		return new PassFormats(target.colorFormats(), target.depthFormat(), target.samples());
	}

	/**
	 * The formats of a pass that draws into the window, with its depth when it has one.
	 * @param window the window of a frame
	 * @return its formats
	 */
	public static PassFormats of(final WindowTarget window) {
		return new PassFormats(List.of(window.color().texture().desc().format()), window.depth() == null ? null : window.depth().texture().desc().format(),
				window.samples());
	}
}
