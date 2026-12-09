#version 450
// Native twin of apicheck/textured.frag.
layout(set = 1, binding = 0) uniform sampler2D in_texture;

layout(location = 0) in vec2 io_uv;
layout(location = 0) out vec4 out_Color;

void main() {
	out_Color = texture(in_texture, io_uv);
}
