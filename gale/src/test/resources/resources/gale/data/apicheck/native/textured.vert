#version 450
// Native twin of apicheck/textured.vert: a textured rectangle, see color.vert for in_depthMap.
layout(push_constant, std430) uniform Push {
	vec2 in_depthMap;
};

layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_extureCoords;

layout(location = 0) out vec2 io_uv;

void main() {
	gl_Position = vec4(in_position.xy, in_position.z * in_depthMap.x + in_depthMap.y, 1.0);
	io_uv = in_extureCoords;
}
