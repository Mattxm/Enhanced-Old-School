#include "map_edge.glsl"

uniform vec2 fogFocalLength;
uniform vec3 fogWorldUp;
uniform vec2 fogYaw;
uniform vec4 fogEffectBounds;
uniform vec3 effectFogColor;
uniform vec3 effectSkyColor;
uniform float effectFogDepth;
uniform float effectFogOpacity;
uniform float effectSkyFadeDepth;

vec2 effectFogAmounts(ivec2 pixel, float distance) {
  if (effectFogDepth <= 0.0 || distance <= 0.0) return vec2(0.0);
  vec2 centered = vec2(pixel - sceneViewport.xy) + 0.5 - 0.5 * vec2(sceneViewport.zw);
  vec3 position = vec3(centered * vec2(1.0, -1.0) / fogFocalLength, 1.0) * distance;
  vec2 unpitched = vec2(position.x, fogWorldUp.z * position.y - fogWorldUp.y * position.z);
  vec2 mapPosition = vec2(dot(unpitched, vec2(fogYaw.x, -fogYaw.y)), dot(unpitched, fogYaw.yx));
  float edgeDistance = mapEdgeDistance(mapPosition, fogEffectBounds);
  float fog = (1.0 - smoothstep(0.0, effectFogDepth, edgeDistance)) * effectFogOpacity;
  float sky = effectSkyFadeDepth > 0.0 ? 1.0 - smoothstep(0.0, effectSkyFadeDepth, edgeDistance) : 0.0;
  return vec2(fog, sky);
}

vec3 fogContribution(ivec2 pixel, float distance) {
  vec2 amounts = effectFogAmounts(pixel, distance);
  return mix(effectFogColor * amounts.x, effectSkyColor, amounts.y);
}
