package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** An integer vertex attribute feeds an input of the same signedness: INT formats the int and ivecN inputs, UINT the uint ones. */
class VertexSignednessTest {
	private final NullDevice device = new NullDevice();

	private IllegalArgumentException refused(final UniformType input, final VertexFormat format) {
		final ShaderProgram program = this.device.createProgram("p", new ProgramReflection(ShaderDialect.NATIVE, List.of(new VertexInput("in_value", 0, input)),
				List.of(), null));
		final VertexLayout layout = new VertexLayout(List.of(new VertexBinding(0, 16, false)), List.of(new VertexAttribute(0, 0, format, 0)));
		return assertThrows(IllegalArgumentException.class, () -> this.device.pipeline(new PipelineState(program, layout, Topology.TRIANGLES, RasterState.DEFAULT,
				DepthState.OFF, BlendState.OPAQUE), "p"));
	}

	private void accepted(final UniformType input, final VertexFormat format) {
		final ShaderProgram program = this.device.createProgram("q", new ProgramReflection(ShaderDialect.NATIVE, List.of(new VertexInput("in_value", 0, input)),
				List.of(), null));
		final VertexLayout layout = new VertexLayout(List.of(new VertexBinding(0, 16, false)), List.of(new VertexAttribute(0, 0, format, 0)));
		assertDoesNotThrow(() -> this.device.pipeline(new PipelineState(program, layout, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.OPAQUE), "q"), format + " into " + input);
	}

	@Test
	void signedFormatsFeedSignedInputs() {
		this.accepted(UniformType.INT, VertexFormat.INT);
		this.accepted(UniformType.IVEC2, VertexFormat.INT2);
		this.accepted(UniformType.IVEC4, VertexFormat.INT4);
		this.accepted(UniformType.UINT, VertexFormat.UINT);
		this.accepted(UniformType.VEC3, VertexFormat.FLOAT3);
	}

	@Test
	void anUnsignedFormatInASignedInputIsRefusedAndTheOtherWayRound() {
		final IllegalArgumentException unsignedIntoSigned = this.refused(UniformType.INT, VertexFormat.UINT);
		assertTrue(unsignedIntoSigned.getMessage().contains("UINT") && unsignedIntoSigned.getMessage().contains("unsigned")
				&& unsignedIntoSigned.getMessage().contains("signed") && unsignedIntoSigned.getMessage().contains("location 0"), unsignedIntoSigned.getMessage());
		final IllegalArgumentException signedIntoUnsigned = this.refused(UniformType.UINT, VertexFormat.INT);
		assertTrue(signedIntoUnsigned.getMessage().contains("INT") && signedIntoUnsigned.getMessage().contains("uint"), signedIntoUnsigned.getMessage());
		this.refused(UniformType.UINT, VertexFormat.INT2);
		this.refused(UniformType.IVEC2, VertexFormat.UINT);
	}

	@Test
	void theFloatVersusIntegerRuleStays() {
		this.refused(UniformType.VEC4, VertexFormat.INT4);
		this.refused(UniformType.UINT, VertexFormat.FLOAT);
	}
}
