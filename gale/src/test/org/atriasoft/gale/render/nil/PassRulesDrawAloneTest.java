package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** What every backend refuses the same way: a Draw block given alone for a set 2 that holds more than it. */
class PassRulesDrawAloneTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	/** A program whose set 2 holds the Draw block and a texture: the Draw block shortcut cannot serve it. */
	private Pipeline wideSet2() {
		final SetLayout set2 = new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, TestLayouts.draw(), 16),
				BindingLayout.textures(1, "in_extra", 1, TextureKind.TEXTURE_2D, false, 16)));
		final ShaderProgram program = this.device.createProgram("wide", new ProgramReflection(ShaderDialect.NATIVE,
				List.of(), List.of(set2), null));
		return this.device.pipeline(new PipelineState(program, VertexLayout.NONE, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.OPAQUE), "wide");
	}

	@Test
	void theDrawBlockAloneIsRefusedWhenSet2HoldsMore() {
		final Pipeline pipeline = wideSet2();
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			pass.setPipeline(pipeline);
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> pass.setDrawUniforms(this.fx.drawBlock),
					"the pipeline is known: refused at once");
			assertTrue(refused.getMessage().contains("holds more than its Draw block"), refused.getMessage());
		}
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			pass.setDrawUniforms(this.fx.drawBlock);
			pass.setPipeline(pipeline);
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> pass.draw(3, 0),
					"the pipeline came after the block: refused at the draw");
			assertTrue(refused.getMessage().contains("holds more than its Draw block"), refused.getMessage());
		}
	}

	@Test
	void theDrawBlockAloneStillServesASet2ThatHoldsOnlyIt() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			pass.setDrawUniforms(this.fx.drawBlock);
			assertDoesNotThrow(() -> pass.draw(3, 0));
		}
	}
}
