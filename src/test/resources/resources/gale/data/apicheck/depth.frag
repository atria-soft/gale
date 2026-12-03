#version 400 core
// a depth texture shown in grey (no comparison)
uniform sampler2D in_texture;
in vec2 io_uv;
out vec4 out_Color;

void main(void) {
	out_Color = vec4(vec3(texture(in_texture, io_uv).r), 1.0);
}
