float waterNoiseCorner(ivec2 cell) {
  uvec2 bits = uvec2(cell);
  uint hash = bits.x * 1597334677u ^ bits.y * 3812015801u;
  hash = (hash ^ (hash >> 16u)) * 2246822519u;
  return float((hash ^ (hash >> 13u)) & 65535u) / 65535.0;
}

const float SWELL_TAU = 6.2831853;

// The closest face midpoint in angle gives the largest dot product.
// Reflect across the horizontal axis so only the upper half needs testing.
vec2 ripplePeakNormal(vec2 position, int sides) {
  float y = abs(position.y);
  vec2 normal;
  if (sides == 4) {
    return abs(position.x) >= y ? vec2(sign(position.x), 0.0) : vec2(0.0, sign(position.y));
  }
  if (sides == 6) {
    normal = abs(position.x) >= y * 1.732050808 ? vec2(1.0, 0.0) : vec2(0.5, 0.866025404);
    return normal * vec2(position.x < 0.0 ? -1.0 : 1.0, position.y < 0.0 ? -1.0 : 1.0);
  }
  if (sides == 3) {
    normal = position.x >= y * 0.577350269 ? vec2(1.0, 0.0) : vec2(-0.5, 0.866025404);
  } else if (y <= position.x * 0.726542528) {
    normal = vec2(1.0, 0.0);
  } else if (position.x >= -y * 0.324919696) {
    normal = vec2(0.309016994, 0.951056516);
  } else {
    normal = vec2(-0.809016994, 0.587785252);
  }
  return vec2(normal.x, position.y < 0.0 ? -normal.y : normal.y);
}

// Short-lived angular peaks overlap to form a continuous surface.
float waterSurfaceRipple(vec2 position, float time, float scale, float pixelSpan) {
  float cellSize = scale / sqrt(waterRippleStyle.y);
  float fade = 1.0 - smoothstep(0.10, 0.45, pixelSpan / (cellSize * waterRippleSize.y));
  if (fade <= 0.0) return 0.0;

  // Center the search between the four nearest seed centers.
  vec2 lattice = position / cellSize - 0.5;
  ivec2 cell = ivec2(floor(lattice));
  vec2 local = fract(lattice);
  float polygonReach = 1.0 / cos(3.14159265 / float(waterRippleSides.x));
  float maxRadius = 0.40 * polygonReach * waterRippleSize.y * max(1.0, waterRippleStyle.z);
  float radiusScale = min(1.0, 4.0 / maxRadius);
  float surface = 0.0;
  float tallest = 0.0;
  for (int y = 0; y <= 1; ++y) {
    for (int x = 0; x <= 1; ++x) {
      ivec2 offset = ivec2(x, y);
      ivec2 id = cell + offset;
      float clock = time / 16.0 + waterNoiseCorner(id + ivec2(17, 73));
      float age = fract(clock);
      ivec2 seed = id + (int(floor(clock)) & 31) * ivec2(97, 59);
      float angle = SWELL_TAU * waterNoiseCorner(seed + ivec2(43, 211));
      vec2 direction = vec2(cos(angle), sin(angle));
      vec2 tangent = vec2(-direction.y, direction.x);
      vec2 centerJitter = 0.46 * (vec2(
        waterNoiseCorner(seed + ivec2(131, 41)), waterNoiseCorner(seed + ivec2(47, 157))) - 0.5);
      centerJitter += direction * (age - 0.5) * 0.24;
      vec2 cellOffset = local - vec2(offset);
      vec2 relative = cellOffset - centerJitter;
      float size = mix(waterRippleSize.x, waterRippleSize.y, waterNoiseCorner(seed + ivec2(193, 101)));
      if (size <= 0.0) continue;
      vec2 radius = 0.40 * size * radiusScale * vec2(1.0, waterRippleStyle.z);
      vec2 q = vec2(dot(relative, direction), dot(relative, tangent)) / radius;
      int sideCount = waterRippleSides.x + int(floor(
        min(waterNoiseCorner(seed + ivec2(61, 239)), 0.99999) * float(waterRippleSides.y - waterRippleSides.x + 1)));
      vec2 normal = ripplePeakNormal(q, sideCount);
      float distanceToPeak = dot(q, normal);
      float height = max(1.0 - distanceToPeak, 0.0);
      float life = smoothstep(0.0, 0.25, age) * (1.0 - smoothstep(0.70, 1.0, age));
      // Fade seeds to zero where the four-cell neighborhood changes.
      float distanceToCell = max(abs(cellOffset.x), abs(cellOffset.y));
      float peak = height * life * (1.0 - smoothstep(0.75, 1.0, distanceToCell));
      surface += peak;
      tallest = max(tallest, peak);
    }
  }
  return fade * mix(tallest, surface, waterRippleMerge);
}

vec3 waterSurfaceColor(vec3 base, vec2 position, vec3 toEye, float time, float highlights, float coastalExposure) {
  vec2 dx = dFdx(position), dy = dFdy(position);
  vec3 view = toEye / max(length(toEye), 1.0);
  float grazing = 1.0 - clamp(-view.y, 0.0, 1.0);
  float openWater = smoothstep(0.15, 0.8, coastalExposure);
  float pixelSpan = max(length(dx), length(dy));
  float ripple = 0.0;
  float intensity = waterRippleStyle.x;
  if (intensity > 0.0 && waterRippleStyle.y > 0.0 && waterRippleStyle.z > 0.0 && waterRippleSize.y > 0.0) {
    if (openWater < 1.0) {
      ripple += (1.0 - openWater) * waterSurfaceRipple(position, time, 190.0, pixelSpan);
    }
    if (openWater > 0.0) {
      ripple += openWater * waterSurfaceRipple(position, time, 400.0, pixelSpan);
    }
  }
  float layers = max(waterRippleBandLayers, 1.0);
  float steps = ripple * layers;
  float bandEdge = clamp(fwidth(steps) * 0.65, 0.035, 0.45);
  float band = floor(steps) + smoothstep(0.5 - bandEdge, 0.5 + bandEdge, fract(steps));
  float bandedRipple = mix(ripple, band / layers, waterRippleStyle.w * step(1.0, waterRippleBandLayers));
  float surfaceMotion = 0.019 * intensity * bandedRipple;
  float rippleSheen = 0.018 * intensity * smoothstep(0.12, 0.40, ripple * waterRippleHighlightSize)
    * mix(0.30, 1.0, grazing * grazing);
  float reflection = highlights * (0.051 * grazing * grazing + rippleSheen);
  base *= 1.0 + surfaceMotion;
  return clamp(base + (1.0 - base) * reflection, 0.0, 1.0);
}

vec3 waterBottomTint(vec2 position, vec3 bankColor) {
  vec2 samplePosition = position / 43.0;
  ivec2 cell = ivec2(floor(samplePosition));
  vec2 blend = smoothstep(vec2(0.0), vec2(1.0), fract(samplePosition));
  float variation = mix(mix(waterNoiseCorner(cell), waterNoiseCorner(cell + ivec2(1, 0)), blend.x),
    mix(waterNoiseCorner(cell + ivec2(0, 1)), waterNoiseCorner(cell + ivec2(1, 1)), blend.x), blend.y);
  return bankColor * mix(0.97, 1.03, variation);
}
