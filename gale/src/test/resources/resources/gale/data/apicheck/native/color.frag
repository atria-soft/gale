#version 450
// Native twin of apicheck/color.frag.
layout(location = 0) in vec4 io_color;
layout(location = 0) out vec4 out_Color;

void main() {
	out_Color = io_color;
}
