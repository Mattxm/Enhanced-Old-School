#version 330
uniform vec3 horizonColor;
uniform float gradientStrength;
uniform vec4 view;
layout(location = 0) out vec4 color;
void main() {
  float rayDown = view.z * (gl_FragCoord.y - view.x) * view.y - view.w;
  float rayVertical = -rayDown / sqrt(1.0 + rayDown * rayDown);
  // Begin the blend slightly below the horizon so the gradient is already
  // visible where the sky meets the world.
  float amount = smoothstep(-0.35, 0.8, rayVertical);
  vec3 target = gradientStrength < 0.0 ? vec3(0.0) : vec3(1.0);
  color = vec4(mix(horizonColor, target, 0.32 * abs(gradientStrength) * amount), 1.0);
}
