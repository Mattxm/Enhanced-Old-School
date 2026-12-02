#version 330

#include "map_edge.glsl"

uniform vec4 fogBounds;
in vec2 mapPosition;
layout(location = 0) out vec4 color;
layout(location = 1) out uint sceneSurface;

void main() {
  // Leave a clear margin in case terrain stops short of the nominal fog bounds.
  float opacity = smoothstep(2.0 * 128.0, 8.0 * 128.0, mapEdgeDistance(mapPosition, fogBounds));
  if (opacity <= 0.0) discard;
  color = vec4(0.0, 0.0, 0.0, opacity);
  sceneSurface = 0u;
}
