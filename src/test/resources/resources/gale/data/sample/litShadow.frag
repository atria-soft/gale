#version 450
// Fragment stage of the sample pair: set 0 shadow maps, set 1 material (2D, array and cube textures + a static block),
// set 2 per-draw block with a struct array, push constants.
#include "gale:view_scene.glsl"
#include "gale:sample/litShadowPush.glsl"

struct Light {
	vec3 color;
	vec3 position;
	vec3 attenuation;
	vec3 direction;
	float cutoffCos;
	float cutoffCosInner;
	float range;
};

layout(set = 1, binding = 0) uniform sampler2D in_textureBase;
layout(set = 1, binding = 1) uniform samplerCube in_environment;
layout(set = 1, binding = 2) uniform sampler2DArray in_atlas;
layout(set = 1, binding = 3, std140) uniform Material {
	vec4 in_ambient;
	vec4 in_diffuse;
};
layout(set = 2, binding = 0, std140) uniform Draw {
	Light in_lights[8];
	int in_sunCount;
	int in_lightCount;
};

layout(location = 0) in vec2 io_texCoord;
layout(location = 1) in vec3 io_normal;
layout(location = 2) in vec4 io_lightSpace;

layout(location = 0) out vec4 out_Color;

void main() {
	vec3 projected = io_lightSpace.xyz / io_lightSpace.w;
	int cascade = clamp(in_cascadeCount - 1, 0, 11);
	float lit = texture(in_shadowMap[cascade], vec3(projected.xy * 0.5 + 0.5, projected.z));
	vec3 normal = normalize(io_normal);
	vec3 light = in_ambient.rgb;
	for (int i = 0; i < in_sunCount + in_lightCount && i < 8; i++) {
		light += in_lights[i].color * max(dot(normal, -in_lights[i].direction), 0.0) * in_lights[i].range * in_weights[i & 3];
	}
	vec4 base = texture(in_textureBase, io_texCoord) + texture(in_atlas, vec3(io_texCoord, 1.0));
	vec3 sky = texture(in_environment, normal).rgb * in_cascadeSplits[0];
	out_Color = vec4(base.rgb * in_diffuse.rgb * light * lit + sky, base.a) * in_colors;
}
