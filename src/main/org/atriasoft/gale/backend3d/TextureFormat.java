package org.atriasoft.gale.backend3d;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

/**
 * The storage format of a texture or of a renderbuffer: the internal format, and the layout of the pixels given
 * when data is uploaded with it.
 */
public enum TextureFormat {
	/** 8 bits per channel, red green blue alpha. */
	RGBA8(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE),
	/** 8 bits per channel, red green blue. */
	RGB8(GL11.GL_RGB8, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE),
	/** One 8 bits channel. */
	R8(GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE),
	/** One 32 bits floating point channel (height fields). */
	R32F(GL30.GL_R32F, GL11.GL_RED, GL11.GL_FLOAT),
	/** 24 bits depth. */
	DEPTH24(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT),
	/** 32 bits floating point depth. */
	DEPTH32F(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);

	private final int internalFormat;
	private final int pixelFormat;
	private final int pixelType;

	TextureFormat(final int internalFormat, final int pixelFormat, final int pixelType) {
		this.internalFormat = internalFormat;
		this.pixelFormat = pixelFormat;
		this.pixelType = pixelType;
	}

	int internalFormat() {
		return this.internalFormat;
	}

	int pixelFormat() {
		return this.pixelFormat;
	}

	int pixelType() {
		return this.pixelType;
	}

	/** @return whether this is a depth format */
	public boolean isDepth() {
		return this.pixelFormat == GL11.GL_DEPTH_COMPONENT;
	}
}
