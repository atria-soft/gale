package org.atriasoft.gale.render.gl;

/** What gale knows of a capability: the value applied in OpenGL ({@code current}) and the value asked for ({@code mustBeSet}). */
final class GlStateFlag {
	boolean current = false;
	boolean mustBeSet = false;
}
