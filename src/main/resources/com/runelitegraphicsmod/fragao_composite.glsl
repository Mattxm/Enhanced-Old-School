#version 330

#include "ao_surface.glsl"
#include "effect_fog.glsl"

uniform usampler2D rawOcclusion;
uniform uint sourceTypes;
uniform float softness;
uniform float strength;

out vec4 FragColor;

const ivec2 FILTER_TAPS[8] = ivec2[8](
  ivec2(-1, -1), ivec2(0, -1), ivec2(1, -1),
  ivec2(-1, 0), ivec2(1, 0),
  ivec2(-1, 1), ivec2(0, 1), ivec2(1, 1)
);

void main() {
  ivec2 pixel = ivec2(gl_FragCoord.xy);
  ivec4 bounds = surfaceBounds();
  uint surface = surfaceAt(pixel, bounds, false);
  uint receiver = typeOf(surface);
  if (!participatesInOcclusion(receiver, sourceTypes)) {
    discard;
  }
  float occlusion = float(texelFetch(rawOcclusion, pixel, 0).r);
  float blend = softness;
  if (blend > 0.0) {
    int stride = 1 + int(round(blend * 2.0));
    bool interior = insideSurface(pixel, bounds, stride);
    uint samples[8];
    uint anyOcclusion = uint(occlusion);
    for (int i = 0; i < 8; ++i) {
      ivec2 tap = pixel + FILTER_TAPS[i] * stride;
      samples[i] = 0u;
      if (interior || insideSurface(tap, bounds, 0)) {
        samples[i] = texelFetch(rawOcclusion, tap, 0).r;
      }
      anyOcclusion |= samples[i];
    }
    // Empty neighborhoods cannot change the destination, regardless of the depth weights.
    if (anyOcclusion == 0u) discard;

    float centerDepth = distanceOf(surface);
    float total = 4.0;
    float filtered = 4.0 * occlusion;
    for (int i = 0; i < 8; ++i) {
      uint neighbor = surfaceAt(pixel + FILTER_TAPS[i] * stride, bounds, interior);
      if (typeOf(neighbor) != receiver) continue;
      float depthDifference = abs(distanceOf(neighbor) - centerDepth);
      if (depthDifference >= 10.0) continue;
      float weight = 1.0 - smoothstep(2.0, 10.0, depthDifference);
      filtered += float(samples[i]) * weight;
      total += weight;
    }
    occlusion = mix(occlusion, filtered / total, blend);
  }

  // Zero occlusion leaves the destination color intact with the multiply blend.
  if (occlusion == 0.0) discard;
  // An MSAA pixel can mix water with land or an object. Keep the effect inside eligible surfaces.
  bool interior = insideSurface(pixel, bounds, 1);
  if (isBackgroundType(typeOf(surfaceAt(pixel + ivec2(1, 0), bounds, interior))) ||
      isBackgroundType(typeOf(surfaceAt(pixel - ivec2(1, 0), bounds, interior))) ||
      isBackgroundType(typeOf(surfaceAt(pixel + ivec2(0, 1), bounds, interior))) ||
      isBackgroundType(typeOf(surfaceAt(pixel - ivec2(0, 1), bounds, interior)))) {
    discard;
  }
  float amount = occlusion * (0.65 / 255.0) * strength;
  FragColor = vec4(fogContribution(pixel, distanceOf(surface)) * amount, amount);
}
