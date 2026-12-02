#version 330

#include "ao_surface.glsl"
#include "effect_fog.glsl"

uniform vec2 focalLength;
uniform vec3 worldUp;
uniform float rimStrength;
uniform float rimActorStrength;
uniform int rimWidth;
uniform float rimTerrainGap;

out vec4 FragColor;

const ivec2 DIRECTIONS[4] = ivec2[4](ivec2(0, 1), ivec2(-1, 0), ivec2(0, -1), ivec2(1, 0));
const vec4 LIGHT_WEIGHTS = vec4(1.0, 0.77, 0.27, 0.36);
const uint GROUND_DECORATION = 4u;
const float TILE_SIZE = 128.0;

vec3 viewPosition(ivec2 pixel, float depth) {
  vec2 centered = vec2(pixel - sceneViewport.xy) + 0.5 - 0.5 * vec2(sceneViewport.zw);
  return vec3(centered * vec2(1.0, -1.0) / focalLength, 1.0) * depth;
}

float terrainBackdropWeight(ivec2 frontPixel, ivec2 backPixel, float front, float back, bool water) {
  vec3 delta = viewPosition(frontPixel, front) - viewPosition(backPixel, back);
  float height = dot(delta, worldUp);
  float horizontal = length(delta - worldUp * height);
  // A steep tile can have a large depth jump even when the two surfaces are close on the map.
  float gap = smoothstep(rimTerrainGap, rimTerrainGap + 1.0, horizontal / TILE_SIZE);
  return water ? gap * smoothstep(6.0, 24.0, height) : gap;
}

float depthBreak(ivec2 frontPixel, ivec2 direction, uint type, float front, uint surface,
  float expected, float threshold) {
  uint backType = typeOf(surface);
  float back = distanceOf(surface);
  bool land = type == LAND_RECEIVER;
  // Sparse ground decorations do not represent the terrain behind a tile.
  if (land && backType == GROUND_DECORATION) return 0.0;
  // Depthless sky is behind the scene. Actors and unclassified geometry can still be in front of the land.
  if (land && backType != WATER && isBackgroundType(backType) && back > 0.0) return 0.0;
  if (back == 0.0) return 1.0;
  float edge = smoothstep(threshold, 3.0 * threshold, back - expected);
  if (land && backType == WATER && edge > 0.0) {
    return edge * terrainBackdropWeight(frontPixel, frontPixel + direction, front, back, true);
  }
  if (edge == 0.0 || backType != type) return edge;

  // A connected crease can have a large one-sided depth change at a grazing angle.
  // Continue the far plane back to the last foreground pixel and look for a gap there too.
  uint fartherSurface = surfaceAt(frontPixel + 2 * direction);
  float farther = distanceOf(fartherSurface);
  if (typeOf(fartherSurface) == backType && farther > 0.0) {
    float separation = (1.0 / front - (2.0 / back - 1.0 / farther)) * front * front;
    edge *= smoothstep(0.25 * threshold, threshold, separation);
  }

  if (land && edge > 0.0) {
    edge *= terrainBackdropWeight(frontPixel, frontPixel + direction, front, back, false);
  }
  return edge;
}

bool supportsSilhouette(ivec2 pixel, uint type, float center, float tolerance) {
  uint sampleSurface = surfaceAt(pixel);
  return typeOf(sampleSurface) == type && abs(distanceOf(sampleSurface) - center) < tolerance;
}

void main() {
  ivec2 pixel = ivec2(gl_FragCoord.xy);
  uint surface = surfaceAt(pixel);
  uint type = typeOf(surface);
  bool actor = type == PLAYER || type == NPC;
  if (!actor && (isBackgroundType(type) || type == GROUND_DECORATION)) discard;
  float strength = actor ? rimActorStrength : rimStrength;
  if (strength <= 0.0) discard;

  float center = distanceOf(surface);
  if (center <= 0.0) discard;
  vec2 fog = effectFogAmounts(pixel, center);
  float visibility = (1.0 - fog.x) * (1.0 - fog.y);
  if (visibility <= 0.0) discard;

  bool land = type == LAND_RECEIVER;
  float unitsPerPixel = center / max(min(focalLength.x, focalLength.y), 1.0);
  float threshold = max(land ? 16.0 : 7.0, unitsPerPixel * (land ? 4.0 : 2.5));
  int sampleWidth = max(1, rimWidth);
  int margin = 3 * sampleWidth;
  // Leave room for the far-side sample without treating the viewport edge as a silhouette.
  ivec2 lower = max(sceneViewport.xy, ivec2(0)) + margin;
  ivec2 upper = min(sceneViewport.xy + sceneViewport.zw, textureSize(sceneSurface, 0)) - margin;
  if (any(lessThan(pixel, lower)) || any(greaterThanEqual(pixel, upper))) discard;

  float light = 0.0;
  for (int i = 0; i < 4; ++i) {
    ivec2 axis = DIRECTIONS[i];
    ivec2 direction = axis * sampleWidth;
    uint nearSurface = surfaceAt(pixel + direction);
    float nearDepth = distanceOf(nearSurface);
    uint inside = surfaceAt(pixel - direction);
    float insideDepth = distanceOf(inside);
    if (typeOf(inside) != type || insideDepth == 0.0 || abs(insideDepth - center) > threshold) {
      // A steep silhouette may have usable neighbors along the contour but none directly inward.
      if (nearSurface == 0u || typeOf(nearSurface) == WATER || (actor && typeOf(nearSurface) != type)) {
        ivec2 along = ivec2(-axis.y, axis.x);
        if (typeOf(inside) == type || supportsSilhouette(pixel + along, type, center, 2.0 * threshold) ||
            supportsSilhouette(pixel - along, type, center, 2.0 * threshold)) {
          float edge = depthBreak(pixel, direction, type, center, nearSurface, center, threshold);
          light = max(light, 0.8 * edge * LIGHT_WEIGHTS[i]);
        }
      }
      continue;
    }

    // Reciprocal depth is linear across a planar face. Continue its slope before testing for a silhouette.
    float slope = 1.0 / center - 1.0 / insideDepth;
    float expectedNear = 1.0 / max(1.0 / center + slope, 0.5 / center);
    float edge = depthBreak(pixel, direction, type, center, nearSurface, expectedNear, threshold);
    if (edge == 0.0 && typeOf(nearSurface) == type && nearDepth > 0.0 && abs(nearDepth - expectedNear) < threshold) {
      float expectedFar = 1.0 / max(1.0 / center + 2.0 * slope, 0.5 / center);
      edge = 0.35 * depthBreak(pixel + direction, direction, type, nearDepth,
        surfaceAt(pixel + 2 * direction), expectedFar, threshold);
    }
    light = max(light, edge * LIGHT_WEIGHTS[i]);
  }

  FragColor = vec4(vec3(0.27 * strength * light * visibility), 0.0);
}
