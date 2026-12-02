float mapEdgeDistance(vec2 position, vec4 bounds) {
  vec2 distance = min(position - bounds.xy, bounds.zw - position);
  float nearEdge = min(distance.x, distance.y);
  float farEdge = max(distance.x, distance.y);
  // Round the corners so the fade follows the same outline on both axes.
  return nearEdge - 192.0 * max(0.0, (nearEdge + 2.25) / max(farEdge + 2.25, 0.001));
}
