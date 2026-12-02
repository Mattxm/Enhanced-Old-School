#version 330

layout(location = 0) in vec3 vertex;
uniform ivec3 base;
uniform mat4 worldProj;
out vec2 mapPosition;

void main() {
  vec3 position = vertex + vec3(base);
  mapPosition = position.xz;
  gl_Position = worldProj * vec4(position, 1.0);
}
