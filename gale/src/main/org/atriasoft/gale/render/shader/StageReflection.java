package org.atriasoft.gale.render.shader;

import java.util.List;
import java.util.Objects;

import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.VertexInput;

/**
 * What the build knows of one stage: the content of a {@code X.vert.refl.json} file. Two stages make a
 * {@link org.atriasoft.gale.render.ProgramReflection} ({@link ProgramLinker}).
 * @param stage vertex or fragment
 * @param dialect NATIVE for every build output
 * @param source the source it was built from, as a resource path ({@code gale/data/sample/litShadow.vert})
 * @param sourceHash hash of the assembled source (the includes expanded) and of the format: when it is unchanged the stage is not built again
 * @param inputs the inputs of the stage, by location (the vertex attributes, or the varyings read by the fragment stage)
 * @param outputs the outputs of the stage, by location (the varyings written by the vertex stage, or the colours of the fragment stage)
 * @param sets the sets the stage uses, 0 to 2, with their GL slots
 * @param pushConstants the push constants block, null when the stage has none
 */
public record StageReflection(ShaderStage stage, ShaderDialect dialect, String source, String sourceHash,
		List<VertexInput> inputs, List<VertexInput> outputs, List<SetLayout> sets, BlockLayout pushConstants) {
	public StageReflection {
		Objects.requireNonNull(stage, "stage");
		Objects.requireNonNull(dialect, "dialect");
		Objects.requireNonNull(source, "source");
		Objects.requireNonNull(sourceHash, "sourceHash");
		inputs = List.copyOf(inputs);
		outputs = List.copyOf(outputs);
		sets = List.copyOf(sets);
	}
}
