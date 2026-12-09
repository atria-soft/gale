package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The image barriers of the passes and of the readbacks (RENDER_VULKAN.md section 6, "Transitions d'images"), decided without
 * Vulkan. Between two operations an image is at its resting layout; each operation takes the subresources it uses from there and
 * gives them back. Each side of a barrier has its own stages: the pass side those of the role of the attachment, the resting
 * side those that may touch the image at rest ({@link #rest}: the shaders that sample it, the copies and blits that read it, the
 * next pass that attaches it). Two barriers in a row (the end of a pass, the start of the next use) chain through the resting
 * stages, so the start of a use only waits for what may have read the image (its source access is none: the writes were made
 * available by the barrier that ended them). An attachment whose content the pass does not need (not loaded, the area covering
 * the whole view; a resolve target whose area covers the whole view) leaves {@code UNDEFINED}: always a valid old layout, and the
 * answer to a texture that never reached its resting layout (made, attached and destroyed in one frame). Pure: the images are
 * any key ({@code VulkanTexture} in the device, strings in the tests).
 */
final class BarrierPlanner {
	/** What a subresource is in its pass. */
	enum Role {
		/** A colour attachment, drawn into. */
		COLOR,
		/** The depth attachment, tested and written. */
		DEPTH,
		/** The single sample target of a colour resolve. */
		COLOR_RESOLVE,
		/** The single sample target of a depth resolve. */
		DEPTH_RESOLVE
	}

	/**
	 * Stages and accesses of one side of a barrier.
	 * @param stages VkPipelineStageFlags2
	 * @param access VkAccessFlags2
	 */
	record Scope(long stages, long access) {
	}

	/**
	 * One subresource (a level and a layer) used by a pass.
	 * @param <T> what names the image
	 * @param image the image
	 * @param level its mip level
	 * @param layer its layer
	 * @param role what it is in the pass
	 * @param restLayout its resting layout
	 * @param depth whether its format is a depth format
	 * @param keepsContent whether the pass needs what it holds (from its resting layout), else it leaves UNDEFINED
	 */
	record Use<T>(T image, int level, int layer, Role role, int restLayout, boolean depth, boolean keepsContent) {
	}

	/**
	 * One image barrier of a level and of one or more layers from the first one, every aspect.
	 * @param <T> what names the image
	 * @param image the image
	 * @param level its mip level
	 * @param layer its first layer
	 * @param layerCount the layers it covers (1 but for a mip chain of an array or a cube)
	 * @param srcStage stages before
	 * @param srcAccess accesses made available
	 * @param oldLayout layout before (UNDEFINED drops the content)
	 * @param dstStage stages after
	 * @param dstAccess accesses made visible
	 * @param newLayout layout after
	 */
	record Barrier<T>(T image, int level, int layer, int layerCount, long srcStage, long srcAccess, int oldLayout, long dstStage, long dstAccess, int newLayout) {
	}

	/**
	 * One subresource (a level and a layer) a copy, a blit or a mip chain reads or writes.
	 * @param <T> what names the image
	 * @param image the image
	 * @param level its mip level
	 * @param layer its layer
	 * @param restLayout its resting layout
	 * @param depth whether its format is a depth format
	 */
	record Sub<T>(T image, int level, int layer, int restLayout, boolean depth) {
		boolean same(final Sub<T> other) {
			return this.image.equals(other.image) && this.level == other.level && this.layer == other.layer;
		}
	}

	/** The transfer command, which gives the pipeline stage of its barriers. */
	enum Command {
		/** {@code vkCmdCopyImage}: the COPY stage. */
		COPY(Vk.VK_PIPELINE_STAGE_2_COPY_BIT),
		/** {@code vkCmdBlitImage}: the BLIT stage. */
		BLIT(Vk.VK_PIPELINE_STAGE_2_BLIT_BIT);

		private final long stage;

		Command(final long stage) {
			this.stage = stage;
		}
	}

	/**
	 * A global memory barrier (what a copy between buffers needs: a buffer has no layout, and one barrier covers every buffer).
	 * @param srcStage stages before
	 * @param srcAccess accesses made available
	 * @param dstStage stages after
	 * @param dstAccess accesses made visible
	 */
	record MemoryBarrier(long srcStage, long srcAccess, long dstStage, long dstAccess) {
	}

	private static final long COPIES = Vk.VK_PIPELINE_STAGE_2_COPY_BIT | Vk.VK_PIPELINE_STAGE_2_BLIT_BIT;
	/** What may read a buffer: the copies, the draws (vertices, indices, blocks). */
	private static final long BUFFER_USERS = Vk.VK_PIPELINE_STAGE_2_COPY_BIT | Vk.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT
			| Vk.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | Vk.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
	private static final long FRAGMENT_TESTS = Vk.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | Vk.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT;
	private static final long COLOR_OUTPUT = Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT;
	private static final long COLOR_RW = Vk.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT;
	private static final long DEPTH_RW = Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;

	private BarrierPlanner() {
	}

	/**
	 * What may touch an image at its resting layout, before or after an operation.
	 * <ul>
	 * <li>{@code READ_ONLY_OPTIMAL} (sampled): the vertex and fragment shaders that sample it, the copies and blits that read it.</li>
	 * <li>{@code ATTACHMENT_OPTIMAL} (a target only): the next pass that attaches it (a colour: the colour output; a depth: the
	 * fragment tests, and the colour output that reads it for a resolve), the copies and blits that read it.</li>
	 * <li>{@code GENERAL} (copied only): the copies and blits, reads and writes.</li>
	 * <li>anything else: every stage, every access.</li>
	 * </ul>
	 * Multisample resolves are synchronized as colour output, a depth one too (the specification, "Multisample resolve operations").
	 * @param layout the resting layout
	 * @param depth whether the format is a depth format
	 * @return the stages and accesses
	 */
	static Scope rest(final int layout, final boolean depth) {
		if (layout == Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL) {
			return new Scope(Vk.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | Vk.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT | BarrierPlanner.COPIES,
					Vk.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_READ_BIT);
		}
		if (layout == Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL) {
			if (depth) {
				return new Scope(BarrierPlanner.FRAGMENT_TESTS | BarrierPlanner.COLOR_OUTPUT | BarrierPlanner.COPIES,
						Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_READ_BIT);
			}
			return new Scope(BarrierPlanner.COLOR_OUTPUT | BarrierPlanner.COPIES, Vk.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_READ_BIT);
		}
		if (layout == Vk.VK_IMAGE_LAYOUT_GENERAL) {
			return new Scope(BarrierPlanner.COPIES, Vk.VK_ACCESS_2_TRANSFER_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT);
		}
		return new Scope(Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT);
	}

	/**
	 * What a role does in its pass: the stages and accesses the start of the pass makes visible.
	 * @param role the role
	 * @return the stages, reads and writes
	 */
	static Scope inPass(final Role role) {
		return switch (role) {
			case COLOR, COLOR_RESOLVE -> new Scope(BarrierPlanner.COLOR_OUTPUT, BarrierPlanner.COLOR_RW);
			case DEPTH -> new Scope(BarrierPlanner.FRAGMENT_TESTS, BarrierPlanner.DEPTH_RW);
			// a depth resolve is a colour output for the specification; the depth stages too, whichever a tool reads
			case DEPTH_RESOLVE -> new Scope(BarrierPlanner.COLOR_OUTPUT | BarrierPlanner.FRAGMENT_TESTS, BarrierPlanner.COLOR_RW | BarrierPlanner.DEPTH_RW);
		};
	}

	/**
	 * What a role wrote when its pass ends: the stages and the writes the end of the pass makes available.
	 * @param role the role
	 * @return the stages (a multisample depth is also read by its resolve, at the colour output) and the writes
	 */
	static Scope written(final Role role) {
		return switch (role) {
			case COLOR, COLOR_RESOLVE -> new Scope(BarrierPlanner.COLOR_OUTPUT, Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
			case DEPTH -> new Scope(BarrierPlanner.FRAGMENT_TESTS | BarrierPlanner.COLOR_OUTPUT, Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
			case DEPTH_RESOLVE -> new Scope(BarrierPlanner.COLOR_OUTPUT | BarrierPlanner.FRAGMENT_TESTS,
					Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT | Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
		};
	}

	/**
	 * Whether a rectangle covers the whole of a view.
	 * @param area the area of the pass, bottom-left origin
	 * @param width width of the view
	 * @param height height of the view
	 * @return true when nothing of the view is outside it
	 */
	static boolean covers(final PixelRect area, final int width, final int height) {
		return area.x() <= 0 && area.y() <= 0 && area.x() + area.width() >= width && area.y() + area.height() >= height;
	}

	/**
	 * Whether an attachment drawn into needs what it holds: loaded, or only part of it in the area (the rest is kept).
	 * @param load what the pass does at its start
	 * @param area the area of the pass
	 * @param width width of the view
	 * @param height height of the view
	 * @return false when its content may be dropped (UNDEFINED)
	 */
	static boolean keepsContent(final LoadOp load, final PixelRect area, final int width, final int height) {
		return load == LoadOp.LOAD || !BarrierPlanner.covers(area, width, height);
	}

	/**
	 * Whether a resolve target needs what it holds: the resolve writes the area, the rest is kept.
	 * @param area the area of the pass
	 * @param width width of the view
	 * @param height height of the view
	 * @return false when its content may be dropped (UNDEFINED)
	 */
	static boolean resolveKeepsContent(final PixelRect area, final int width, final int height) {
		return !BarrierPlanner.covers(area, width, height);
	}

	/**
	 * The barriers at the start of a pass: every subresource from its resting layout (or UNDEFINED) to ATTACHMENT_OPTIMAL, even
	 * one there already (two passes in a row on the window need the dependency), waiting for what may have used it at rest.
	 * @param <T> what names the images
	 * @param uses the subresources of the pass, each once
	 * @return one barrier per use, in order
	 */
	static <T> List<Barrier<T>> begin(final List<Use<T>> uses) {
		final List<Barrier<T>> barriers = new ArrayList<>(uses.size());
		for (final Use<T> use : uses) {
			final Scope from = BarrierPlanner.rest(use.restLayout(), use.depth());
			final Scope to = BarrierPlanner.inPass(use.role());
			barriers.add(new Barrier<>(use.image(), use.level(), use.layer(), 1, from.stages(), Vk.VK_ACCESS_2_NONE,
					use.keepsContent() ? use.restLayout() : Vk.VK_IMAGE_LAYOUT_UNDEFINED, to.stages(), to.access(), Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL));
		}
		return barriers;
	}

	/**
	 * The barriers at the end of a pass: every subresource back to its resting layout, its writes made available and visible to
	 * what may use it at rest.
	 * @param <T> what names the images
	 * @param uses the subresources of the pass, each once
	 * @return one barrier per use, in order
	 */
	static <T> List<Barrier<T>> end(final List<Use<T>> uses) {
		final List<Barrier<T>> barriers = new ArrayList<>(uses.size());
		for (final Use<T> use : uses) {
			final Scope from = BarrierPlanner.written(use.role());
			final Scope to = BarrierPlanner.rest(use.restLayout(), use.depth());
			barriers.add(new Barrier<>(use.image(), use.level(), use.layer(), 1, from.stages(), from.access(), Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, to.stages(),
					to.access(), use.restLayout()));
		}
		return barriers;
	}

	/**
	 * The barrier before a copy reads a subresource (a readback, a capture): from its resting layout to TRANSFER_SRC_OPTIMAL.
	 * @param <T> what names the image
	 * @param image the image
	 * @param level its level
	 * @param layer its layer
	 * @param restLayout its resting layout
	 * @param depth whether its format is a depth format
	 * @return the barrier
	 */
	static <T> Barrier<T> beforeCopyOut(final T image, final int level, final int layer, final int restLayout, final boolean depth) {
		final Scope from = BarrierPlanner.rest(restLayout, depth);
		return new Barrier<>(image, level, layer, 1, from.stages(), Vk.VK_ACCESS_2_NONE, restLayout, Vk.VK_PIPELINE_STAGE_2_COPY_BIT,
				Vk.VK_ACCESS_2_TRANSFER_READ_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
	}

	/**
	 * The barrier after a copy read a subresource: back to its resting layout once the copy is done (nothing written to make
	 * available).
	 * @param <T> what names the image
	 * @param image the image
	 * @param level its level
	 * @param layer its layer
	 * @param restLayout its resting layout
	 * @param depth whether its format is a depth format
	 * @return the barrier
	 */
	static <T> Barrier<T> afterCopyOut(final T image, final int level, final int layer, final int restLayout, final boolean depth) {
		final Scope to = BarrierPlanner.rest(restLayout, depth);
		return new Barrier<>(image, level, layer, 1, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.stages(),
				to.access(), restLayout);
	}

	/**
	 * The barriers before a copy or a blit between two subresources: each from its resting layout (its content kept: the target
	 * is written in part) to TRANSFER_SRC_OPTIMAL or TRANSFER_DST_OPTIMAL. One subresource that is both (the rectangles do not
	 * touch, the rules refuse the rest) goes to GENERAL, the one layout Vulkan accepts for both.
	 * @param <T> what names the images
	 * @param command the command, for the stage
	 * @param source what it reads
	 * @param target what it writes
	 * @return the barriers, one per subresource
	 */
	static <T> List<Barrier<T>> beforeTransfer(final Command command, final Sub<T> source, final Sub<T> target) {
		if (source.same(target)) {
			final Scope from = BarrierPlanner.rest(source.restLayout(), source.depth());
			return List.of(new Barrier<>(source.image(), source.level(), source.layer(), 1, from.stages(), Vk.VK_ACCESS_2_NONE, source.restLayout(), command.stage,
					Vk.VK_ACCESS_2_TRANSFER_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_GENERAL));
		}
		final Scope fromSource = BarrierPlanner.rest(source.restLayout(), source.depth());
		final Scope fromTarget = BarrierPlanner.rest(target.restLayout(), target.depth());
		return List.of(
				new Barrier<>(source.image(), source.level(), source.layer(), 1, fromSource.stages(), Vk.VK_ACCESS_2_NONE, source.restLayout(), command.stage,
						Vk.VK_ACCESS_2_TRANSFER_READ_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL),
				new Barrier<>(target.image(), target.level(), target.layer(), 1, fromTarget.stages(), Vk.VK_ACCESS_2_NONE, target.restLayout(), command.stage,
						Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL));
	}

	/**
	 * The barriers after a copy or a blit: each subresource back to its resting layout, what the target received made available and
	 * visible to what may use it at rest.
	 * @param <T> what names the images
	 * @param command the command, for the stage
	 * @param source what it read
	 * @param target what it wrote
	 * @return the barriers, one per subresource, in the order of {@link #beforeTransfer}
	 */
	static <T> List<Barrier<T>> afterTransfer(final Command command, final Sub<T> source, final Sub<T> target) {
		final Scope toSource = BarrierPlanner.rest(source.restLayout(), source.depth());
		final Scope toTarget = BarrierPlanner.rest(target.restLayout(), target.depth());
		if (source.same(target)) {
			return List.of(new Barrier<>(source.image(), source.level(), source.layer(), 1, command.stage, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
					Vk.VK_IMAGE_LAYOUT_GENERAL, toSource.stages(), toSource.access(), source.restLayout()));
		}
		return List.of(
				new Barrier<>(source.image(), source.level(), source.layer(), 1, command.stage, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
						toSource.stages(), toSource.access(), source.restLayout()),
				new Barrier<>(target.image(), target.level(), target.layer(), 1, command.stage, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
						Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, toTarget.stages(), toTarget.access(), target.restLayout()));
	}

	/**
	 * The barrier before a staged upload writes a subresource among the commands of a frame (an upload that follows a copy, a blit or a
	 * mip chain, recorded at its place): from its resting layout (its content kept: the upload writes a region) to
	 * TRANSFER_DST_OPTIMAL.
	 * @param <T> what names the image
	 * @param target the subresource written
	 * @return the barrier
	 */
	static <T> Barrier<T> beforeUpload(final Sub<T> target) {
		final Scope from = BarrierPlanner.rest(target.restLayout(), target.depth());
		return new Barrier<>(target.image(), target.level(), target.layer(), 1, from.stages(), Vk.VK_ACCESS_2_NONE, target.restLayout(),
				Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
	}

	/**
	 * The barrier after a staged upload wrote a subresource: back to its resting layout, the writes made available and visible to what
	 * may use it at rest.
	 * @param <T> what names the image
	 * @param target the subresource written
	 * @return the barrier
	 */
	static <T> Barrier<T> afterUpload(final Sub<T> target) {
		final Scope to = BarrierPlanner.rest(target.restLayout(), target.depth());
		return new Barrier<>(target.image(), target.level(), target.layer(), 1, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
				Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, to.stages(), to.access(), target.restLayout());
	}

	/**
	 * The barriers before the mip chain of a texture (every layer at once): level 0 from its resting layout to TRANSFER_SRC_OPTIMAL (its
	 * content is the source of the chain), every other level from UNDEFINED to TRANSFER_DST_OPTIMAL (the chain overwrites them). One
	 * barrier per level, covering the layers.
	 * @param <T> what names the image
	 * @param image the image
	 * @param layers number of layers (1 for a plain texture, 6 for a cube)
	 * @param levels number of levels, at least 2
	 * @param restLayout its resting layout
	 * @return one barrier per level, the first level first
	 */
	static <T> List<Barrier<T>> beforeMips(final T image, final int layers, final int levels, final int restLayout) {
		final Scope from = BarrierPlanner.rest(restLayout, false);
		final List<Barrier<T>> barriers = new ArrayList<>(levels);
		barriers.add(new Barrier<>(image, 0, 0, layers, from.stages(), Vk.VK_ACCESS_2_NONE, restLayout, Vk.VK_PIPELINE_STAGE_2_BLIT_BIT,
				Vk.VK_ACCESS_2_TRANSFER_READ_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL));
		for (int level = 1; level < levels; level++) {
			barriers.add(new Barrier<>(image, level, 0, layers, from.stages(), Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_UNDEFINED,
					Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL));
		}
		return barriers;
	}

	/**
	 * The barriers after the blit that made a level of the chain from the one before (for every layer): that one, read for the last
	 * time, goes back to its resting layout; this one, written, becomes the source of the next blit (TRANSFER_SRC_OPTIMAL), or, the last
	 * of the chain, goes back to its resting layout with its writes made available.
	 * @param <T> what names the image
	 * @param image the image
	 * @param layers number of layers
	 * @param level the level just written, from 1
	 * @param levels number of levels
	 * @param restLayout its resting layout
	 * @return two barriers: level - 1, then level
	 */
	static <T> List<Barrier<T>> afterMipBlit(final T image, final int layers, final int level, final int levels, final int restLayout) {
		final Scope rest = BarrierPlanner.rest(restLayout, false);
		final Barrier<T> read = new Barrier<>(image, level - 1, 0, layers, Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, Vk.VK_ACCESS_2_NONE,
				Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, rest.stages(), rest.access(), restLayout);
		final Barrier<T> written = level == levels - 1
				? new Barrier<>(image, level, 0, layers, Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
						Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, rest.stages(), rest.access(), restLayout)
				: new Barrier<>(image, level, 0, layers, Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
						Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, Vk.VK_ACCESS_2_TRANSFER_READ_BIT,
						Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
		return List.of(read, written);
	}

	/**
	 * The barrier before a copy between buffers: what used the buffers before (earlier copies and uploads wrote them, the draws of
	 * this frame or of the frames in flight read them as vertices, indices or blocks) is over.
	 * @return the memory barrier
	 */
	static MemoryBarrier beforeBufferCopy() {
		return new MemoryBarrier(BarrierPlanner.BUFFER_USERS, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_PIPELINE_STAGE_2_COPY_BIT,
				Vk.VK_ACCESS_2_TRANSFER_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT);
	}

	/**
	 * The barrier after a copy between buffers: its writes are available to the draws and the copies that follow.
	 * @return the memory barrier
	 */
	static MemoryBarrier afterBufferCopy() {
		return new MemoryBarrier(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, BarrierPlanner.BUFFER_USERS,
				Vk.VK_ACCESS_2_INDEX_READ_BIT | Vk.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT | Vk.VK_ACCESS_2_UNIFORM_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_READ_BIT
						| Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT);
	}
}
