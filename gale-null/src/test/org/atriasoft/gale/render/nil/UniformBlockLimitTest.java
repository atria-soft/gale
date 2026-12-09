package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.EnumSet;
import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.UniformType;
import org.junit.jupiter.api.Test;

/** The uniform block limit applies to the bound block, not to the buffer holding it. */
class UniformBlockLimitTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	@Test
	void theUniformLimitAppliesToTheBoundBlockNotToTheBuffer() {
		final BlockLayout block = BlockLayout.builder("Big").addArray("v", UniformType.VEC4, 16).build();
		assertEquals(256, block.size());
		final SetLayout layout = new SetLayout(1, List.of(BindingLayout.block(0, BindingKind.BUFFER_BLOCK, block, 8)));
		final GpuBuffer megabyte = this.fx.buffer("1 MiB", 1 << 20, BufferUpdate.DYNAMIC, BufferUsage.UNIFORM);
		assertDoesNotThrow(() -> this.device.createResourceSet(layout, List.of(new ResourceBinding.Block(0, megabyte, 256))));
		final DeviceCapabilities base = this.device.capabilities();
		final DeviceCapabilities small = new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(),
				base.maxTextureSize(), base.maxSamples(), base.maxPushConstantBytes(), 128, base.uniformOffsetAlignment(),
				base.maxSamplersPerStage(), base.wireframe(), base.wideLines(), base.depthBiasClamp(), base.maxAnisotropy(), base.colorTargetFormats(), base.depthFormats(),
				base.depthResolves());
		final NullDevice limited = new NullDevice(small);
		final GpuBuffer buffer = limited.createBuffer(new BufferDesc("b", 1 << 20, EnumSet.of(BufferUsage.UNIFORM),
				BufferUpdate.DYNAMIC), null);
		assertThrows(RenderException.class, () -> limited.createResourceSet(layout, List.of(new ResourceBinding.Block(0, buffer, 0))),
				"a 256 byte block on a device that binds 128");
	}
}
