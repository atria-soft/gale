package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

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
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** The values of a block or of the push constants are the ones of the draw, not the ones of the bind. */
class UniformAtDrawTest {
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

	@Test
	void aBlockChangedAfterItsBindIsDrawnWithItsNewValues() {
		final UniformRef cascades = TestLayouts.program().uniform("in_cascadeCount");
		final UniformRef lights = TestLayouts.program().uniform("in_lightCount");
		final UniformRef matrix = TestLayouts.program().uniform("in_matrixTransformation");
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			final NullFrame nullFrame = (NullFrame) frame;
			this.fx.view.set(cascades, 1);
			this.fx.bindAll(pass);
			this.fx.view.set(cascades, 4);
			this.fx.drawBlock.set(lights, 2);
			this.fx.push.set(matrix, new float[] { 2f, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 });
			pass.draw(3, 0);
			assertEquals(4, nullFrame.lastSlice(0).memory().get(ValueLayout.JAVA_INT_UNALIGNED, cascades.offset()), "the View of the draw");
			assertEquals(2, nullFrame.lastSlice(2).memory().get(ValueLayout.JAVA_INT_UNALIGNED, lights.offset()), "the Draw block of the draw");
			assertEquals(2f, ByteBuffer.wrap(nullFrame.lastPush()).order(ByteOrder.nativeOrder()).getFloat(0));
			assertEquals(1, nullFrame.pushSends());
			this.fx.view.set(cascades, 9);
			this.fx.drawBlock.set(lights, 5);
			this.fx.push.set(matrix, new float[] { 3f, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 });
			pass.draw(3, 0);
			assertEquals(9, nullFrame.lastSlice(0).memory().get(ValueLayout.JAVA_INT_UNALIGNED, cascades.offset()), "bound once, changed, drawn again");
			assertEquals(5, nullFrame.lastSlice(2).memory().get(ValueLayout.JAVA_INT_UNALIGNED, lights.offset()));
			assertEquals(3f, ByteBuffer.wrap(nullFrame.lastPush()).order(ByteOrder.nativeOrder()).getFloat(0));
			assertEquals(2, nullFrame.pushSends());
			pass.draw(3, 0);
			assertEquals(2, nullFrame.pushSends(), "unchanged push constants are not sent again");
			pass.setPipeline(this.pipelineB);
			pass.setPipeline(this.fx.pipeline);
			pass.pushConstants(this.fx.push);
			pass.bindSet(1, this.fx.set1);
			pass.draw(3, 0);
			assertEquals(3, nullFrame.pushSends(), "a bind of the push constants after a pipeline change sends them again");
		}
	}

	@Test
	void aSetWithoutARingBlockRefusesData() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			pass.setPipeline(this.fx.pipeline);
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(1, this.fx.set1, null), "a clear error, no NullPointerException");
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(0, this.fx.set0, null));
		}
	}

	@Test
	void theDataOfABlockIsReadOnlyForTheCaller() {
		final UniformData data = UniformData.forPushConstants(TestLayouts.push());
		final long version = data.version();
		assertThrows(IllegalArgumentException.class, () -> data.data().set(ValueLayout.JAVA_INT_UNALIGNED, 0, 1));
		assertEquals(version, data.version());
	}
}
