#version 450
// Native twin of apicheck/depth.frag: a depth texture shown in grey (no comparison).
layout(set = 1, binding = 0) uniform sampler2D in_texture;

layout(location = 0) in vec2 io_uv;
layout(location = 0) out vec4 out_Color;

void main() {
	out_Color = vec4(vec3(texture(in_texture, io_uv).r), 1.0);
}
