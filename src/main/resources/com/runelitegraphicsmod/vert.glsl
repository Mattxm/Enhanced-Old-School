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

#include texture_config

// smallest unit of the texture which can be moved per tick. textures are all
// 128x128px - so this is equivalent to +1px
#define TEXTURE_ANIM_UNIT (1.0f / 128.0f)

#define TILE_SIZE 128.f


layout(location = 0) in vec4 vertf;
layout(location = 1) in int abhsl;
layout(location = 2) in ivec4 tex;

layout(std140) uniform uniforms {
  float cameraYaw;
  float cameraPitch;
  float cameraX;
  float cameraY;
  float cameraZ;
};

uniform mat4 worldProj;
uniform mat4 entityProj;
uniform ivec4 entityTint;
uniform float brightness; // Used by RuneLite's hsl_to_rgb.glsl include.
uniform float terrainShadowLift;
uniform float landSmoothing;
uniform float waterSmoothing;
uniform sampler2DArray textures;
uniform ivec3 base;
uniform int tick;
uniform vec2 textureAnimations[TEXTURE_COUNT];

out vec4 fColor;
noperspective centroid out float fHsl;
noperspective centroid out float fWaterTerrainLight;
flat out int fTextureId;
flat out uint fWaterRgb;
flat out uint fAoObjectType;
flat out int fWaterPaint;
out vec2 fWaterBlendUv;
out float fBankDistance;
out float fCoastalExposure;
flat out float fBankCurve;
flat out int fBankUpperTriangle;
flat out int fBankEdgeCurves;
out vec3 fBankBarycentric;
out vec3 fShorelineLocalPosition;
flat out int fShorelinePlane;
out vec2 fWaterPosition;
out float fLavaHeight;
out vec3 fWaterToEye;
out vec2 fUv;
out vec3 fSurfaceColorOffset;

#include "hsl_to_rgb.glsl"

void main() {
  vec4 vert = vec4(vertf.xyz + base, 1);
  fAoObjectType = uint((tex.x >> 12) & 0xf);
  // The dynamic-model VAO supplies xyz only, so OpenGL fills in w with 1.
  bool waterVertex = fAoObjectType == 14u && vertf.w > 1.0;
  bool lavaVertex = fAoObjectType == 15u && ((tex.x & 4095) == 32 || (tex.x & 4095) == 57);
  int waterData = waterVertex ? int(vertf.w) : 0;
  // Match the packed paint flag and shoreline distance marker from the scene uploader.
  fWaterPaint = (waterData >> 10) & 1;
  fBankDistance = float((waterData & 1023) - 8);
  fCoastalExposure = float((waterData >> 11) & 3) / 3.0;
  float a = waterVertex ? 0.0 : float(abhsl >> 24 & 0xff) / 255.f;
  int bias = waterVertex ? 0 : (abhsl >> 16) & 0xff;

  vec3 hsl = vec3(abhsl >> 10 & 63, abhsl >> 7 & 7, abhsl & 127);
  int textureId = tex.x & 0xfff;
  int terrainColor = tex.w & 0xffff;
  fWaterRgb = waterVertex && textureId == 0 ? (uint(abhsl) & 0x00ff0000u) | uint(terrainColor) : 0u;
  float originalLightness = hsl.z;
  // Textured water stores a 0-127 light value; untextured water stores
  // packed HSL, whose unshaded midpoint is approximately 64.
  fWaterTerrainLight = textureId > 0 ? float(abhsl & 0xffff) / 127.0 : originalLightness / 64.0;
  float shadeDifference = float(terrainColor & 127) - originalLightness;
  float landStrength = clamp(landSmoothing, 0.0, 1.0);
  landStrength *= 1.25 - 0.25 * landStrength;
  // Values 256–383 in a textured vertex encode a same-material lighting sample.
  bool texturedLand = !waterVertex && textureId > 0 && terrainColor >= 256 && terrainColor < 384;
  float textureTone = texturedLand
    ? 0.10 * shadeDifference * (1.0 - smoothstep(2.0, 8.0, abs(shadeDifference))) * landStrength
    : 0.0;
  hsl.z += textureTone;
  bool liftTerrainShadow = !waterVertex && textureId == 0 && terrainColor != 0 && terrainShadowLift > 0.0;
  if (liftTerrainShadow) {
    // Keep full strength in deep shadows and leave a smooth, faint tail through the midtones.
    float fade = 1.0 - smoothstep(22.0, 74.0, hsl.z);
    float shadowWeight = smoothstep(0.0, 12.0, hsl.z) * fade * fade;
    hsl.z += 24.0 * clamp(terrainShadowLift, 0.0, 1.0) * shadowWeight;
  }
  hsl += ((entityTint.xyz - hsl) * entityTint.w) / 128;
  vec3 rgb = hslToRgb(hsl);
  fSurfaceColorOffset = vec3(0.0);
  if (!waterVertex && textureId == 0 && terrainColor > 1 && landStrength > 0.0) {
    // Let the original shaded color dominate when the surrounding tiles are lit differently.
    landStrength *= 1.0 - smoothstep(5.0, 16.0, abs(shadeDifference));
    float hueDistance = mod(float(terrainColor >> 10) - hsl.x + 32.0, 64.0) - 32.0;
    vec2 color = vec2(mod(hsl.x + hueDistance * landStrength, 64.0), mix(hsl.y, float(terrainColor >> 7 & 7), landStrength));
    vec3 offset = hslToRgb(vec3(color, hsl.z)) - rgb;
    vec3 luminance = vec3(0.2126, 0.7152, 0.0722);
    fSurfaceColorOffset = offset - vec3(dot(offset, luminance));
  }

  vec4 worldPos = entityProj * vert;
  fWaterPosition = worldPos.xz;
  fLavaHeight = worldPos.y;
  fShorelineLocalPosition = vertf.xyz;
  fShorelinePlane = (tex.z >> 13) & 3;
  fWaterToEye = vec3(cameraX, cameraY, cameraZ) - worldPos.xyz;
  vec4 screenPos = worldProj * worldPos;
  screenPos.z += float(bias) / 128.0;
  gl_Position = screenPos;
  fColor = vec4(rgb, 1.f - a);

  fTextureId = textureId;  // the texture id + 1
  fUv = fWaterPaint != 0 ? vec2(tex.yz & 1)
    : waterVertex || lavaVertex ? vec2(tex.yz & 511) / 256.0 : vec2(tex.yz) / 256.0;
  fBankCurve = fWaterPaint != 0 ? float(tex.y >> 2) : 0.0;
  fBankUpperTriangle = (tex.y >> 1) & 1;
  fBankEdgeCurves = fWaterPaint != 0 ? (tex.z >> 1) & 4095
    : waterVertex ? ((tex.y >> 9) & 63) | (((tex.z >> 9) & 7) << 6) : 0;
  int bankCorner = waterVertex && fWaterPaint == 0 ? (waterData >> 13) & 3 : 0;
  fBankBarycentric = vec3(bankCorner == 1 ? 1.0 : 0.0,
    bankCorner == 2 ? 1.0 : 0.0, bankCorner == 3 ? 1.0 : 0.0);
  fWaterBlendUv = fUv;
  if (fTextureId > 0) {
    vec2 textureAnim = textureAnimations[min(fTextureId - 1, TEXTURE_COUNT - 1)];
    fUv += float(tick) * textureAnim * TEXTURE_ANIM_UNIT;
    fHsl = float(abhsl & 0xffff) + textureTone;  // texture lighting is unaffected by entity tint
    uint waterPalette = (uint(abhsl) & 0xffff0000u) | uint(terrainColor);
    if (waterVertex && waterPalette > 1u && waterSmoothing > 0.0) {
      int layers = textureSize(textures, 0).z;
      if (fTextureId <= layers) {
        vec3 ownColor = texelFetch(textures, ivec3(0, 0, fTextureId - 1), 7).rgb;



        vec3 colorSum = vec3(0.0);
        float count = 0.0;
        for (uint shift = 0u; shift < 32u; shift += 8u) {
          int layer = int((waterPalette >> shift) & 255u) - 1;
          if (layer >= 0 && layer < layers) {
            vec3 sampleColor = texelFetch(textures, ivec3(0, 0, layer), 7).rgb;
            colorSum += sampleColor;
            count += 1.0;
          }
        }
        if (count > 0.0) {
          vec3 target = colorSum / count;
          fSurfaceColorOffset = (target - ownColor) * clamp(waterSmoothing, 0.0, 1.0);
        }
      }
    }
  } else {
    // Keep fractional color in the RGB path and round it when packing corrected HSL.
    ivec3 packedHsl = ivec3(hsl + (liftTerrainShadow ? 0.5 : 0.0));
    fHsl = float(((packedHsl.x & 63) << 10) | ((packedHsl.y & 7) << 7) | (packedHsl.z & 127));
  }

}
