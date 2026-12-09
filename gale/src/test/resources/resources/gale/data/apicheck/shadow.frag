#version 400 core
// a depth texture compared with in_reference (sampler2DShadow)
uniform sampler2DShadow in_shadow;
uniform float in_reference;
in vec2 io_uv;
out vec4 out_Color;

void main(void) {
	out_Color = vec4(vec3(texture(in_shadow, vec3(io_uv, in_reference))), 1.0);
}
