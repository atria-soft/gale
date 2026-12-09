#version 450
// Sample of a native shader pair of gale (set 0 view, push constants): used by the tests of the shader chain and by
// the render API check. Its reflection is committed as a test fixture (src/test/resources/.../sample).
#include "gale:view_scene.glsl"
#include "gale:sample/litShadowPush.glsl"

layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_texCoord;
layout(location = 2) in vec3 in_normal;

layout(location = 0) out vec2 io_texCoord;
layout(location = 1) out vec3 io_normal;
layout(location = 2) out vec4 io_lightSpace;

void main() {
	vec4 world = in_matrixTransformation * vec4(in_position, 1.0);
	gl_Position = in_matrixProjection * in_matrixView * world;
	io_texCoord = in_texCoord;
	io_normal = mat3(in_matrixTransformation) * in_normal;
	io_lightSpace = in_lightSpaceMatrix[0] * world;
}
