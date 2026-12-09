package org.atriasoft.gale.render;

/** NATIVE: GLSL 450 with sets (build outputs). LEGACY: GLSL 400 loose uniforms, GL only (§5.4 of RENDER_API.md). */
public enum ShaderDialect {
	/** GLSL 450 with sets and push constants. */
	NATIVE,
	/** Loose uniforms, GL only. */
	LEGACY
}
