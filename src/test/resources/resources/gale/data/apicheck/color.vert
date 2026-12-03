#version 400 core
// render-api-check: a flat colour; the depth goes through in_depthMap so that the facade ([-1, 1]) and the render API
// ([0, 1]) write the same window depth: z * 2 - 1 for the facade, z for the API.
layout (location = 0) in vec3 in_position;
layout (location = 3) in vec4 in_colors;
uniform vec2 in_depthMap;
uniform vec4 in_tint;
out vec4 io_color;

void main(void) {
	gl_Position = vec4(in_position.xy, in_position.z * in_depthMap.x + in_depthMap.y, 1.0);
	io_color = in_colors * in_tint;
}
