package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/**
 * What an interruption does when the backend's close or the owner's callback fail, and what the callback may not do (lot R4.2b review):
 * the pass is ended whatever happens, the owner is told even when the close failed, the second exception is kept as suppressed, and a
 * pass cannot be opened from the callback.
 */
class PassInterruptRulesTest {
	private final NullDevice device = new NullDevice();
	private final GpuTexture target = this.device.createTexture(new TextureDesc("target", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 1,
			EnumSet.of(TextureUsage.COLOR_TARGET)));
	private final FrameRules rules = new FrameRules(this.device.capabilities(), 1, new UploadTracker(), new RenderThreadGuard());
	private final List<String> events = new ArrayList<>();

	private RenderPassDesc interruptible(final Runnable onInterrupt) {
		return new RenderPassDesc("ui", List.of(new ColorAttachment(TextureView.of(this.target), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)), null,
				null, onInterrupt);
	}

	@Test
	void whenTheCloseAndTheCallbackBothThrowTheSecondIsSuppressedUnderTheFirst() {
		final IllegalStateException close = new IllegalStateException("close failed");
		final IllegalArgumentException callback = new IllegalArgumentException("callback failed");
		final PassRules pass = this.rules.beginPass(this.interruptible(() -> {
			this.events.add("told");
			throw callback;
		}));
		pass.setCloser(() -> {
			this.events.add("closed");
			throw close;
		});
		final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> this.rules.beginPass(this.interruptible(() -> {
		})));
		assertSame(close, thrown, "the first failure is the one thrown");
		assertEquals(List.of(callback), List.of(thrown.getSuppressed()), "the second is attached, not lost");
		assertEquals(List.of("closed", "told"), this.events, "the owner is told even though the close failed");
		assertFalse(pass.end(), "the pass is ended");
	}

	@Test
	void aFailureOfTheCallbackAloneIsThrownAndTheCloseHasRun() {
		final IllegalArgumentException callback = new IllegalArgumentException("callback failed");
		final PassRules pass = this.rules.beginPass(this.interruptible(() -> {
			throw callback;
		}));
		pass.setCloser(() -> this.events.add("closed"));
		assertSame(callback, assertThrows(IllegalArgumentException.class, () -> this.rules.pushDebugGroup("group")));
		assertEquals(List.of("closed"), this.events);
		assertEquals(0, callback.getSuppressed().length);
		assertDoesNotThrow(() -> this.rules.beginPass(this.interruptible(() -> {
		})), "the pass is ended: nothing is left open");
	}

	@Test
	void aFailureOfTheCloseAloneIsThrownAndTheOwnerIsToldAllTheSame() {
		final IllegalStateException close = new IllegalStateException("close failed");
		final PassRules pass = this.rules.beginPass(this.interruptible(() -> this.events.add("told")));
		pass.setCloser(() -> {
			throw close;
		});
		assertSame(close, assertThrows(IllegalStateException.class, () -> this.rules.pushDebugGroup("group")));
		assertEquals(List.of("told"), this.events);
	}

	@Test
	void theCallbackCannotOpenAPassButTheOwnerOpensItAfterwards() {
		final List<IllegalStateException> refusals = new ArrayList<>();
		this.rules.beginPass(this.interruptible(() -> {
			try {
				this.rules.beginPass(this.interruptible(() -> {
				}));
			} catch (final IllegalStateException e) {
				refusals.add(e);
			}
		}));
		this.rules.pushDebugGroup("group");
		assertEquals(1, refusals.size(), "a pass opened from the callback is refused");
		assertTrue(refusals.get(0).getMessage().contains("interrupt callback of pass 'ui'"), refusals.get(0).getMessage());
		assertDoesNotThrow(() -> this.rules.beginPass(this.interruptible(() -> {
		})), "outside the callback the owner reopens its pass");
		assertThrows(IllegalStateException.class, () -> this.rules.close(), "left open at the end of the frame, still a bug");
	}

	@Test
	void theGuardIsLiftedWhenTheCallbackThrows() {
		this.rules.beginPass(this.interruptible(() -> {
			throw new IllegalArgumentException("callback failed");
		}));
		assertThrows(IllegalArgumentException.class, () -> this.rules.pushDebugGroup("group"));
		assertDoesNotThrow(() -> this.rules.beginPass(this.interruptible(() -> {
		})));
	}
}
