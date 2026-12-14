package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureUsage;
import org.junit.jupiter.api.Test;

/** A resource set does not outlive the textures and buffers it holds. */
class ResourceSetLifetimeTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	@Test
	void aSetBuiltOnADestroyedTextureOrBufferIsRefused() {
		final GpuTexture texture = this.fx.texture("soon gone", TextureFormat.RGBA8, 4, 4,
				TextureUsage.SAMPLED);
		final GpuBuffer block = this.fx.buffer("block", 256, BufferUpdate.STATIC, BufferUsage.UNIFORM);
		final ResourceSet onTexture = this.device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(texture), this.device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, this.fx.materialBuffer, 0)));
		final ResourceSet onBuffer = this.device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), this.device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, block, 0)));
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			assertDoesNotThrow(() -> pass.bindSet(1, onTexture));
			assertDoesNotThrow(() -> pass.bindSet(1, onBuffer));
			pass.draw(3, 0);
			this.device.destroyLater(block);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "the set is bound, its buffer died");
			assertThrows(IllegalStateException.class, () -> pass.bindSet(1, onBuffer));
			pass.bindSet(1, this.fx.set1);
			pass.draw(3, 0);
			this.device.destroyLater(texture);
			assertThrows(IllegalStateException.class, () -> pass.bindSet(1, onTexture), "a texture sent to destroyLater");
		}
	}

	@Test
	void theMessagesNameTheSetAndTheBindingOfTheDeadObject() {
		final GpuBuffer block = this.fx.buffer("block", 256, BufferUpdate.STATIC, BufferUsage.UNIFORM);
		final ResourceSet onBuffer = this.device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), this.device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, block, 0)));
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			pass.bindSet(1, onBuffer);
			pass.draw(3, 0);
			this.device.destroyLater(block);
			final IllegalStateException drawn = assertThrows(IllegalStateException.class, () -> pass.draw(3, 0));
			assertEquals("draw set 1 binding 1: 'block' is destroyed", drawn.getMessage());
			final IllegalStateException bound = assertThrows(IllegalStateException.class, () -> pass.bindSet(1, onBuffer));
			assertEquals("bindSet binding 1: 'block' is destroyed", bound.getMessage());
		}
	}
}
