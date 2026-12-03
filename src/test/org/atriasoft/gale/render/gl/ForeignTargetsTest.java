package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.junit.jupiter.api.Test;

/** The views of the facade's framebuffers kept by a device for GlInterop.currentTarget, without a context. */
class ForeignTargetsTest {
	/** A colour renderbuffer 5 and a depth texture 6, of the size asked, as a reading from OpenGL would give them. */
	private static ForeignTargets.Attachments reading(final int framebuffer, final int width) {
		return new ForeignTargets.Attachments(5, true, ForeignTargetsTest.view(framebuffer, TextureFormat.RGBA8, width), 6, false,
				ForeignTargetsTest.view(framebuffer, TextureFormat.DEPTH24, width));
	}

	private static TextureView view(final int framebuffer, final TextureFormat format, final int width) {
		final TextureDesc desc = new TextureDesc("facade." + framebuffer, TextureKind.TEXTURE_2D, format, width, 8, 1, 1, 4,
				EnumSet.of(format.isDepth() ? TextureUsage.DEPTH_TARGET : TextureUsage.COLOR_TARGET));
		return TextureView.of(new GlTexture(null, desc, framebuffer));
	}

	/** Counts the readings and gives the width it is told. */
	private static final class Reader implements IntFunction<ForeignTargets.Attachments> {
		final AtomicInteger count = new AtomicInteger();
		int width = 16;

		@Override
		public ForeignTargets.Attachments apply(final int framebuffer) {
			this.count.incrementAndGet();
			return ForeignTargetsTest.reading(framebuffer, this.width);
		}
	}

	@Test
	void aFramebufferIsReadOnceThenKept() {
		final ForeignTargets targets = new ForeignTargets();
		final Reader reader = new Reader();
		final ForeignTargets.Attachments first = targets.get(7, reader, false);
		final ForeignTargets.Attachments second = targets.get(7, reader, false);
		assertSame(first, second, "the same views: no new texture per call");
		assertEquals(1, reader.count.get());
		assertEquals(1, targets.reads());
		targets.get(8, reader, false);
		assertEquals(2, targets.size());
	}

	@Test
	void whatTheFacadeChangesIsReadAgain() {
		final ForeignTargets targets = new ForeignTargets();
		final Reader reader = new Reader();
		final ForeignTargets.Attachments first = targets.get(7, reader, false);
		targets.get(8, reader, false);
		// another attachment, or the name deleted or generated again
		targets.framebufferChanged(7);
		assertNotSame(first, targets.get(7, reader, false));
		assertEquals(3, reader.count.get());
		// a texture 5 is not the renderbuffer 5: nothing goes
		targets.attachmentChanged(5, false);
		assertEquals(2, targets.size());
		// the renderbuffer 5 got a new storage: both framebuffers that hold it go
		targets.attachmentChanged(5, true);
		assertEquals(0, targets.size());
		targets.get(7, reader, false);
		// the depth texture 6 deleted
		targets.attachmentChanged(6, false);
		assertEquals(0, targets.size());
		targets.get(7, reader, false);
		targets.clear();
		assertEquals(0, targets.size());
	}

	@Test
	void aCheckedReadingKeepsTheViewsWhenNothingChangedAndTakesTheNewOnesOtherwise() {
		final ForeignTargets targets = new ForeignTargets();
		final Reader reader = new Reader();
		final ForeignTargets.Attachments first = targets.get(7, reader, false);
		assertSame(first, targets.get(7, reader, true), "read again, the same: the kept views");
		assertEquals(2, reader.count.get());
		// changed behind the facade's back: logged, and the new reading wins
		reader.width = 32;
		final ForeignTargets.Attachments changed = targets.get(7, reader, true);
		assertNotSame(first, changed);
		assertEquals(32, changed.color().texture().desc().width());
		assertSame(changed, targets.get(7, reader, false));
	}

	@Test
	void aTextureOrARenderbufferDeletedLeavesNoViewInAFramebufferThatIsNotBound() {
		// wired as a device does: the cache tells the facade's changes, the targets listen
		final GlStateCache cache = new GlStateCache();
		final ForeignTargets targets = new ForeignTargets();
		cache.addFramebufferListener(targets);
		final Reader reader = new Reader();
		final ForeignTargets.Attachments first = targets.get(7, reader, false);
		targets.get(8, reader, false);
		assertEquals(0, cache.tracker().getDrawFramebuffer(), "neither framebuffer is bound");
		// the depth texture 6, attached to the framebuffers 7 and 8 and bound by none, is deleted (its name may be reused)
		cache.textureDeleted(6);
		assertEquals(0, targets.size(), "every framebuffer that holds it is read again");
		assertNotSame(first, targets.get(7, reader, false));
		// the renderbuffer 5 too, deleted by the facade or released by the device
		cache.renderbufferDeleted(5);
		assertEquals(0, targets.size());
		// a name that is not attached leaves the others alone
		targets.get(7, reader, false);
		cache.textureDeleted(5);
		cache.renderbufferDeleted(6);
		assertEquals(1, targets.size());
	}
}
