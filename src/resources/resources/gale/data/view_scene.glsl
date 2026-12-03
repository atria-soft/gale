// Set 0 of the 3D modules (ege, eMapRender, dementia): what changes once per view pass, declared once here so that
// every program of these modules has the same set 0 and keeps it bound from one pipeline to the next.
// Include it after the #version 450 line: #include "gale:view_scene.glsl"
// The Java side of this declaration is org.atriasoft.gale.render.shader.ViewScene: the build compares the two.
// Binding 0: the View block (a ring block: filled at each bindSet). Binding 1: the shadow maps of the cascades,
// sampled through a comparing sampler (SamplerDesc.SHADOW).
layout(set = 0, binding = 0, std140) uniform View {
	mat4 in_matrixProjection;
	mat4 in_matrixView;
	mat4 in_lightSpaceMatrix[12];
	float in_cascadeSplits[4];
	int in_shadowCasterCount;
	int in_cascadeCount;
	// PCF kernel half-size: 0 = hard (1x1), 1 = medium (3x3), 2 = soft (5x5)
	int in_pcfHalfKernel;
};
layout(set = 0, binding = 1) uniform sampler2DShadow in_shadowMap[12];
