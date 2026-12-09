#version 400 core
uniform sampler2D in_texture;
in vec2 io_uv;
out vec4 out_Color;

void main(void) {
	out_Color = texture(in_texture, io_uv);
}
