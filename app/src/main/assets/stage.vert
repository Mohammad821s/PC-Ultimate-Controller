#version 300 es
// Virtual face and hand: every square of the net has its own four corners, so the net can be drawn in the fragment shader.
uniform mat4 uView;
uniform mat3 uTurn;
in vec3 aPos;
in vec3 aNormal;
in float aGlow;
in vec4 aStill; // corner of the square (2), material, distance from the middle of the iris 0..255
out vec3 vNormal;
out vec2 vCorner;
out float vGlow;
out float vIris;
flat out float vMaterial;
void main() {
  gl_Position = uView * vec4(aPos, 1.0);
  vNormal = uTurn * aNormal;
  vCorner = aStill.xy;
  vMaterial = aStill.z;
  vGlow = aGlow;
  vIris = aStill.w / 255.0;
}
