#version 450
// Native twin of apicheck/depthOnly.frag: the fragment stage of a depth-only pass. It writes no colour, so a Vulkan pass with
// no colour attachment has no unused output (color.frag in such a pass makes the validation layer warn at each draw).

void main() {
}
