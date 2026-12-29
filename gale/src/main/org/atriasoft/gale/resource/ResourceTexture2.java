/** @file
 * @author Edouard DUPIN
 * @copyright 2011, Edouard DUPIN, all right reserved
 * @license MPL v2.0 (see license file)
 */
package org.atriasoft.gale.resource;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.EnumSet;

import org.atriasoft.etk.Tools;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.TextureFilter;
import org.atriasoft.gale.render.BorderColor;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Wrap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A 2D texture made from an image: an RGBA8 {@link GpuTexture} of the render device of the context (an image without alpha
 * is widened, alpha 1), sent at the next update after {@link #flush()} and given back through the deferred destruction of
 * the device. Its callers draw through the render API with {@link #getTexture()} and {@link #samplerDesc()}.
 */
public class ResourceTexture2 extends Resource {
	static final Logger LOGGER = LoggerFactory.getLogger(ResourceTexture2.class);

	public static ResourceTexture2 create() {
		LOGGER.trace("KEEP: Resource Texture Dynamic: ");
		return new ResourceTexture2();
	}

	/**
	 * Get the texture named after {@code uri}, shared (kept) if it exists already.
	 * @param uri Name of the texture.
	 * @return the texture; give it back with {@link #release()}.
	 */
	public static ResourceTexture2 create(final Uri uri) {
		LOGGER.trace("KEEP: Resource Texture: {}", uri);
		final ResourceTexture2 existing = keepExisting(uri.toString(), ResourceTexture2.class);
		if (existing != null) {
			return existing;
		}
		LOGGER.trace("CREATE: new Texture: {}", uri);
		return new ResourceTexture2(uri);
	}

	/**
	 * Get the texture named {@code uri}, shared (kept) if it exists already.
	 * @param uri Name of the texture.
	 * @return the texture; give it back with {@link #release()}.
	 */
	public static ResourceTexture2 createNamed(final String uri) {
		LOGGER.trace("KEEP: Resource Texture Named: {}", uri);
		final ResourceTexture2 existing = keepExisting(uri, ResourceTexture2.class);
		if (existing != null) {
			return existing;
		}
		LOGGER.debug("CREATE: new Texture Named: {}", uri);
		return new ResourceTexture2(uri);
	}

	/**
	 * Extract raw byte array (RGBA or RGB) from a BufferedImage for OpenGL upload.
	 */
	static byte[] extractRawBytes(final BufferedImage image) {
		final int width = image.getWidth();
		final int height = image.getHeight();
		final boolean hasAlpha = image.getColorModel().hasAlpha();
		final int channels = hasAlpha ? 4 : 3;
		final byte[] raw = new byte[width * height * channels];
		for (int yyy = 0; yyy < height; yyy++) {
			for (int xxx = 0; xxx < width; xxx++) {
				final int argb = image.getRGB(xxx, yyy);
				final int offset = (yyy * width + xxx) * channels;
				raw[offset] = (byte) ((argb >> 16) & 0xFF);
				raw[offset + 1] = (byte) ((argb >> 8) & 0xFF);
				raw[offset + 2] = (byte) (argb & 0xFF);
				if (hasAlpha) {
					raw[offset + 3] = (byte) ((argb >> 24) & 0xFF);
				}
			}
		}
		return raw;
	}

	/**
	 * Extract raw RGBA bytes from a BufferedImage, always producing 4 channels
	 * regardless of the source image format.
	 * <p>
	 * Useful when all textures in a group must share the same OpenGL format
	 * (e.g. cubemap faces). Images without alpha get alpha=255.
	 * <p>
	 * The images the libraries make and read (ARGB and RGB integers, the bytes of a PNG or a JPEG) are read by rows, some
	 * thirty times faster than one {@code getRGB} per pixel; any other type goes through it.
	 */
	static byte[] extractRawBytesRGBA(final BufferedImage image) {
		final int width = image.getWidth();
		final int height = image.getHeight();
		final byte[] raw = new byte[width * height * 4];
		final Raster raster = image.getRaster();
		switch (image.getType()) {
			case BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB -> {
				final int opaque = image.getType() == BufferedImage.TYPE_INT_RGB ? 0xFF000000 : 0;
				final int[] row = new int[width];
				// big-endian: the bytes of an int 0xRRGGBBAA are written in this order
				final IntBuffer out = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN).asIntBuffer();
				for (int yyy = 0; yyy < height; yyy++) {
					raster.getDataElements(0, yyy, width, 1, row);
					for (int xxx = 0; xxx < width; xxx++) {
						row[xxx] = Integer.rotateLeft(row[xxx] | opaque, 8);
					}
					out.put(row);
				}
			}
			case BufferedImage.TYPE_4BYTE_ABGR -> {
				final byte[] row = new byte[width * 4];
				for (int yyy = 0; yyy < height; yyy++) {
					// the elements of a pixel come in the order of the bands: red, green, blue, alpha
					raster.getDataElements(0, yyy, width, 1, row);
					System.arraycopy(row, 0, raw, yyy * width * 4, row.length);
				}
			}
			case BufferedImage.TYPE_3BYTE_BGR -> {
				final byte[] row = new byte[width * 3];
				for (int yyy = 0; yyy < height; yyy++) {
					raster.getDataElements(0, yyy, width, 1, row);
					int offset = yyy * width * 4;
					for (int xxx = 0; xxx < row.length; xxx += 3) {
						raw[offset++] = row[xxx];
						raw[offset++] = row[xxx + 1];
						raw[offset++] = row[xxx + 2];
						raw[offset++] = (byte) 0xFF;
					}
				}
			}
			default -> {
				for (int yyy = 0; yyy < height; yyy++) {
					for (int xxx = 0; xxx < width; xxx++) {
						final int argb = image.getRGB(xxx, yyy);
						final int offset = (yyy * width + xxx) * 4;
						raw[offset] = (byte) ((argb >> 16) & 0xFF);
						raw[offset + 1] = (byte) ((argb >> 8) & 0xFF);
						raw[offset + 2] = (byte) (argb & 0xFF);
						raw[offset + 3] = (byte) ((argb >> 24) & 0xFF);
					}
				}
			}
		}
		return raw;
	}

	/**
	 * Resize a BufferedImage, preserving existing pixel data.
	 * <p>
	 * WARNING: Do NOT replace with Graphics2D.drawImage() — it applies alpha
	 * compositing which destroys RGB channel data when Alpha is 0. The font
	 * atlas stores independent data per ARGB channel (one font mode per channel),
	 * so raw pixel copy is required to preserve all channels correctly.
	 */
	protected static BufferedImage resizeImage(final BufferedImage source, final int newWidth, final int newHeight) {
		final BufferedImage resized = new BufferedImage(newWidth, newHeight, source.getType());
		final int copyW = Math.min(source.getWidth(), newWidth);
		final int copyH = Math.min(source.getHeight(), newHeight);
		switch (source.getType()) {
			// both images hold their pixels the same way: the elements are copied as they are, no colour is computed
			case BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_4BYTE_ABGR, BufferedImage.TYPE_3BYTE_BGR ->
				resized.getRaster().setDataElements(0, 0, source.getRaster().createChild(0, 0, copyW, copyH, 0, 0, null));
			default -> {
				for (int y = 0; y < copyH; y++) {
					for (int x = 0; x < copyW; x++) {
						resized.setRGB(x, y, source.getRGB(x, y));
					}
				}
			}
		}
		return resized;
	}

	// openGl Context properties :
	protected BufferedImage data = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
	// Filter apply at the image when rendering it
	protected TextureFilter filter = TextureFilter.LINEAR;
	// the image was sent to the texture of the device
	protected boolean loaded = false;
	// ! some image are not square == > we need to sqared it to prevent some openGl
	// api error the the displayable size is not all the time 0.0 . 1.0
	protected Vector2i realImageSize = new Vector2i(1, 1);

	// repeat mode of the image (repeat the image if out of range [0..1])
	protected boolean repeat = false;

	/** The texture of the device, null until the first update (or after the context was lost). */
	private volatile GpuTexture texture = null;
	/** The device that made {@link #texture}, the one it goes back to. */
	private RenderDevice textureDevice = null;

	public ResourceTexture2() {}

	public ResourceTexture2(final String filename) {
		super(filename);
	}

	public ResourceTexture2(final Uri filename) {
		super(filename);
	}

	/**
	 * Delete the texture of the graphic card; once released, the image is dropped
	 * too (Java heap).
	 */
	@Override
	public synchronized void cleanUp() {
		removeContext();
		if (isReleased()) {
			this.data = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
		}
	}

	// Flush the data to send it at the openGl system
	public synchronized void flush() {
		// request to the manager to be call at the next update ...
		LOGGER.trace("Request UPDATE of Element");
		Resource.getManager().update(this);
	}

	// Get the reference on this image to draw something on it ...
	public BufferedImage get() {
		return this.data;
	}

	public Vector2i getOpenGlSize() {
		return new Vector2i(this.data.getWidth(), this.data.getHeight());
	}

	/**
	 * The texture of the render device that holds the image.
	 * @return the texture, null until the image was sent (or after the context was lost, until it is sent again)
	 */
	public GpuTexture getTexture() {
		return this.texture;
	}

	public Vector2i getUsableSize() {
		return this.realImageSize;
	}

	/** Give the texture back to its device (destroyed once the frames in flight are over). */
	@Override
	public synchronized void removeContext() {
		if (this.texture != null) {
			LOGGER.debug("TEXTURE: Rm [{}]", getId());
			DeviceObjects.destroy(this.textureDevice, this.texture);
		}
		forgetTexture();
	}

	/** The context is lost: its device abandoned the texture, nothing to give back. */
	@Override
	public synchronized void removeContextToLate() {
		forgetTexture();
	}

	private void forgetTexture() {
		this.texture = null;
		this.textureDevice = null;
		this.loaded = false;
	}

	/**
	 * How the texture is sampled: {@link #setFilterMode} and {@link #setRepeat}, no mipmaps. A set of the render API that binds this
	 * texture takes its sampler from {@code device.sampler(samplerDesc())}.
	 * @return the description (a new value each call; the device caches the samplers by description)
	 */
	public SamplerDesc samplerDesc() {
		final Filter filter = this.filter == TextureFilter.LINEAR ? Filter.LINEAR : Filter.NEAREST;
		final Wrap wrap = this.repeat ? Wrap.REPEAT : Wrap.CLAMP_TO_EDGE;
		return new SamplerDesc(filter, filter, MipFilter.NONE, wrap, wrap, wrap, BorderColor.TRANSPARENT_BLACK, null, 1f);
	}

	/**
	 * Set the image in the texture system
	 * @param image Image to set.
	 */
	public synchronized void set(final BufferedImage image) {
		LOGGER.trace("Set a new image in a texture:    size={}x{}", image.getWidth(), image.getHeight());
		this.data = image;
		this.realImageSize = new Vector2i(this.data.getWidth(), this.data.getHeight());
		flush();
	}

	/**
	 * Set the Filter mode to apply at the image when display with a scale
	 *        (not 1:1 ratio)
	 * @param filter Value of the new filter mode
	 */
	public void setFilterMode(final TextureFilter filter) {
		this.filter = filter;
	}

	// You must set the size here, because it will be set in multiple of pow(2)
	public synchronized void setImageSize(final Vector2i requestedSize) {
		final Vector2i newSize = new Vector2i(Tools.nextP2(requestedSize.x()), Tools.nextP2(requestedSize.y()));
		if (this.data.getWidth() != newSize.x() || this.data.getHeight() != newSize.y()) {
			this.data = resizeImage(this.data, newSize.x(), newSize.y());
		}
	}

	/**
	 * Set the repeat mode of the images if UV range is out of [0..1]
	 * @param value Value of the new repeat mode
	 */
	public void setRepeat(final boolean value) {
		this.repeat = value;
	}

	/**
	 * Send the image to the texture of the device, made (again) when there is none, when its size changed or when the
	 * device changed; the filter and the repeat mode are taken when it is made. Without a device the image waits for one.
	 * @return false when there is no device yet: sent at a later update
	 */
	@Override
	public synchronized boolean updateContext() {
		if (isReleased()) {
			return true;
		}
		final RenderDevice device = DeviceObjects.device();
		if (device == null) {
			LOGGER.trace("TEXTURE: [{}] waits for a render device", getId());
			return false;
		}
		final int width = this.data.getWidth();
		final int height = this.data.getHeight();
		final GpuTexture current = this.texture;
		if (current != null && (this.textureDevice != device || current.isDestroyed() || current.desc().width() != width
				|| current.desc().height() != height)) {
			removeContext();
		}
		if (this.texture == null) {
			final GpuTexture made = device.createTexture(new TextureDesc(getName(), TextureKind.TEXTURE_2D, TextureFormat.RGBA8, width,
					height, 1, 1, 1, EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
			this.texture = made;
			this.textureDevice = device;
			LOGGER.trace("TEXTURE: add [{}]={}x{}", getId(), width, height);
		} else {
			LOGGER.trace("TEXTURE: update [{}]={}x{}", getId(), width, height);
		}
		DeviceObjects.upload(device, this.texture, new TextureRegion(0, 0, width, height, 0, 0),
				MemorySegment.ofArray(extractRawBytesRGBA(this.data)));
		this.loaded = true;
		return true;
	}

}
