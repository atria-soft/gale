// The push constants of the sample program: declared once, included by both stages (a block must be identical in the
// stages that declare it). std430, 96 bytes: a transformation, a colour and four weights (a float array: stride 4).
layout(push_constant, std430) uniform Push {
	mat4 in_matrixTransformation;
	vec4 in_colors;
	float in_weights[4];
};
