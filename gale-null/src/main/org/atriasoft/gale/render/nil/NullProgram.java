package org.atriasoft.gale.render.nil;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.UniformRef;

/** A program of the null device: only its reflection. */
final class NullProgram extends NullObject implements ShaderProgram {
	private final ProgramReflection reflection;
	private final Map<String, UniformRef> resolved = new ConcurrentHashMap<>();

	NullProgram(final NullDevice owner, final String label, final ProgramReflection reflection) {
		super(owner, label);
		this.reflection = reflection;
	}

	@Override
	public ProgramReflection reflection() {
		return this.reflection;
	}

	@Override
	public UniformRef uniform(final String name) {
		return this.resolved.computeIfAbsent(name, this.reflection::uniform);
	}
}
