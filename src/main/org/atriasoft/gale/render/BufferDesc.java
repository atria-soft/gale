package org.atriasoft.gale.render;

import java.util.Objects;
import java.util.Set;

/**
 * Description of a buffer.
 * @param label name shown by the debug tools
 * @param size size in bytes
 * @param usage what the buffer is used for, not empty
 * @param update STATIC or DYNAMIC
 */
public record BufferDesc(String label, long size, Set<BufferUsage> usage, BufferUpdate update) {
	public BufferDesc {
		Objects.requireNonNull(label, "label");
		Objects.requireNonNull(update, "update");
		if (size <= 0) {
			throw new IllegalArgumentException("buffer " + label + ": size must be positive, got " + size);
		}
		if (usage.isEmpty()) {
			throw new IllegalArgumentException("buffer " + label + ": usage is empty");
		}
		usage = Set.copyOf(usage);
	}
}
