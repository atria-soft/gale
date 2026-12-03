package org.atriasoft.gale.render.gl;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexLayout;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL45C;

/**
 * The vertex array objects of a device, one per {@link VaoKey} (vertex layout and bound buffers), made on first use with
 * direct state access, so that making one never binds anything. A vertex array holds the buffers it was made with:
 * deleting one of them (a buffer sent to destroyLater) deletes the vertex arrays that use it. Render thread only.
 */
final class GlVertexArrays {
	private static final int MAX_ARRAYS = 2048;

	private final GlStateCache cache;
	private final Map<VaoKey, Integer> arrays = new LinkedHashMap<>(256, 0.75f, true);

	GlVertexArrays(final GlStateCache cache) {
		this.cache = cache;
	}

	/**
	 * The vertex array of a layout with buffers bound.
	 * @param key what it is made of
	 * @return the OpenGL vertex array name (made if it is the first request of this key)
	 */
	int get(final VaoKey key) {
		final Integer known = this.arrays.get(key);
		if (known != null) {
			return known;
		}
		if (this.arrays.size() >= GlVertexArrays.MAX_ARRAYS) {
			final Iterator<Map.Entry<VaoKey, Integer>> oldest = this.arrays.entrySet().iterator();
			final Map.Entry<VaoKey, Integer> entry = oldest.next();
			oldest.remove();
			delete(entry.getValue());
		}
		final int name = create(key);
		this.arrays.put(key, name);
		return name;
	}

	private static int create(final VaoKey key) {
		final VertexLayout layout = key.layout();
		final int name = GL45C.glCreateVertexArrays();
		for (int i = 0; i < layout.bindings().size(); i++) {
			final VertexBinding binding = layout.bindings().get(i);
			if (key.buffers()[i] != 0) {
				GL45C.glVertexArrayVertexBuffer(name, binding.binding(), key.buffers()[i], key.offsets()[i], binding.stride());
			}
			GL45C.glVertexArrayBindingDivisor(name, binding.binding(), binding.perInstance() ? 1 : 0);
		}
		for (final VertexAttribute attribute : layout.attributes()) {
			final GlFormats.AttributeFormat format = GlFormats.attribute(attribute.format());
			GL45C.glEnableVertexArrayAttrib(name, attribute.location());
			if (format.integer()) {
				GL45C.glVertexArrayAttribIFormat(name, attribute.location(), format.size(), format.type(), attribute.offset());
			} else {
				GL45C.glVertexArrayAttribFormat(name, attribute.location(), format.size(), format.type(), format.normalized(), attribute.offset());
			}
			GL45C.glVertexArrayAttribBinding(name, attribute.location(), attribute.binding());
		}
		if (key.indexBuffer() != 0) {
			GL45C.glVertexArrayElementBuffer(name, key.indexBuffer());
		}
		return name;
	}

	private void delete(final int name) {
		this.cache.vertexArrayDeleted(name);
		GL30C.glDeleteVertexArrays(name);
	}

	/**
	 * Delete the vertex arrays that use a buffer which is going away.
	 * @param buffer the OpenGL buffer name
	 */
	void bufferDeleted(final int buffer) {
		final Iterator<Map.Entry<VaoKey, Integer>> iterator = this.arrays.entrySet().iterator();
		while (iterator.hasNext()) {
			final Map.Entry<VaoKey, Integer> entry = iterator.next();
			if (entry.getKey().uses(buffer)) {
				iterator.remove();
				delete(entry.getValue());
			}
		}
	}

	/**
	 * Number of vertex arrays made.
	 * @return the count
	 */
	int size() {
		return this.arrays.size();
	}

	/** Delete every vertex array (the device closes). */
	void clear() {
		for (final int name : this.arrays.values()) {
			delete(name);
		}
		this.arrays.clear();
	}
}
