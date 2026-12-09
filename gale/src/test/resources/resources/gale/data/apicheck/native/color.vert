#version 450
// Native twin of apicheck/color.vert (render-api-check): a flat colour. in_depthMap is a push constant (a window depth of
// z * x + y: the render API takes [0, 1] as it is, so the grid pushes (1, 0)); in_tint is the Draw block of set 2.
layout(push_constant, std430) uniform Push {
	vec2 in_depthMap;
};
layout(set = 2, binding = 0, std140) uniform Draw {
	vec4 in_tint;
};

layout(location = 0) in vec3 in_position;
layout(location = 3) in vec4 in_colors;

layout(location = 0) out vec4 io_color;

void main() {
	gl_Position = vec4(in_position.xy, in_position.z * in_depthMap.x + in_depthMap.y, 1.0);
	io_color = in_colors * in_tint;
}
