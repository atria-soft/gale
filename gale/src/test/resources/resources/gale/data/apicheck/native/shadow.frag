#version 450
// Native twin of apicheck/shadow.frag: a depth texture compared with in_reference (sampler2DShadow); the reference is the
// Draw block of set 2.
layout(set = 1, binding = 0) uniform sampler2DShadow in_shadow;
layout(set = 2, binding = 0, std140) uniform Draw {
	float in_reference;
};

layout(location = 0) in vec2 io_uv;
layout(location = 0) out vec4 out_Color;

void main() {
	out_Color = vec4(vec3(texture(in_shadow, vec3(io_uv, in_reference))), 1.0);
}
