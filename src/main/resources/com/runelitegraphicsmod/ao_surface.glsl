uniform usampler2D sceneSurface;
uniform ivec4 sceneViewport;
uniform vec2 inverseDepth;

const uint WATER = 14u;
const uint LAND_RECEIVER = 15u;
const uint PLAYER = 9u;
const uint NPC = 10u;

ivec4 surfaceBounds() {
  ivec2 lower = max(sceneViewport.xy, ivec2(0));
  ivec2 upper = min(sceneViewport.xy + sceneViewport.zw, textureSize(sceneSurface, 0));
  return ivec4(lower, upper);
}

bool insideSurface(ivec2 pixel, ivec4 bounds, int margin) {
  return all(greaterThanEqual(pixel, bounds.xy + margin)) && all(lessThan(pixel, bounds.zw - margin));
}

uint surfaceAt(ivec2 pixel, ivec4 bounds, bool interior) {
  if (!interior && !insideSurface(pixel, bounds, 0)) {
    return 0u;
  }
  return texelFetch(sceneSurface, pixel, 0).r;
}

uint surfaceAt(ivec2 pixel) {
  return surfaceAt(pixel, surfaceBounds(), false);
}

uint typeOf(uint surface) {
  uint type = surface & 15u;
  if (type == 3u) return 1u;
  if (type == 5u) return 2u;
  if (type == 6u) return 4u;
  if (type == 12u) return 8u;
  return type;
}

bool isBackgroundType(uint type) {
  return type == 0u || type == WATER || type == PLAYER || type == NPC;
}

bool participatesInOcclusion(uint type, uint sourceTypes) {
  return type != LAND_RECEIVER && !isBackgroundType(type) && (type & sourceTypes) != 0u;
}

float distanceOf(uint surface) {
  float depth = uintBitsToFloat(surface & 0xfffffff0u) - inverseDepth.x;
  return depth > 0.0 ? inverseDepth.y / depth : 0.0;
}
