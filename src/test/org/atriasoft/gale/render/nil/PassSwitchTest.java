package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** A pass switches programs: what the new layout disturbs is bound again, the draw reports what is missing. */
class PassSwitchTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	/** A second program, like ewol next to a 3D program: set 0 as the fixture's, another set 1, no set 2, other push constants. */
	private final BlockLayout pushB = BlockLayout.builder("PushB").add("in_color", UniformType.VEC4).build();
	private final SetLayout set1B = new SetLayout(1,
			List.of(BindingLayout.textures(0, "in_textureB", 1, TextureKind.TEXTURE_2D, false, 16)));
	private final ShaderProgram programB = this.device.createProgram("B", new ProgramReflection(ShaderDialect.NATIVE,
			List.of(new VertexInput("in_position", 0, UniformType.VEC3)), List.of(TestLayouts.set0(), this.set1B), this.pushB));
	private final Pipeline pipelineB = this.device.pipeline(new PipelineState(this.programB, VertexLayout.SEPARATE_STREAMS,
			Topology.TRIANGLES, RasterState.DEFAULT, DepthState.LESS_WRITE, BlendState.ALPHA), "B");

	private ResourceSet materialB() {
		return this.device.createResourceSet(this.set1B, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), this.device.sampler(SamplerDesc.LINEAR_CLAMP))));
	}

	@Test
	void aPassSwitchesProgramsAndBindsAgainWhatTheNewLayoutDisturbed() {
		final ResourceSet materialB = this.materialB();
		final UniformData colorB = UniformData.forPushConstants(this.pushB);
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			pass.draw(3, 0);
			assertDoesNotThrow(() -> pass.setPipeline(this.pipelineB), "a pass switches programs");
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "set 1 of program A is not the set 1 of B");
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(1, this.fx.set1), "binding A's set while B is current");
			pass.bindSet(1, materialB);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "the push constants of A do not fit B");
			assertThrows(IllegalArgumentException.class, () -> pass.pushConstants(this.fx.push), "A's push constants while B is current");
			pass.pushConstants(colorB);
			assertDoesNotThrow(() -> pass.draw(3, 0), "set 0 is the same layout: it stayed bound");
			pass.setPipeline(this.fx.pipeline);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "B's set 1 is disturbed by A");
			pass.bindSet(1, this.fx.set1);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "B's push constants are disturbed by A");
			pass.pushConstants(this.fx.push);
			assertDoesNotThrow(() -> pass.draw(3, 0), "sets 0 and 2 never left");
		}
	}

	@Test
	void aDrawBlockOfAnotherLayoutIsDroppedByTheNextPipeline() {
		final BlockLayout other = BlockLayout.builder("Draw").add("x", UniformType.FLOAT).build();
		final SetLayout set2 = new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, other, 16)));
		final ShaderProgram program = this.device.createProgram("C", new ProgramReflection(ShaderDialect.NATIVE,
				List.of(new VertexInput("in_position", 0, UniformType.VEC3)), List.of(TestLayouts.set0(), TestLayouts.set1(), set2),
				TestLayouts.push()));
		final Pipeline pipelineC = this.device.pipeline(new PipelineState(program, VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES,
				RasterState.DEFAULT, DepthState.LESS_WRITE, BlendState.ALPHA), "C");
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			assertDoesNotThrow(() -> pass.setPipeline(pipelineC));
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "the Draw block of A is not C's");
			pass.setDrawUniforms(UniformData.forBlock(2, 0, other));
			assertDoesNotThrow(() -> pass.draw(3, 0));
		}
	}
}
