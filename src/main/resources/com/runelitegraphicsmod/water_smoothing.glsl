vec3 softenWaterBlend(vec2 uv, vec3 colorOffset) {
  // Recover the triangle's color gradient in tile coordinates, then evaluate it at eased coordinates.
  // Fade the adjustment toward tile edges so paint and irregular tile models still meet there.
  vec2 edge = min(uv, 1.0 - uv);
  float interior = smoothstep(0.0, 0.22, min(edge.x, edge.y));
  vec2 shift = (smoothstep(vec2(0.0), vec2(1.0), uv) - uv) * interior;
  vec2 dx = dFdx(uv);
  vec2 dy = dFdy(uv);
  vec3 colorDx = dFdx(colorOffset);
  vec3 colorDy = dFdy(colorOffset);
  float determinant = dx.x * dy.y - dx.y * dy.x;
  if (abs(determinant) < 1e-5 * max(dot(dx, dx) + dot(dy, dy), 1e-12)) return colorOffset;
  vec2 screenShift = vec2(shift.x * dy.y - shift.y * dy.x, dx.x * shift.y - dx.y * shift.x) / determinant;
  return colorOffset + colorDx * screenShift.x + colorDy * screenShift.y;
}
