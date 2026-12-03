package org.atriasoft.gale.render;

/**
 * The graphic API a render backend draws with, hence the surface its window must open (RENDER_API.md section 6).
 */
public enum RenderApi {
	/** OpenGL 4.5 ({@code render.gl}): the window gives a context, current on its render thread. */
	OPENGL,
	/** Vulkan (lot R6): the window gives a surface made from the instance. */
	VULKAN,
	/** No graphic API ({@code render.nil}): nothing is shown, a headless window is enough. */
	NONE
}
