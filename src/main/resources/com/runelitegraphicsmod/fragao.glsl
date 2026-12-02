#version 330

#include "ao_surface.glsl"

uniform vec2 focalLength;
uniform uint sourceTypes;

out uint Occlusion;

const float CONTACT_RADIUS = 56.0;
const vec2 DIRECTIONS[8] = vec2[8](
  vec2(1, 0), vec2(0, 1), vec2(-1, 0), vec2(0, -1),
  vec2(0.7071, 0.7071), vec2(-0.7071, 0.7071),
  vec2(-0.7071, -0.7071), vec2(0.7071, -0.7071)
);

vec3 positionAt(ivec2 pixel, float distance) {
  vec2 fromCenter = vec2(pixel - sceneViewport.xy) + 0.5 - 0.5 * vec2(sceneViewport.zw);
  return vec3(fromCenter / focalLength, 1.0) * distance;
}

vec3 tangent(ivec2 pixel, ivec2 step, vec3 center, uint receiver, ivec4 bounds, bool interior) {
  uint forwardSurface = surfaceAt(pixel + step, bounds, interior);
  uint backSurface = surfaceAt(pixel - step, bounds, interior);
  float forward = typeOf(forwardSurface) == receiver ? distanceOf(forwardSurface) : 0.0;
  float back = typeOf(backSurface) == receiver ? distanceOf(backSurface) : 0.0;
  if (abs(forward - center.z) > 12.0) forward = 0.0;
  if (abs(back - center.z) > 12.0) back = 0.0;
  if (forward > 0.0 && (back == 0.0 || abs(forward - center.z) <= abs(back - center.z))) {
    return positionAt(pixel + step, forward) - center;
  }
  return center - positionAt(pixel - step, back > 0.0 ? back : center.z);
}

float sampleOcclusion(ivec2 pixel, vec3 center, vec3 normal, ivec4 bounds, bool interior) {
  uint surface = surfaceAt(pixel, bounds, interior);
  if (!participatesInOcclusion(typeOf(surface), sourceTypes)) {
    return 0.0;
  }
  float distance = distanceOf(surface);
  if (distance == 0.0 || abs(distance - center.z) >= CONTACT_RADIUS) {
    return 0.0;
  }

  vec3 delta = positionAt(pixel, distance) - center;
  float aboveSurface = dot(normal, delta);
  // These samples are below the horizon and would contribute zero.
  if (aboveSurface <= 2.5) return 0.0;
  float separation = length(delta);
  float horizon = smoothstep(0.05, 0.75, (aboveSurface - 2.5) / max(separation, 1.0));
  return horizon * (1.0 - smoothstep(0.0, CONTACT_RADIUS, separation));
}

void main() {
  ivec2 pixel = ivec2(gl_FragCoord.xy);
  ivec4 bounds = surfaceBounds();
  uint surface = surfaceAt(pixel, bounds, false);
  uint receiver = typeOf(surface);
  if (!participatesInOcclusion(receiver, sourceTypes)) discard;
  float distance = distanceOf(surface);
  if (distance == 0.0) discard;

  vec3 center = positionAt(pixel, distance);
  vec2 radius = CONTACT_RADIUS * focalLength / distance;
  float coverage = smoothstep(2.0, 5.0, min(radius.x, radius.y));
  if (coverage == 0.0) {
    discard;
  }
  radius = min(radius, vec2(22.0));
  // The outer ring is the furthest possible fetch. Check its bounds once per pixel.
  bool interior = insideSurface(pixel, bounds, int(ceil(0.75 * max(radius.x, radius.y))));

  vec3 normal = normalize(cross(tangent(pixel, ivec2(1, 0), center, receiver, bounds, interior),
    tangent(pixel, ivec2(0, 1), center, receiver, bounds, interior)));
  if (dot(normal, center) > 0.0) {
    normal = -normal;
  }

  float occlusion = 0.0;
  for (int i = 0; i < 8; i++) {
    vec2 offset = DIRECTIONS[i] * radius;
    float inner = sampleOcclusion(pixel + ivec2(round(offset * 0.35)), center, normal, bounds, interior);
    float outer = sampleOcclusion(pixel + ivec2(round(offset * 0.75)), center, normal, bounds, interior);
    // Favor sustained contact over isolated hits from thin geometry.
    occlusion += 0.65 * max(inner, outer) + 0.35 * min(inner, outer);
  }

  uint contact = uint(round(clamp((occlusion / 8.0) * coverage, 0.0, 1.0) * 255.0));
  if (contact == 0u) discard;
  Occlusion = contact;
}
