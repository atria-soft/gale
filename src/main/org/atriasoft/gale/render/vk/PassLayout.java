package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.TextureFormat;

/**
 * The disposition of a pass a Vulkan pipeline is made for (RENDER_VULKAN.md section 6, RENDER_API.md section 2.6): the formats
 * of its colour attachments, in order, the format of its depth attachment, and the number of samples. Formats of the API: the
 * device turns them into VkFormats (DEPTH24 may be D32_SFLOAT, decision V8). Pure.
 * @param colors the formats of the colour attachments, in order (none for a depth-only pass)
 * @param depth the format of the depth attachment, null when there is none
 * @param samples the samples of the attachments
 */
record PassLayout(List<TextureFormat> colors, TextureFormat depth, int samples) {
	/** Most colour attachments of a pass (RENDER_API.md section 2.8). */
	static final int MAX_COLORS = 8;

	PassLayout {
		colors = List.copyOf(colors);
		if (colors.size() > PassLayout.MAX_COLORS) {
			throw new IllegalArgumentException("a pass has at most " + PassLayout.MAX_COLORS + " colour attachments, got " + colors.size());
		}
		for (final TextureFormat color : colors) {
			if (color.isDepth()) {
				throw new IllegalArgumentException("colour attachment of a depth format " + color);
			}
		}
		if (depth != null && !depth.isDepth()) {
			throw new IllegalArgumentException("depth attachment of a colour format " + depth);
		}
		if (colors.isEmpty() && depth == null) {
			throw new IllegalArgumentException("a pass without any attachment");
		}
		if (samples < 1 || Integer.bitCount(samples) != 1) {
			throw new IllegalArgumentException("samples must be a power of two, got " + samples);
		}
	}

	/**
	 * The disposition of a pass of the API: the formats and samples of the textures of its views.
	 * @param desc the pass
	 * @return its disposition
	 */
	static PassLayout of(final RenderPassDesc desc) {
		final List<TextureFormat> colors = new ArrayList<>();
		int samples = 0;
		for (final ColorAttachment color : desc.colors()) {
			colors.add(color.view().texture().desc().format());
			samples = color.view().texture().desc().samples();
		}
		TextureFormat depth = null;
		if (desc.depth() != null) {
			depth = desc.depth().view().texture().desc().format();
			samples = desc.depth().view().texture().desc().samples();
		}
		return new PassLayout(colors, depth, samples);
	}

	/**
	 * Refuse a disposition the device cannot draw into: a colour format that is not a target, a depth format that is not, a
	 * sample count it does not have.
	 * @param caps the capabilities of the device
	 * @throws IllegalArgumentException when it cannot
	 */
	void check(final DeviceCapabilities caps) {
		Objects.requireNonNull(caps, "caps");
		for (final TextureFormat color : this.colors) {
			if (!caps.colorTargetFormats().contains(color)) {
				throw new IllegalArgumentException("pass layout " + this + ": " + color + " is not a colour target of this device");
			}
		}
		if (this.depth != null && !caps.depthFormats().contains(this.depth)) {
			throw new IllegalArgumentException("pass layout " + this + ": " + this.depth + " is not a depth format of this device");
		}
		if (!caps.supportsSamples(this.samples)) {
			throw new IllegalArgumentException("pass layout " + this + ": " + this.samples + " samples, this device has " + caps.sampleCounts());
		}
	}

	/**
	 * Refuse what {@link #check(DeviceCapabilities)} does, and a blending pipeline into a colour format the device cannot blend into.
	 * @param caps the capabilities of the device
	 * @param blend the blending of the pipeline
	 * @param label what is checked, for the message
	 * @throws IllegalArgumentException when the disposition cannot be drawn into
	 * @throws org.atriasoft.gale.render.RenderException when the blending cannot go into a colour attachment
	 */
	void check(final DeviceCapabilities caps, final BlendState blend, final String label) {
		this.check(caps);
		RenderRules.checkBlendTarget(caps, blend, this.colors, label + " [" + this + "]");
	}

	@Override
	public String toString() {
		final StringBuilder out = new StringBuilder();
		for (final TextureFormat color : this.colors) {
			if (!out.isEmpty()) {
				out.append('+');
			}
			out.append(color);
		}
		if (this.depth != null) {
			if (!out.isEmpty()) {
				out.append('+');
			}
			out.append(this.depth);
		}
		return out.append(" x").append(this.samples).toString();
	}
}
