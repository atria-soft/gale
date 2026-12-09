package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Textures of a pass, made again at a new size; {@link #generation()} tells the sets that sample them to be remade.
 * Single-sample textures are SAMPLED, TRANSFER_SRC and TRANSFER_DST too; multisample ones are attachments only.
 * Render thread only.
 */
public final class RenderTarget {
	private final RenderDevice device;
	private final RenderTargetDesc desc;
	private final List<GpuTexture> colors = new ArrayList<>();
	private GpuTexture depth;
	private int width;
	private int height;
	private int generation;

	private RenderTarget(final RenderDevice device, final RenderTargetDesc desc) {
		this.device = device;
		this.desc = desc;
		this.width = desc.width();
		this.height = desc.height();
	}

	/**
	 * Make a target and its textures.
	 * @param device the device
	 * @param desc what to make
	 * @return the target, generation 1
	 */
	public static RenderTarget create(final RenderDevice device, final RenderTargetDesc desc) {
		final RenderTarget target = new RenderTarget(device, desc);
		target.build();
		return target;
	}

	private void build() {
		final boolean sampled = this.desc.samples() == 1;
		for (int i = 0; i < this.desc.colorFormats().size(); i++) {
			final Set<TextureUsage> usage = EnumSet.of(TextureUsage.COLOR_TARGET);
			if (sampled) {
				usage.addAll(EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST));
			}
			this.colors.add(this.device.createTexture(new TextureDesc(this.desc.label() + ".color" + i,
					TextureKind.TEXTURE_2D, this.desc.colorFormats().get(i), this.width, this.height, 1, 1,
					this.desc.samples(), usage)));
		}
		if (this.desc.depthFormat() != null) {
			final Set<TextureUsage> usage = EnumSet.of(TextureUsage.DEPTH_TARGET);
			if (sampled) {
				usage.addAll(EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST));
			}
			this.depth = this.device.createTexture(new TextureDesc(this.desc.label() + ".depth", TextureKind.TEXTURE_2D,
					this.desc.depthFormat(), this.width, this.height, 1, 1, this.desc.samples(), usage));
		}
		this.generation++;
	}

	/**
	 * Make the textures again when the size changed; the old ones go through destroyLater.
	 * @param newWidth wanted width
	 * @param newHeight wanted height
	 * @return true when the textures were remade (generation() changed); false when nothing changed, or when a side is
	 *         0 or less (a minimized window): the target keeps its size and stays usable
	 */
	public boolean ensureSize(final int newWidth, final int newHeight) {
		if (newWidth <= 0 || newHeight <= 0) {
			return false;
		}
		if (newWidth == this.width && newHeight == this.height) {
			return false;
		}
		destroy();
		this.width = newWidth;
		this.height = newHeight;
		build();
		return true;
	}

	/** Send the textures to destroyLater; the target is unusable afterwards. */
	public void destroy() {
		for (final GpuTexture texture : this.colors) {
			this.device.destroyLater(texture);
		}
		this.colors.clear();
		if (this.depth != null) {
			this.device.destroyLater(this.depth);
			this.depth = null;
		}
	}

	/**
	 * A colour texture.
	 * @param index index in the description's colour formats
	 * @return the texture
	 */
	public GpuTexture color(final int index) {
		return this.colors.get(index);
	}

	/**
	 * The depth texture.
	 * @return the texture, null when the target has none
	 */
	public GpuTexture depth() {
		return this.depth;
	}

	/**
	 * Current width.
	 * @return pixels
	 */
	public int width() {
		return this.width;
	}

	/**
	 * Current height.
	 * @return pixels
	 */
	public int height() {
		return this.height;
	}

	/**
	 * Counter of the builds: starts at 1, grows each time the textures are remade.
	 * @return the generation
	 */
	public int generation() {
		return this.generation;
	}
}
