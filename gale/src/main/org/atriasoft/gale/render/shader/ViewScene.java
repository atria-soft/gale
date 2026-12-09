package org.atriasoft.gale.render.shader;

import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;

/**
 * Set 0 of the 3D modules as the Java side knows it: the same declaration as {@code gale:view_scene.glsl}
 * ({@code resources/gale/data/view_scene.glsl}). The build refuses a program whose set 0 differs from it
 * ({@link ShaderRules}); a test compares the reflection of a shader that includes the file with it.
 */
public final class ViewScene {
	/** Number of shadow maps of the set (3 casters of 4 cascades). */
	public static final int SHADOW_MAPS = 12;
	/** Number of cascade splits. */
	public static final int CASCADES = 4;

	private ViewScene() {
	}

	/**
	 * The View block (std140, 972 bytes).
	 * @return its layout
	 */
	public static BlockLayout view() {
		return BlockLayout.builder("View").add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4)
				.addArray("in_lightSpaceMatrix", UniformType.MAT4, SHADOW_MAPS).addArray("in_cascadeSplits", UniformType.FLOAT, CASCADES)
				.add("in_shadowCasterCount", UniformType.INT).add("in_cascadeCount", UniformType.INT)
				.add("in_pcfHalfKernel", UniformType.INT).build();
	}

	/**
	 * The set 0 layout: the View ring block at binding 0 and the shadow maps at binding 1.
	 * @return the layout
	 */
	public static SetLayout set0() {
		return new SetLayout(0,
				List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, view(), GlSlots.block(0, 0)),
						BindingLayout.textures(1, "in_shadowMap", SHADOW_MAPS, TextureKind.TEXTURE_2D, true,
								GlSlots.texture(0, 1, SHADOW_MAPS))));
	}
}
