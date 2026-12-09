package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.junit.jupiter.api.Test;

/**
 * The interruptible pass (lot R4.2b): a pass opened with an interrupt callback is ended by a pass, a copy, a blit, a mip chain or a
 * readback asked while it is open, its owner told; the other passes keep the rule (no nesting, no copy inside).
 */
class InterruptiblePassTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);
	private final List<String> events = new ArrayList<>();
	private final GpuTexture other = this.fx.texture("other", TextureFormat.RGBA8, 64, 64, TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC,
			TextureUsage.TRANSFER_DST);

	private RenderPassDesc interruptible(final String label, final LoadOp load) {
		return new RenderPassDesc(label, List.of(new ColorAttachment(TextureView.of(this.fx.color), load, StoreOp.STORE, Color.BLACK, null)), null,
				null, () -> this.events.add(label + " interrupted"));
	}

	private RenderPassDesc ordinary(final String label) {
		return new RenderPassDesc(label, List.of(new ColorAttachment(TextureView.of(this.other), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)),
				null, null);
	}

	@Test
	void aPassAskedWhileAnInterruptiblePassIsOpenEndsItAndTellsItsOwner() {
		try (Frame frame = this.device.beginFrame()) {
			final RenderPassEncoder first = frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR));
			assertTrue(this.events.isEmpty());
			try (RenderPassEncoder foreign = frame.encoder().beginPass(ordinary("scene"))) {
				assertEquals(List.of("ui interrupted"), this.events);
				assertThrows(IllegalStateException.class, () -> first.setScissor(new PixelRect(0, 0, 8, 8)), "the interrupted encoder is closed");
				assertDoesNotThrow(first::close, "closing it again does nothing");
			}
			// reopened with load, as the owner does at its next draw
			try (RenderPassEncoder again = frame.encoder().beginPass(interruptible("ui", LoadOp.LOAD))) {
				assertNotNull(again);
			}
			assertEquals(List.of("ui interrupted"), this.events, "a pass closed by its owner is not an interruption");
		}
		assertEquals(3, this.device.passCount());
	}

	@Test
	void theEncoderTellsWhichPassIsOpenWhoeverOpenedIt() {
		try (Frame frame = this.device.beginFrame()) {
			assertNull(frame.encoder().openPass(), "no pass yet");
			final RenderPassEncoder first = frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR));
			assertSame(first, frame.encoder().openPass());
			final RenderPassEncoder foreign = frame.encoder().beginPass(ordinary("scene"));
			assertSame(foreign, frame.encoder().openPass(), "the interrupted pass is no longer the open one");
			foreign.close();
			assertNull(frame.encoder().openPass(), "closed by its owner");
		}
	}

	@Test
	void aCopyABlitAMipChainAndAReadbackInterruptToo() {
		final GpuBuffer from = this.fx.buffer("from", 64, BufferUpdate.STATIC, BufferUsage.TRANSFER_SRC);
		final GpuBuffer to = this.fx.buffer("to", 64, BufferUpdate.STATIC, BufferUsage.TRANSFER_DST);
		final GpuTexture chain = this.device.createTexture(new TextureDesc("chain", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 0, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)));
		try (Frame frame = this.device.beginFrame()) {
			frame.encoder().beginPass(interruptible("a", LoadOp.CLEAR));
			frame.encoder().copyBuffer(from, 0, to, 0, 16);
			frame.encoder().beginPass(interruptible("b", LoadOp.CLEAR));
			frame.encoder().copyTexture(TextureView.of(this.fx.color), new PixelRect(0, 0, 8, 8), TextureView.of(this.other), 0, 0);
			frame.encoder().beginPass(interruptible("c", LoadOp.CLEAR));
			frame.encoder().blit(TextureView.of(this.fx.color), new PixelRect(0, 0, 8, 8), TextureView.of(this.other), new PixelRect(0, 0, 16, 16),
					Filter.NEAREST);
			frame.encoder().beginPass(interruptible("d", LoadOp.CLEAR));
			frame.encoder().generateMipmaps(chain);
			frame.encoder().beginPass(interruptible("e", LoadOp.CLEAR));
			frame.encoder().readback(TextureView.of(this.fx.color), new PixelRect(0, 0, 4, 4));
			assertEquals(List.of("a interrupted", "b interrupted", "c interrupted", "d interrupted", "e interrupted"), this.events);
		}
	}

	@Test
	void anOrdinaryPassKeepsTheRule() {
		try (Frame frame = this.device.beginFrame()) {
			final RenderPassEncoder pass = frame.encoder().beginPass(ordinary("scene"));
			assertThrows(IllegalStateException.class, () -> frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR)), "no nesting");
			assertThrows(IllegalStateException.class,
					() -> frame.encoder().readback(TextureView.of(this.other), new PixelRect(0, 0, 4, 4)), "no readback inside");
			assertThrows(IllegalStateException.class, () -> frame.encoder().blit(TextureView.of(this.other), new PixelRect(0, 0, 8, 8),
					TextureView.of(this.fx.color), new PixelRect(0, 0, 8, 8), Filter.NEAREST), "no blit inside");
			assertTrue(this.events.isEmpty());
			assertDoesNotThrow(pass::close, "the pass is still open and closes as usual");
		}
	}

	@Test
	void anInterruptiblePassLeftOpenAtTheEndOfTheFrameIsStillABug() {
		final Frame frame = this.device.beginFrame();
		final RenderPassEncoder pass = frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR));
		assertTrue(this.events.isEmpty());
		assertThrows(IllegalStateException.class, frame::close, "the owner ends its own pass before the end of the frame");
		assertThrows(IllegalStateException.class, () -> pass.setScissor(new PixelRect(0, 0, 8, 8)));
	}

	@Test
	void aDebugGroupStaysOutsideThePassesSoItEndsAnInterruptiblePassLikeACopyDoes() {
		try (Frame frame = this.device.beginFrame()) {
			final RenderPassEncoder first = frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR));
			frame.encoder().pushDebugGroup("scene");
			assertEquals(List.of("ui interrupted"), this.events);
			assertThrows(IllegalStateException.class, () -> first.setScissor(new PixelRect(0, 0, 8, 8)), "the interrupted encoder is closed");
			// the passes of the group, then the owner reopens its pass inside the group, and the end of the group ends it again
			try (RenderPassEncoder foreign = frame.encoder().beginPass(ordinary("scene"))) {
				assertNotNull(foreign);
			}
			frame.encoder().beginPass(interruptible("ui", LoadOp.LOAD));
			frame.encoder().popDebugGroup();
			assertEquals(List.of("ui interrupted", "ui interrupted"), this.events);
		}
	}

	@Test
	void aDebugGroupStillRefusesAnOrdinaryPassThatIsOpen() {
		try (Frame frame = this.device.beginFrame()) {
			final RenderPassEncoder pass = frame.encoder().beginPass(ordinary("scene"));
			final IllegalStateException refused = assertThrows(IllegalStateException.class, () -> frame.encoder().pushDebugGroup("group"));
			assertTrue(refused.getMessage().contains("pass 'scene' is open"), refused.getMessage());
			assertThrows(IllegalStateException.class, () -> frame.encoder().popDebugGroup());
			assertDoesNotThrow(pass::close);
		}
	}

	@Test
	void anUploadThatFollowsACopyOfTheSameTexelsEndsAnInterruptiblePassAndIsRefusedInAnOrdinaryOne() {
		final MemorySegment texels = MemorySegment.ofArray(new byte[4 * 4 * 4]);
		final TextureRegion corner = new TextureRegion(0, 0, 4, 4, 0, 0);
		final GpuBuffer dynamic = this.fx.buffer("dynamic", 64, BufferUpdate.DYNAMIC, BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST);
		try (Frame frame = this.device.beginFrame()) {
			frame.encoder().copyTexture(TextureView.of(this.fx.color), new PixelRect(0, 0, 8, 8), TextureView.of(this.other), 0, 0);
			frame.encoder().copyBuffer(dynamic, 0, dynamic, 32, 16);
			frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR));
			this.device.upload(this.other, new TextureRegion(8, 8, 4, 4, 0, 0), texels);
			assertTrue(this.events.isEmpty(), "texels the copy did not touch wait for the passes as always");
			this.device.upload(this.other, corner, texels);
			assertEquals(List.of("ui interrupted"), this.events, "the upload follows the copy: the window pass is ended, as the copy did");
			frame.encoder().beginPass(interruptible("ui", LoadOp.LOAD));
			this.device.upload(dynamic, 40, MemorySegment.ofArray(new byte[4]));
			assertEquals(List.of("ui interrupted", "ui interrupted"), this.events, "a buffer range follows the same rule");
			final RenderPassEncoder plain = frame.encoder().beginPass(ordinary("scene"));
			final TextureRegion again = new TextureRegion(0, 4, 4, 4, 0, 0);
			assertThrows(IllegalStateException.class, () -> this.device.upload(this.other, again, texels), "texels a copy touched, in a pass that cannot be interrupted");
			assertDoesNotThrow(plain::close);
		}
	}

	@Test
	void aPassTheRulesRefuseHasInterruptedTheOpenOneAllTheSame() {
		try (Frame frame = this.device.beginFrame()) {
			frame.encoder().beginPass(interruptible("ui", LoadOp.CLEAR));
			// no attachment: the rules refuse the new pass, after the interruption
			assertThrows(IllegalArgumentException.class, () -> frame.encoder().beginPass(new RenderPassDesc("empty", List.of(), null, null)));
			assertEquals(List.of("ui interrupted"), this.events);
			assertDoesNotThrow(() -> frame.encoder().beginPass(ordinary("scene")).close());
		}
	}
}
