/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
#version 330

#include colorblind_mode
#include water_materials

uniform sampler2DArray textures;
uniform float brightness;
uniform float smoothBanding;
layout(std140) uniform uniforms {
  float cameraYaw;
  float cameraPitch;
  float cameraX;
  float cameraY;
  float cameraZ;
};
uniform int useFog;
uniform int fogDepth;
uniform vec4 fogBounds;
uniform vec4 fogColor;
uniform float fogOpacity;
uniform float skyFadeDepth;
uniform vec3 skyColor;
uniform float textureLightMode;
uniform bool lavaEnabled;
uniform bool lavaTerrainShading;
uniform float terrainShadowLift;
uniform float lavaTime;
uniform float lavaSize;
uniform float lavaMinSize;
uniform float lavaBandSpread;
uniform float lavaDarkSpotFrequency;
uniform float lavaBubbleCoverage;
uniform float lavaBrightness;
uniform vec3 lavaEdgeStyle; // crust width in world units, inner width in world units, fade
uniform float lavaEdgeSolidWorld;
uniform vec3 lavaEdgeCrustColor;
uniform vec3 lavaEdgeColor;
uniform int waterPass;
uniform ivec4 waterCopyBounds[4];
uniform int waterCopyCount;
uniform float waterOpacity;
uniform float waterBrightness;
uniform bool waterTerrainShading;
uniform float waterHighlightIntensity;
uniform vec4 waterRippleStyle; // Intensity, crest frequency, crest length, banding
uniform vec2 waterRippleSize;  // Sorted minimum and maximum packet size
uniform float waterRippleBandLayers;
uniform ivec2 waterRippleSides;
uniform float waterRippleMerge;
uniform float waterRippleHighlightSize;
// Crest width, spacing, intensity, and offshore reach in world units.
uniform float waterSmoothing;
uniform float waterOpaqueDepth;
uniform bool waterProfileTransmission;
uniform bool waterWhiteShoreline;
uniform bool waterBackdropDebug;
uniform vec3 shallowsStyle; // intensity, fade depth, horizontal reach
uniform int shallowsBands;
uniform uint waterlineTypes;
uniform vec3 shorelineStyle; // intensity, pixel width, softness
uniform sampler2D shorelineSegments;
uniform bool shorelineHasSegments;
uniform vec4 shorelineViewport; // center and half size in framebuffer pixels
uniform mat4 worldProj;
uniform mat4 entityProj;
uniform ivec3 base;
uniform float waterAnimationTime;
uniform vec2 waterOrigin;
uniform sampler2D waterBackdropColor;
uniform usampler2D waterBackdropSurface;
uniform vec2 waterDepthDecode;
uniform vec4 waterView;
uniform vec2 waterViewHorizontal;

in vec4 fColor;
noperspective centroid in float fHsl;
noperspective centroid in float fWaterTerrainLight;
flat in int fTextureId;
flat in uint fWaterRgb;
flat in uint fAoObjectType;
flat in int fWaterPaint;
in vec2 fWaterBlendUv;
in float fBankDistance;
in float fCoastalExposure;
flat in float fBankCurve;
flat in int fBankUpperTriangle;
flat in int fBankEdgeCurves;
in vec3 fBankBarycentric;
in vec3 fShorelineLocalPosition;
flat in int fShorelinePlane;
in vec2 fWaterPosition;
in float fLavaHeight;
in vec3 fWaterToEye;
in vec2 fUv;
in vec3 fSurfaceColorOffset;

layout(location = 0) out vec4 FragColor;
layout(location = 1) out uint AoSurface;

#include "hsl_to_rgb.glsl"
#include "water_surface.glsl"
#include "water_smoothing.glsl"
#include "roof_dither.glsl"
#include "map_edge.glsl"

// Triangular interpolation gives the angular mode continuous, faceted noise
// rather than snapping samples to a visible grid.
float lavaNoise(vec2 position) {
  ivec2 cell = ivec2(floor(position));
  vec2 f = fract(position);
  float a = waterNoiseCorner(cell & 255);
  float b = waterNoiseCorner((cell + ivec2(1, 0)) & 255);
  float c = waterNoiseCorner((cell + ivec2(0, 1)) & 255);
  float d = waterNoiseCorner((cell + ivec2(1, 1)) & 255);
  return f.x + f.y <= 1.0
    ? a + (b - a) * f.x + (c - a) * f.y
    : d + (c - d) * (1.0 - f.x) + (b - d) * (1.0 - f.y);
}

// Each cell produces a succession of short-lived blobs. Soft overlapping fields
// merge neighboring blobs, while warped coordinates break up circular outlines.
vec3 lavaBubbles(vec2 position) {
  if (lavaBubbleCoverage <= 0.0) return vec3(0.0);
  vec2 p = position / max(lavaSize, 1.0);
  float driftPhase = lavaTime * (6.28318530718 / 16.0);
  vec2 drift = vec2(cos(driftPhase), sin(driftPhase));
  vec2 warped = p + 0.30 * (vec2(
    lavaNoise(p * 0.55 + drift * 0.35),
    lavaNoise(p * 0.55 + drift * 0.35 + vec2(37.0, 91.0))) - 0.5);
  ivec2 cell = ivec2(floor(warped));
  float field = 0.0;
  float darkSpots = 0.0;
  float spotBands = 0.0;
  float spotEdge = max(max(fwidth(p.x), fwidth(p.y)) * 0.5, 0.001);
  for (int y = -1; y <= 1; ++y) {
    for (int x = -1; x <= 1; ++x) {
      ivec2 id = cell + ivec2(x, y);
      for (int layer = 0; layer < 2; ++layer) {
        float offset = waterNoiseCorner(id + ivec2(17, 73));
        float ageClock = lavaTime * 0.25 + offset + float(layer) * 0.5;
        float age = fract(ageClock);
        int generation = int(mod(floor(ageClock), 1024.0));
        ivec2 key = id + ivec2(generation * 37, generation * 71) + layer * ivec2(211, 307);
        if (lavaBubbleCoverage < 1.0 && waterNoiseCorner(key + ivec2(97, 193)) >= lavaBubbleCoverage) continue;
        float seed = waterNoiseCorner(key);
        float second = waterNoiseCorner(key + ivec2(137, 61));
        float direction = waterNoiseCorner(key + ivec2(43, 211)) * 6.28318530718;
        vec2 center = vec2(id) + vec2(0.16 + seed * 0.68, 0.16 + second * 0.68);
        center += vec2(cos(direction), sin(direction)) * (age - 0.5) * 0.40;
        center = clamp(center, vec2(id) + 0.1, vec2(id) + 0.9);
        float life = smoothstep(0.0, 0.25, age) * (1.0 - smoothstep(0.70, 1.0, age));
        float sizeVariation = waterNoiseCorner(key + ivec2(83, 149));
        float radius = mix(0.08, mix(0.9 * lavaMinSize / max(lavaSize, 1.0), 0.90, sizeVariation), life);
        vec2 relative = warped - center;
        mat2 rotation = mat2(cos(direction), -sin(direction), sin(direction), cos(direction));
        vec2 q = abs(rotation * relative);
        float angularDistance = max(q.y, q.x * 0.8660254 + q.y * 0.5);
        float distanceToCenter = angularDistance / radius;
        float blob = 1.0 - clamp((distanceToCenter - 0.15) / 0.85, 0.0, 1.0);
        // Adding neighboring fields lets their bands grow together and merge.
        field += blob * life * (layer == 0 ? 1.0 : 0.7);
        // Rare, short-lived dark crust spots travel with their parent bubble.
        float selected = 1.0 - step(lavaDarkSpotFrequency, waterNoiseCorner(key + ivec2(109, 233)));
        {
          // Follow the growing bubble while giving the spot its own gentle drift.
          float spotPhase = age * 6.28318530718 + seed * 6.28318530718;
          vec2 spotCenter = clamp(center + vec2(cos(spotPhase), sin(spotPhase)) * 0.12,
            vec2(id) + 0.1, vec2(id) + 0.9);
          // Unequal lengths on either side make varied, elongated polygons.
          vec2 spotRelative = rotation * (p - spotCenter);
          float shapeSeed = waterNoiseCorner(key + ivec2(59, 173));
          float forward = mix(1.0, 1.6, shapeSeed);
          float backward = mix(0.8, 1.25, second);
          vec2 spotOffset = abs(spotRelative);
          spotOffset.x /= spotRelative.x >= 0.0 ? forward : backward;
          float spotDistance = max(spotOffset.x, max(spotOffset.y, (spotOffset.x + spotOffset.y) * 0.72));
          float spotRadius = min(radius * mix(0.30, 0.45, sizeVariation), 64.0 / max(lavaSize, 1.0));
          // Keep the outer bands inside the neighboring-cell search range.
          spotRadius = min(spotRadius, 0.47 / max(forward, backward)) * life;
          float spot = 1.0 - smoothstep(spotRadius - spotEdge, spotRadius + spotEdge, spotDistance);
          darkSpots = max(darkSpots, selected * spot);
          // Expand the same polygon around the core to form moving color bands.
          float bandReach = max(spotRadius * 0.9, 0.001);
          float bandField = clamp(1.0 - (spotDistance - spotRadius) / bandReach, 0.0, 1.0);
          spotBands += selected * bandField * step(spotEdge, spotRadius);
        }
      }
    }
  }
  return clamp(vec3(field, darkSpots, spotBands), 0.0, 1.0);
}

// Keep bands distinct while still antialiasing their edges at a distance.
float lavaBands(float value) {
  float scaled = clamp(value, 0.0, 1.0) * 3.0;
  float footprint = fwidth(scaled);
  float edgeWidth = clamp(footprint * 0.5, 0.015, 0.45);
  float transition = smoothstep(0.5 - edgeWidth, 0.5 + edgeWidth, fract(scaled));
  float banded = clamp((floor(scaled) + transition) / 3.0, 0.0, 1.0);
  return mix(banded, clamp(value, 0.0, 1.0), smoothstep(0.5, 1.5, footprint));
}

#if COLORBLIND_MODE > 0
#include "colorblind.glsl"
#endif

float waterTransmission(float thickness) {
  if (!waterProfileTransmission) return 0.0;
  float remaining = 1.0 - smoothstep(0.0, waterOpaqueDepth, thickness);
  return (1.0 - waterOpacity) * remaining * remaining;
}

float waterViewDown(float y) {
  return waterView.z * (y - waterView.x) * waterView.y - waterView.w;
}

const vec2 waterSampleDirections[8] = vec2[8](vec2(1, 0), vec2(-1, 0), vec2(0, 1), vec2(0, -1),
  vec2(0.707, 0.707), vec2(-0.707, 0.707), vec2(0.707, -0.707), vec2(-0.707, -0.707));

float shorelineShallows(float pathLength, float facing, float distance, float reach) {
  float depthFade = 1.0 - smoothstep(0.0, shallowsStyle.y, pathLength);
  float across = distance / reach;
  float outerBand = 1.0 - smoothstep(0.65, 1.0, across);
  int innerBands = shallowsBands - 1;
  float outerWeight = 1.04 / float(shallowsBands);
  float reachFade = outerBand * outerWeight;
  for (int band = 0; band < innerBands; ++band) {
    float start = 0.25 + 0.40 * float(band) / float(innerBands);
    float end = start + 0.17 / float(innerBands);
    if (band == 0) {
      // At grazing angles, carry the first band into the next transition
      // so a flat strip does not separate the two bands.
      float nextStart = 0.25 + 0.40 / float(innerBands);
      float grazing = 1.0 - smoothstep(0.08, 0.32, facing);
      end = mix(end, nextStart + 0.03, grazing);
    }
    reachFade += (1.0 - smoothstep(start, end, across)) * (1.0 - outerWeight) / float(innerBands);
  }
  float grazingFade = mix(0.58, 1.0, smoothstep(0.0, 0.48, facing));
  return clamp(3.0 * shallowsStyle.x * (1.0 - waterOpacity) * depthFade * depthFade * reachFade * grazingFade, 0.0, 1.0);
}

vec4 shorelineTexel(int index) {
  return texelFetch(shorelineSegments, ivec2(index & 255, index >> 8), 0);
}

float straightBankDistance(out float weight) {
  weight = 0.0;
  if (!shorelineHasSegments) return 128.0;
  vec2 position = fShorelineLocalPosition.xz / 128.0;
  ivec2 tile = clamp(ivec2(floor(position)), ivec2(0), ivec2(7));
  int tileIndex = (fShorelinePlane * 8 + tile.x) * 8 + tile.y;
  ivec2 bank = ivec2(shorelineTexel(tileIndex).zw);
  int sides = bank.x;
  if (sides == 0) return 128.0;

  vec2 uv = clamp(position - vec2(tile), 0.0, 1.0);
  float x = min((sides & 1) != 0 ? uv.x : 1.0, (sides & 2) != 0 ? 1.0 - uv.x : 1.0);
  float z = min((sides & 4) != 0 ? uv.y : 1.0, (sides & 8) != 0 ? 1.0 - uv.y : 1.0);
  float distance = min(x, z) * 128.0;
  weight = 1.0 - smoothstep(96.0, 128.0, distance);
  int transitions = bank.y;
  if (transitions != 0) {
    float seamX = min((transitions & 1) != 0 ? uv.x : 1.0, (transitions & 2) != 0 ? 1.0 - uv.x : 1.0);
    float seamZ = min((transitions & 4) != 0 ? uv.y : 1.0, (transitions & 8) != 0 ? 1.0 - uv.y : 1.0);
    weight *= smoothstep(0.0, 0.25, min(seamX, seamZ));
  }
  return distance;
}

vec3 decodeBankColor(int sampleValue) {
  if (sampleValue < 2) return vec3(0.34, 0.37, 0.38);
  int material = sampleValue - 2;
  int textureLayer = (material >> 16) - 1;
  if (textureLayer >= 0) {
    if (textureLayer >= textureSize(textures, 0).z) return vec3(0.34, 0.37, 0.38);
    return pow(texelFetch(textures, ivec3(0, 0, textureLayer), 7).rgb, vec3(brightness));
  }
  // Untextured tile colors arrive with lightness baked in. Use a common
  // light level for the tint so shadows on the bank don't cross into the bands.
  return hslToRgb(vec3((material >> 10) & 63, (material >> 7) & 7, 48.0));
}

vec3 shorelineBankColor() {
  if (!shorelineHasSegments) return decodeBankColor(0);
  vec2 position = fShorelineLocalPosition.xz / 128.0;
  ivec2 tile = clamp(ivec2(floor(position)), ivec2(0), ivec2(7));
  vec2 uv = clamp(position - vec2(tile), 0.0, 1.0);
  int tileIndex = (fShorelinePlane * 8 + tile.x) * 8 + tile.y;
  ivec4 corners = ivec4(shorelineTexel(256 + tileIndex));
  if (all(equal(corners, ivec4(corners.x)))) return decodeBankColor(corners.x);
  return mix(mix(decodeBankColor(corners.x), decodeBankColor(corners.y), uv.x),
    mix(decodeBankColor(corners.z), decodeBankColor(corners.w), uv.x), uv.y);
}

bool isSwampWater() {
  // Swamp water uses either texture layer 25 or its untextured overlay color.
  return fTextureId == 26 || fWaterRgb == SWAMP_WATER_RGB;
}

vec3 neutralShorelineColor(vec3 bank) {
  float light = dot(bank, vec3(0.2126, 0.7152, 0.0722));
  float daylight = smoothstep(0.22, 0.62, light);

  // Include yellow-green grass in the extra brightness lift.
  float grass = smoothstep(-0.04, 0.04, bank.g - bank.r)
    * smoothstep(0.04, 0.15, bank.g - bank.b);

  // Lift well-lit banks, with extra contrast where green grass would turn dull gray.
  float neutral = mix(light, 1.0, (0.22 + 0.18 * grass) * daylight);
  return vec3(neutral * (isSwampWater() ? 0.92 : 1.0));
}

// A short, opaque tint across the lava near terrain, using the same edge
// segments as the waterline without sampling or revealing the ground beneath.
float lavaEdgeWorldDistance() {
  if (!shorelineHasSegments) return 100000.0;
  ivec2 tile = clamp(ivec2(floor(fShorelineLocalPosition.xz / 128.0)), ivec2(0), ivec2(7));
  ivec2 range = ivec2(shorelineTexel((fShorelinePlane * 8 + tile.x) * 8 + tile.y).xy);
  float nearest = 100000.0;
  for (int i = range.x; i < range.y; i += 2) {
    vec3 a = shorelineTexel(i).xyz;
    vec3 b = shorelineTexel(i + 1).xyz;
    vec2 edge = b.xz - a.xz;
    float along = clamp(dot(fShorelineLocalPosition.xz - a.xz, edge) / max(dot(edge, edge), 1e-6), 0.0, 1.0);
    vec3 gap = fShorelineLocalPosition - mix(a, b, along);
    if (abs(gap.y) <= 128.0) nearest = min(nearest, length(gap.xz));
  }
  return nearest;
}

float shorelineSegmentCoverage() {
  if (!shorelineHasSegments) return 0.0;
  ivec2 tile = clamp(ivec2(floor(fShorelineLocalPosition.xz / 128.0)), ivec2(0), ivec2(7));
  int tileIndex = (fShorelinePlane * 8 + tile.x) * 8 + tile.y;
  ivec2 range = ivec2(shorelineTexel(tileIndex).xy);
  float width = max(shorelineStyle.y, 1.0);
  float fadeEnd = width + 0.5;
  float nearest = fadeEnd * fadeEnd;
  for (int i = range.x; i < range.y; i += 2) {
    vec3 a = shorelineTexel(i).xyz;
    vec3 b = shorelineTexel(i + 1).xyz;
    // A shoreline on a separate vertical layer must not tint this surface.
    vec2 edge = b.xz - a.xz;
    float along = clamp(dot(fShorelineLocalPosition.xz - a.xz, edge) / dot(edge, edge), 0.0, 1.0);
    vec3 localGap = fShorelineLocalPosition - mix(a, b, along);
    if (abs(localGap.y) > 128.0 || dot(localGap.xz, localGap.xz) > 256.0 * 256.0) continue;

    vec4 from = worldProj * (entityProj * vec4(a + vec3(base), 1.0));
    vec4 to = worldProj * (entityProj * vec4(b + vec3(base), 1.0));
    // Clip a segment crossing the eye plane before perspective division.
    if (max(from.w, to.w) <= 1.0) continue;
    if (from.w < 1.0) from = mix(from, to, (1.0 - from.w) / (to.w - from.w));
    if (to.w < 1.0) to = mix(to, from, (1.0 - to.w) / (from.w - to.w));
    vec2 p = from.xy / from.w * shorelineViewport.zw;
    vec2 q = to.xy / to.w * shorelineViewport.zw;
    vec2 delta = q - p;
    vec2 relativePixel = gl_FragCoord.xy - shorelineViewport.xy - p;
    float t = clamp(dot(relativePixel, delta) / max(dot(delta, delta), 1e-6), 0.0, 1.0);
    vec2 gap = relativePixel - t * delta;
    nearest = min(nearest, dot(gap, gap));
  }
  float fadeStart = mix(width - 0.5, 0.0, shorelineStyle.z);
  return 1.0 - smoothstep(fadeStart, fadeEnd, sqrt(nearest));
}

float objectWaterline(ivec2 pixel, float surfaceDistance, uint surfaceTypes, float bankDistance, float existingEdge) {
  ivec2 size = textureSize(waterBackdropSurface, 0);
  int width = max(1, int(shorelineStyle.y));
  int searchWidth = width;
  int stride = (searchWidth + 2) / 3;
  float fadeEnd = float(width) + 0.5;
  float fadeStart = mix(float(width) - 0.5, 0.0, shorelineStyle.z);
  vec2 viewportCenter = vec2(waterViewHorizontal.x, waterView.x);
  vec2 inverseFocalLength = vec2(waterViewHorizontal.y, -waterView.y);
  vec2 surfaceRay = (gl_FragCoord.xy - viewportCenter) * inverseFocalLength;
  float waterHeight = surfaceDistance * waterViewDown(gl_FragCoord.y);
  float edge = existingEdge;
  for (int radius = 1; ; radius = min(radius + stride, searchWidth)) {
    float coverage = 1.0 - smoothstep(fadeStart, fadeEnd, float(radius) - 0.5);
    if (edge >= coverage) break;
    for (int i = 0; i < 8; ++i) {
      ivec2 neighbor = pixel + ivec2(round(waterSampleDirections[i] * float(radius)));
      if (any(lessThan(neighbor, ivec2(0))) || any(greaterThanEqual(neighbor, size))) continue;
      uint solid = texelFetch(waterBackdropSurface, neighbor, 0).r;
      uint type = solid & 15u;
      bool object = (surfaceTypes & (1u << type)) != 0u;
      if (!object || solid == 0u) continue;
      float depth = uintBitsToFloat(solid & 0xfffffff0u) - waterDepthDecode.x;
      if (depth <= 0.0) continue;
      float distance = waterDepthDecode.y / depth;
      vec2 neighborCenter = vec2(neighbor) + 0.5;
      float height = waterHeight - waterViewDown(neighborCenter.y) * distance;
      if (height < -5.0 || height >= 26.0) continue;
      vec2 neighborRay = (neighborCenter - viewportCenter) * inverseFocalLength;
      vec3 gap = vec3(neighborRay * distance - surfaceRay * surfaceDistance, distance - surfaceDistance);
      // Nearby pixels can project to terrain far from this water surface, especially at low angles.
      float horizontalSquared = max(dot(gap, gap) - height * height, 0.0);
      if (horizontalSquared >= 36.0 * 36.0) continue;
      float horizontal = sqrt(horizontalSquared);
      float proximity = (1.0 - smoothstep(12.0, 36.0, horizontal))
        * (1.0 - smoothstep(12.0, 26.0, height));
      if (proximity <= 0.0) continue;
      float contact = smoothstep(-1.0, 2.0, height) * (1.0 - smoothstep(10.0, 26.0, height));
      // Terrain contact is a fallback for shorelines whose geometry extends
      // up a wall. Fade it out where a real shoreline is already detected.
      float terrainFallback = type == 15u ? smoothstep(8.0, 32.0, bankDistance) : 1.0;
      edge = max(edge, contact * coverage * proximity * terrainFallback);
    }
    if (radius == searchWidth) break;
  }
  return edge;
}

float landContactCoverage(ivec2 pixel, float surfaceDistance, float reach) {
  ivec2 size = textureSize(waterBackdropSurface, 0);
  vec2 viewportCenter = vec2(waterViewHorizontal.x, waterView.x);
  vec2 inverseFocalLength = vec2(waterViewHorizontal.y, -waterView.y);
  vec2 surfaceRay = (gl_FragCoord.xy - viewportCenter) * inverseFocalLength;
  float waterHeight = surfaceDistance * waterViewDown(gl_FragCoord.y);
  float coverage = 0.0;
  for (int radius = 2; radius <= 24; radius += 10) {
    for (int i = 0; i < 8; ++i) {
      ivec2 neighbor = pixel + ivec2(round(waterSampleDirections[i] * float(radius)));
      if (any(lessThan(neighbor, ivec2(0))) || any(greaterThanEqual(neighbor, size))) continue;
      uint solid = texelFetch(waterBackdropSurface, neighbor, 0).r;
      if ((solid & 15u) != 15u) continue;
      float depth = uintBitsToFloat(solid & 0xfffffff0u) - waterDepthDecode.x;
      if (depth <= 0.0) continue;
      float distance = waterDepthDecode.y / depth;
      vec2 neighborCenter = vec2(neighbor) + 0.5;
      float height = waterHeight - waterViewDown(neighborCenter.y) * distance;
      // A sloped water face can meet terrain above or below the current water pixel.
      float heightWeight = 1.0 - smoothstep(4.0, 32.0, abs(height));
      if (heightWeight <= 0.0) continue;
      vec2 neighborRay = (neighborCenter - viewportCenter) * inverseFocalLength;
      vec3 gap = vec3(neighborRay * distance - surfaceRay * surfaceDistance, distance - surfaceDistance);
      float horizontalSquared = max(dot(gap, gap) - height * height, 0.0);
      if (horizontalSquared >= reach * reach) continue;
      float horizontal = sqrt(horizontalSquared);
      float weight = heightWeight * (1.0 - smoothstep(0.0, reach, horizontal))
        * (1.0 - smoothstep(6.0, 26.0, float(radius)));
      coverage += weight * weight;
    }
  }
  return 1.0 - exp(-0.7 * coverage);
}

void main() {
  bool waterTile = fAoObjectType == 14u && fBankDistance >= 0.0;
  if (waterPass != 0 && waterTile != (waterPass == 2)) discard;
  if (ditherRoof && discardRoofFragment()) discard;
  if (fAoObjectType == 13u) discard;
  bool lavaTerrain = lavaEnabled && fAoObjectType == 15u && (fTextureId == 32 || fTextureId == 57);
  bool lavaObject = lavaEnabled && fAoObjectType == 11u;
  bool lavaTile = lavaTerrain || lavaObject;
  float lavaEdgeWidth = lavaEdgeStyle.x + lavaEdgeStyle.y;
  float lavaEdgeDistance = lavaTerrain && lavaEdgeWidth > 0.0 ? lavaEdgeWorldDistance() : 100000.0;
  float lavaEdgeProximity = clamp(lavaEdgeDistance / max(lavaEdgeWidth, 1.0), 0.0, 1.0);
  vec4 c;

  if (fTextureId > 0 || lavaObject) {
    int textureIdx = lavaObject ? 31 : fTextureId - 1;

    // Stylized water keeps the vanilla palette without scrolling the original texture over its surface.
    vec4 textureColor = waterPass == 2
      ? texelFetch(textures, ivec3(0, 0, textureIdx), 7)
      : texture(textures, vec3(fUv, float(textureIdx)));
    if (lavaTile) {
      vec3 average = texelFetch(textures, ivec3(0, 0, textureIdx), 7).rgb;
      vec2 lavaPosition = fWaterPosition + waterOrigin;
      if (lavaObject) {
        // Project steep flow faces vertically so their surface does not collapse to a line.
        vec3 worldPosition = vec3(lavaPosition.x, fLavaHeight, lavaPosition.y);
        vec3 normal = abs(cross(dFdx(worldPosition), dFdy(worldPosition)));
        if (normal.y < max(normal.x, normal.z)) {
          lavaPosition = vec2(normal.x > normal.z ? worldPosition.z : worldPosition.x, worldPosition.y);
        }
      }
      vec3 bubbles = lavaBubbles(lavaPosition);
      vec2 detailPosition = lavaPosition / max(lavaSize, 1.0);
      float detailPhase = lavaTime * (6.28318530718 / 16.0);
      vec2 detailDrift = vec2(cos(detailPhase), sin(detailPhase));
      // Two independently moving broad fields merge with the smaller bubbles.
      vec2 broadPosition = detailPosition * 0.14;
      float broadPhase = lavaTime * (6.28318530718 / 32.0);
      vec2 broadDrift = vec2(cos(broadPhase), sin(broadPhase));
      float broadA = lavaNoise(broadPosition + broadDrift * 0.45);
      float broadB = lavaNoise(broadPosition * 1.3 - detailDrift * 0.35 + vec2(53.0, 27.0));
      float broadMix = broadA * 0.6 + broadB * 0.4;
      float broad = clamp((broadMix - 0.42) / 0.26, 0.0, 1.0);
      float spotEdgeFade = smoothstep(0.35, 0.8, lavaEdgeProximity);
      float surface = clamp(bubbles.x + broad * 0.30 * smoothstep(0.0, 0.15, lavaBubbleCoverage)
        + bubbles.z * spotEdgeFade * 0.6, 0.0, 1.0);
      float bands = lavaBands(pow(surface, lavaBandSpread));
      vec3 dark = average * vec3(0.68, 0.46, 0.30);
      vec3 bright = min(average * vec3(1.25, 1.12, 0.88), vec3(1.0));
      vec3 lavaColor = mix(bright, dark, bands);
      vec3 surfaceColor = mix(average, lavaColor, 0.75);
      // Keep the core opaque near banks; the lava edge shading is applied
      // afterward so it cools the spot without making its outline translucent.
      surfaceColor = mix(surfaceColor, dark * vec3(0.38, 0.28, 0.24), bubbles.y * 0.9);
      textureColor = vec4(surfaceColor, 1.0);
    }
    if (waterPass != 2 && !lavaTile && textureLod(textures, vec3(fUv, float(textureIdx)), 0.0).a < 1.0)
      discard;

    vec3 colorOffset = fSurfaceColorOffset;
    if (fWaterPaint != 0 && waterSmoothing > 0.0) {
      colorOffset = softenWaterBlend(fWaterBlendUv, colorOffset);
    }
    textureColor = vec4(clamp(textureColor.rgb + colorOffset, 0.0, 1.0), 1.f);

    textureColor = pow(textureColor, vec4(brightness, brightness, brightness, 1.f));

    // textured triangles hsl is a 7 bit lightness 2-126
    float light = fHsl / 127.f;
    // Custom water uses its own lighting and keeps the default base color in both texture modes.
    vec3 mul = waterPass == 2 || lavaTile ? vec3(0.75)
      : (1.f - textureLightMode) * vec3(light) + textureLightMode * fColor.rgb;
    c = textureColor * vec4(mul, fColor.a);
  } else if (waterPass == 2 && fWaterRgb != 0u) {
    if (fWaterRgb == 1u) {
      // Baxtorian Falls uses the same base color and lighting as the adjacent river.
      vec3 riverColor = texelFetch(textures, ivec3(0, 0, 1), 7).rgb;
      c = vec4(0.75 * pow(riverColor, vec3(brightness)), fColor.a);
    } else {
      vec3 rgb = vec3(fWaterRgb >> 16, (fWaterRgb >> 8) & 255u, fWaterRgb & 255u) / 255.0;
      c = vec4(pow(rgb, vec3(brightness)), fColor.a);
    }
  } else {
    // pick interpolated hsl or rgb depending on smooth banding setting
    vec3 hsl = vec3(int(fHsl) >> 10 & 63, int(fHsl) >> 7 & 7, int(fHsl) & 127);
    vec3 rgb = mix(fColor.rgb, hslToRgb(hsl), smoothBanding);
    vec3 blended = rgb;
    if (any(notEqual(fSurfaceColorOffset, vec3(0.0)))) {
      blended += fSurfaceColorOffset;
      bvec3 clipped = notEqual(blended, clamp(blended, 0.0, 1.0));
      if (any(clipped)) {
        // Reduce the entire chroma offset when a channel would clip, preserving luminance.
        vec3 headroom = mix(rgb, 1.0 - rgb, greaterThan(fSurfaceColorOffset, vec3(0.0)));
        vec3 limit = mix(vec3(1.0), headroom / max(abs(fSurfaceColorOffset), vec3(1e-8)), clipped);
        float scale = min(1.0, min(limit.r, min(limit.g, limit.b)));
        blended = rgb + fSurfaceColorOffset * scale;
      }
    }
    c = vec4(clamp(blended, 0.0, 1.0), fColor.a);
  }

  if (lavaTile) c.rgb = clamp(c.rgb * lavaBrightness, 0.0, 1.0);
  if (lavaTerrain && lavaEdgeWidth > 0.0) {
    // Widths are measured on the terrain; only antialiasing uses screen derivatives.
    float bandAA = max(fwidth(lavaEdgeDistance) * 0.5, 0.01);
    float innerBand = lavaEdgeStyle.x <= 0.0 ? 1.0
      : smoothstep(lavaEdgeStyle.x - bandAA, lavaEdgeStyle.x + bandAA, lavaEdgeDistance);
    float fadeStart = min(lavaEdgeSolidWorld, max(lavaEdgeWidth - 0.5, 0.0));
    // The fade setting moves the zero-opacity point, not the final opacity.
    float fadeEnd = mix(fadeStart + 0.5, lavaEdgeWidth, clamp(lavaEdgeStyle.z, 0.0, 1.0));
    float edgeFade = 1.0 - smoothstep(fadeStart, fadeEnd, lavaEdgeDistance);
    vec3 crust = lavaEdgeCrustColor * lavaBrightness;
    vec3 hotEdge = lavaEdgeColor * lavaBrightness;
    vec3 edgeColor = mix(crust, hotEdge, innerBand);
    c.rgb = mix(c.rgb, clamp(edgeColor, 0.0, 1.0), edgeFade);
  }

  if (lavaTerrain && lavaTerrainShading) {
    // Textured lava uses a 0-127 light value, so lift shadows toward its
    // normal unshaded light instead of using the untextured HSL thresholds.
    float terrainLight = clamp(fHsl / 127.0, 0.0, 1.0);
    float correctedLight = mix(terrainLight, max(terrainLight, 0.75), clamp(terrainShadowLift, 0.0, 1.0));
    c.rgb *= correctedLight / 0.75;
  }

#if COLORBLIND_MODE > 0
  c.rgb = colorblind(c.rgb);
#endif

  // Calculate the boundary distance per fragment so large triangles cannot
  // interpolate a clamped fog value into visible lines.
  float edgeDistance = mapEdgeDistance(fWaterPosition, fogBounds);
  float fogAmount = useFog != 0
    ? (1.0 - smoothstep(0.0, max(float(fogDepth) * 128.0, 1.0), edgeDistance)) * fogOpacity
    : 0.0;
  vec3 mixedColor = mix(c.rgb, fogColor.rgb, fogAmount);
  ivec2 pixel = ivec2(gl_FragCoord.xy);
  bool insideWaterCopy = false;
  if (waterPass == 3) {
    for (int i = 0; i < waterCopyCount; ++i) {
      ivec4 bounds = waterCopyBounds[i];
      if (all(greaterThanEqual(pixel, bounds.xy)) && all(lessThan(pixel, bounds.zw))) {
        insideWaterCopy = true;
        break;
      }
    }
  }
  if (waterPass == 2 || (waterPass == 3 && insideWaterCopy)) {
    uint backdrop = texelFetch(waterBackdropSurface, pixel, 0).r;
    uint backdropType = backdrop & 15u;
    float depth = uintBitsToFloat(backdrop & 0xfffffff0u) - waterDepthDecode.x;
    float surfaceDepth = waterDepthDecode.y / max(gl_FragCoord.z - waterDepthDecode.x, 1e-6);
    float viewDown = waterViewDown(gl_FragCoord.y);
    if (waterPass == 3) {
      if (backdropType == 14u && depth > gl_FragCoord.z - waterDepthDecode.x) {
        float thickness = (surfaceDepth - waterDepthDecode.y / depth) * viewDown;
        if (viewDown > 0.0) c.a *= waterTransmission(thickness);
      }
    } else {
      bool modelBehindWater = waterProfileTransmission && waterOpacity < 1.0 && (backdropType <= 10u || backdropType == 12u)
        && depth > 0.0 && depth < gl_FragCoord.z - waterDepthDecode.x && viewDown > 0.0;
      float modelTransmission = modelBehindWater
        ? waterTransmission((waterDepthDecode.y / depth - surfaceDepth) * viewDown) : 0.0;
      float viewDistance = max(length(fWaterToEye), 1.0);
      vec3 viewRay = -fWaterToEye / viewDistance;
      float facing = clamp(viewRay.y, 0.0, 1.0);
      vec2 tileUv = clamp(fWaterBlendUv, 0.0, 1.0);
      // Replace the piecewise-linear cross term with u*v for a bilinear tile.
      float linearTerm = fBankUpperTriangle != 0 ? tileUv.x + tileUv.y - 1.0 : 0.0;
      float correction = tileUv.x * tileUv.y - linearTerm;
      float bankDistance = max(0.0, fBankDistance + fBankCurve * correction);
      if (fWaterPaint == 0) {
        float ab = float(fBankEdgeCurves & 7) * 9.0;
        float bc = float((fBankEdgeCurves >> 3) & 7) * 9.0;
        float ca = float((fBankEdgeCurves >> 6) & 7) * 9.0;
        bankDistance += 4.0 * (ab * fBankBarycentric.x * fBankBarycentric.y
          + bc * fBankBarycentric.y * fBankBarycentric.z
          + ca * fBankBarycentric.z * fBankBarycentric.x);
      } else {
        float west = float(fBankEdgeCurves & 7) * 9.0;
        float east = float((fBankEdgeCurves >> 3) & 7) * 9.0;
        float south = float((fBankEdgeCurves >> 6) & 7) * 9.0;
        float north = float((fBankEdgeCurves >> 9) & 7) * 9.0;
        float edgeX = mix(west, east, tileUv.x) * 4.0 * tileUv.y * (1.0 - tileUv.y);
        float edgeY = mix(south, north, tileUv.y) * 4.0 * tileUv.x * (1.0 - tileUv.x);
        bankDistance += max(edgeX, edgeY);
      }
      float shorelineDistance = bankDistance;
      bankDistance = min(bankDistance, 256.0);
      // Distant grazing views already compress the shoreline through perspective.
      float distantGrazing = smoothstep(768.0, 3840.0, viewDistance) * (1.0 - smoothstep(0.05, 0.4, facing));
      float reach = shallowsStyle.z * (1.0 + 0.35 * distantGrazing);
      float incidence = mix(0.50, 1.0, facing) * (1.0 + 0.18 * distantGrazing);
      bool drawShallows = shallowsStyle.x > 0.0 && waterOpacity < 1.0;
      if (drawShallows) {
        float straightWeight;
        float straightDistance = straightBankDistance(straightWeight);
        if (straightWeight >= 1.0) {
          // Keep a constant band width along straight banks and their joins.
          bankDistance = straightDistance;
        } else {
          if (bankDistance > 0.0) {
            float contact = landContactCoverage(pixel, surfaceDepth, reach);
            bankDistance = min(bankDistance, reach * (1.0 - contact));
          }
          bankDistance = mix(bankDistance, straightDistance, straightWeight);
        }
      }
      // An inferred 30-degree bottom slope keeps the fade continuous across gaps.
      float pathLength = bankDistance * 0.57735 / incidence;
      float shallows = 0.0;
      if (drawShallows && bankDistance < reach) {
        shallows = shorelineShallows(pathLength, facing, bankDistance, reach);
      }
      if (waterBackdropDebug) {
        if (modelTransmission > 0.0) {
          mixedColor = vec3(0.1, 0.9, 1.0) * mix(0.4, 1.0, modelTransmission);
        } else {
          mixedColor = mix(vec3(0.55, 0.0, 0.55), vec3(0.12, 1.0, 0.15), shallows);
        }
      } else {
        vec2 waterPosition = fWaterPosition + waterOrigin;
        vec3 surface = waterSurfaceColor(c.rgb, waterPosition, fWaterToEye,
          waterAnimationTime, waterHighlightIntensity, fCoastalExposure);
        surface = mix(surface, c.rgb, shallows * 0.65);
        surface = clamp(surface * waterBrightness, 0.0, 1.0);
        if (waterTerrainShading) {
          // Match lava's dark tile correction: lift shadows toward unshaded
          // water while leaving brighter terrain lighting unchanged.
          float terrainLight = clamp(fWaterTerrainLight, 0.0, 2.0);
          float unshadedLight = fTextureId > 0 ? 0.75 : 1.0;
          float correctedLight = mix(terrainLight, max(terrainLight, unshadedLight),
            clamp(terrainShadowLift, 0.0, 1.0));
          surface = clamp(surface * (correctedLight / unshadedLight), 0.0, 1.0);
        }
        if (shallows > 0.0) {
          // Apply water lighting to the water itself. The bank tint has its own light level.
          vec2 bottomPosition = waterPosition + viewRay.xz * min(pathLength, reach);
          vec3 bottomTint = waterBottomTint(bottomPosition, neutralShorelineColor(shorelineBankColor()));
          surface = mix(surface, bottomTint, shallows);
        }
        mixedColor = mix(surface, fogColor.rgb, fogAmount);
        if (modelTransmission > 0.0) {
          vec3 bottom = texelFetch(waterBackdropColor, pixel, 0).rgb;
          mixedColor = mix(mixedColor, bottom, modelTransmission * (1.0 - fogAmount));
        }
        if (shorelineStyle.x > 0.0 && (waterWhiteShoreline || waterlineTypes != 0u)) {
        float edge = waterWhiteShoreline ? shorelineSegmentCoverage() : 0.0;
          uint contactTypes = waterlineTypes | (waterWhiteShoreline ? (1u << 15u) : 0u);
          if (contactTypes != 0u) {
            edge = objectWaterline(pixel, surfaceDepth, contactTypes, shorelineDistance, edge);
          }
          edge *= shorelineStyle.x;
          mixedColor = mix(mixedColor, vec3(1.0), edge * (1.0 - fogAmount));
        }
      }
      c.a = 1.0;
    }
  }
  if (skyFadeDepth > 0.0) {
    float skyFade = 1.0 - smoothstep(0.0, skyFadeDepth, edgeDistance);
    mixedColor = mix(mixedColor, skyColor, skyFade);
  }
  FragColor = vec4(mixedColor, c.a);
  // Store type and depth in the same integer sample so MSAA resolves them together.
  AoSurface = (floatBitsToUint(gl_FragCoord.z) & 0xfffffff0u) | (fAoObjectType == 11u ? 8u : fAoObjectType);
}
