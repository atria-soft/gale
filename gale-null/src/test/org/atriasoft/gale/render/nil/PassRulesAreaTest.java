package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureView;
import org.junit.jupiter.api.Test;

/** What every backend refuses the same way: a scissor or a clear outside the area of the pass. */
class PassRulesAreaTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	private RenderPassEncoder areaPass(final Frame frame) {
		return frame.encoder().beginPass(new RenderPassDesc("area",
				List.of(new ColorAttachment(TextureView.of(this.fx.color), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)), null,
				new PixelRect(8, 8, 16, 16)));
	}

	@Test
	void aScissorOrAClearOutsideTheAreaOfThePassIsRefused() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = areaPass(frame)) {
			assertDoesNotThrow(() -> pass.setScissor(new PixelRect(8, 8, 16, 16)), "the area itself");
			assertDoesNotThrow(() -> pass.setScissor(new PixelRect(10, 10, 0, 0)), "an empty one inside");
			assertDoesNotThrow(() -> pass.clearColor(new PixelRect(12, 12, 4, 4), 0, Color.RED));
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
					() -> pass.setScissor(new PixelRect(0, 0, 16, 16)), "starts before the area");
			assertTrue(refused.getMessage().contains("outside the area"), refused.getMessage());
			assertThrows(IllegalArgumentException.class, () -> pass.setScissor(new PixelRect(8, 8, 17, 16)), "goes past it on the right");
			assertThrows(IllegalArgumentException.class, () -> pass.setScissor(new PixelRect(8, 8, 16, 60)), "goes past it on the top");
			assertThrows(IllegalArgumentException.class, () -> pass.clearColor(new PixelRect(0, 0, 64, 64), 0, Color.RED), "the whole target");
			assertThrows(IllegalArgumentException.class, () -> pass.setScissor(new PixelRect(8, 8, -1, 4)), "negative size");
		}
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			assertDoesNotThrow(() -> pass.setScissor(new PixelRect(0, 0, 64, 64)), "no area: the whole attachments");
			assertThrows(IllegalArgumentException.class, () -> pass.setScissor(new PixelRect(0, 0, 65, 64)));
			assertThrows(IllegalArgumentException.class, () -> pass.clearDepth(new PixelRect(1, 0, 64, 64), 1f));
		}
	}
}
