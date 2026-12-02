uniform bool ditherRoof;
uniform float roofOpening;
uniform int roofDitherSize;

// Ordered coverage stays stable from frame to frame, including during fades.
const int ROOF_DITHER[16] = int[16](
  0, 8, 2, 10,
  12, 4, 14, 6,
  3, 11, 1, 9,
  15, 7, 13, 5
);

bool discardRoofFragment() {
  if (roofOpening >= 1.0) return true;
  ivec2 cell = (ivec2(gl_FragCoord.xy) / max(roofDitherSize, 1)) & 3;
  float threshold = (float(ROOF_DITHER[cell.y * 4 + cell.x]) + 0.5) / 16.0;
  return roofOpening > threshold;
}
