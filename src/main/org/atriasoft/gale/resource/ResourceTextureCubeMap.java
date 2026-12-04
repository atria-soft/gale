package org.atriasoft.gale.resource;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.EnumSet;

import javax.imageio.ImageIO;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cube map texture resource.
 * <p>
 * Loads 6 face images (right, left, top, bottom, front, back) and sends them to one
 * {@link TextureKind#CUBE} texture of the render device (RGBA8, the layers in the order +X, -X, +Y, -Y, +Z, -Z, linear
 * and clamped to the edge). Follows the same lifecycle pattern as {@link ResourceTexture2}.
 */
public class ResourceTextureCubeMap extends Resource {
	private static final Logger LOGGER = LoggerFactory.getLogger(ResourceTextureCubeMap.class);

	/**
	 * Create a cubemap texture from 6 face image URIs.
	 * @param right  +X face
	 * @param left   -X face
	 * @param top    +Y face
	 * @param bottom -Y face
	 * @param front  +Z face
	 * @param back   -Z face
	 * @return The cubemap resource
	 */
	public static ResourceTextureCubeMap create(
			final Uri right,
			final Uri left,
			final Uri top,
			final Uri bottom,
			final Uri front,
			final Uri back) {
		final String key = "cubemap[RGBA]:" + right + "," + left + "," + top + "," + bottom + "," + front + "," + back;
		final ResourceTextureCubeMap existing = keepExisting(key, ResourceTextureCubeMap.class);
		if (existing != null) {
			return existing;
		}
		LOGGER.debug("CREATE: CubeMap: {}", key);
		return new ResourceTextureCubeMap(key, right, left, top, bottom, front, back);
	}

	private final Uri[] faceUris = new Uri[6];
	private final BufferedImage[] faceImages = new BufferedImage[6];
	private int texId = -1;
	private boolean loaded = false;
	/** The cube of the device, null until the faces were sent (or after the context was lost). */
	private volatile GpuTexture texture = null;
	/** The device that made {@link #texture}, the one it goes back to. */
	private RenderDevice textureDevice = null;

	private ResourceTextureCubeMap(
			final String name,
			final Uri right,
			final Uri left,
			final Uri top,
			final Uri bottom,
			final Uri front,
			final Uri back) {
		super(name);
		this.faceUris[0] = right;
		this.faceUris[1] = left;
		this.faceUris[2] = top;
		this.faceUris[3] = bottom;
		this.faceUris[4] = front;
		this.faceUris[5] = back;
		try {
			load();
		} catch (final RuntimeException | Error ex) {
			abandonConstruction();
			throw ex;
		}
	}

	private void load() {
		// Load images from disk immediately (they will be uploaded to GPU in updateContext)
		for (int i = 0; i < 6; i++) {
			try (final InputStream in = Uri.getStream(this.faceUris[i])) {
				if (in == null) {
					LOGGER.error("Cannot find the cubemap face: {}", this.faceUris[i]);
					continue;
				}
				this.faceImages[i] = ImageIO.read(in);
				if (this.faceImages[i] == null) {
					LOGGER.error("Failed to decode cubemap face image: {}", this.faceUris[i]);
				}
			} catch (final IOException ex) {
				LOGGER.error("Failed to load cubemap face: {}", this.faceUris[i], ex);
			}
		}
		// Sent at once on the render thread of a facade that runs (OpenGL, null), else at the next update of the manager: where
		// the facade cannot run (Vulkan) it is never asked, the cube is made through the render device there
		boolean sent = false;
		if (FacadeMode.isUsable() && OpenGL.hasContext()) {
			try {
				sent = updateContext();
			} catch (final RuntimeException ex) {
				// left queued: the next update of the manager sends it again (which logs a second failure and stops there)
				LOGGER.error("Cannot send the cube map '{}' to the graphic card, it is sent again at the next update", getName(), ex);
				sent = false;
			}
		}
		if (!sent) {
			Resource.getManager().update(this);
		}
	}

	/**
	 * Bind this cubemap texture to the given texture unit for rendering.
	 * @param textureUnit Texture unit index (0, 1, 2, ...)
	 */
	public void bindForRendering(final int textureUnit) {
		if (!this.loaded) {
			LOGGER.warn("CubeMap: bindForRendering called but not loaded: [{}]", getId());
			return;
		}
		OpenGL.activeTexture(textureUnit);
		OpenGL.bindTextureCubeMap(this.texId);
	}

	/**
	 * Unbind the cubemap texture.
	 */
	public void unBindForRendering() {
		// Nothing specific needed
	}

	/**
	 * Get the OpenGL texture ID.
	 * @return OpenGL texture name, -1 until the faces were sent
	 * @deprecated the cube is an object of the render API ({@link #getTexture()}); code that still needs its OpenGL name
	 *             takes it from {@code GlInterop.glName(GpuTexture)}, which goes with the facade at the end of R4.
	 */
	@Deprecated
	public int getRendererId() {
		return this.texId;
	}

	/**
	 * The cube texture of the render device.
	 * @return the texture, null until the faces were sent (or after the context was lost, until they are sent again)
	 */
	public GpuTexture getTexture() {
		return this.texture;
	}

	/**
	 * Send the faces to a cube of the device, made again each time (the size of the first face that loaded). Without a
	 * device the faces wait for one. On OpenGL the state the facade's upload used to leave stays: unit 0 active, the cube
	 * bound on it.
	 * @return false when there is no device yet: sent at a later update
	 */
	@Override
	public synchronized boolean updateContext() {
		if (isReleased()) {
			return true;
		}
		final RenderDevice device = DeviceObjects.device();
		if (device == null) {
			LOGGER.trace("CubeMap [{}] waits for a render device", getId());
			return false;
		}
		LOGGER.trace("CubeMap updateContext [START]");
		removeContext();
		int size = -1;
		for (final BufferedImage face : this.faceImages) {
			if (face != null) {
				size = face.getWidth();
				break;
			}
		}
		if (size <= 0) {
			LOGGER.error("CubeMap '{}': no face could be loaded, nothing to send", getName());
			return true;
		}
		final GpuTexture made = device.createTexture(new TextureDesc(getName(), TextureKind.CUBE, TextureFormat.RGBA8, size, size, 6, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
		this.texture = made;
		this.textureDevice = device;
		this.texId = DeviceObjects.glName(device, made, SamplerDesc.LINEAR_CLAMP);
		for (int i = 0; i < 6; i++) {
			final BufferedImage img = this.faceImages[i];
			if (img == null) {
				LOGGER.error("CubeMap face {} is null, skipping", i);
				continue;
			}
			if (img.getWidth() != size || img.getHeight() != size) {
				LOGGER.error("CubeMap face {} is {}x{}, not {}x{} as the others: skipping", i, img.getWidth(), img.getHeight(), size, size);
				continue;
			}
			DeviceObjects.upload(device, made, new TextureRegion(0, 0, size, size, 0, i),
					MemorySegment.ofArray(ResourceTexture2.extractRawBytesRGBA(img)));
		}
		if (DeviceObjects.isGl(device)) {
			OpenGL.forceActiveTexture(0);
			OpenGL.bindTextureCubeMap(this.texId);
		}
		this.loaded = true;
		LOGGER.debug("CubeMap loaded: texId={}", this.texId);
		return true;
	}

	/** Give the cube back to its device (destroyed once the frames in flight are over). */
	@Override
	public synchronized void removeContext() {
		if (this.texture != null) {
			LOGGER.debug("CubeMap: Rm [{}] texId={}", getId(), this.texId);
			DeviceObjects.destroy(this.textureDevice, this.texture);
		}
		forgetTexture();
	}

	/** The context is lost: its device abandoned the cube, nothing to give back. */
	@Override
	public synchronized void removeContextToLate() {
		forgetTexture();
	}

	private void forgetTexture() {
		this.texture = null;
		this.textureDevice = null;
		this.loaded = false;
		this.texId = -1;
	}

	/**
	 * Delete the texture of the graphic card; once released, the face images are
	 * dropped too (Java heap).
	 */
	@Override
	public synchronized void cleanUp() {
		removeContext();
		if (isReleased()) {
			Arrays.fill(this.faceImages, null);
		}
	}
}
