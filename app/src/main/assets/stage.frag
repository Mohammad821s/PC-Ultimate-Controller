#version 300 es
precision highp float;
uniform vec3 uSkin;
uniform vec3 uLine;
uniform vec3 uGlow;
uniform float uDot; // width of the lines, 1 = normal
in vec3 vNormal;
in vec2 vCorner;
in float vGlow;
in float vIris;
flat in float vMaterial;
out vec4 color;
void main() {
  vec3 n = normalize(vNormal);
  float key = max(dot(n, normalize(vec3(-0.35, 0.40, 0.85))), 0.0);
  float rim = pow(1.0 - clamp(n.z, 0.0, 1.0), 3.0);
  float light = 0.30 + 0.72 * key;
  vec3 c = uSkin;
  if (vMaterial > 3.5) { // eyes
    float w = fwidth(vIris) + 0.01;
    c = mix(vec3(0.93, 0.94, 0.96), uLine * 0.42, 1.0 - smoothstep(0.44 - w, 0.44 + w, vIris));
    c = mix(c, vec3(0.05, 0.07, 0.10), 1.0 - smoothstep(0.19 - w, 0.19 + w, vIris));
    light = 0.55 + 0.45 * key;
  } else if (vMaterial > 2.5) c = vec3(0.95);
  else if (vMaterial > 1.5) c = uSkin * vec3(0.72, 0.60, 0.64);
  else if (vMaterial > 0.5) c = uSkin * 0.28;
  c *= light;
  if (vMaterial < 0.5) {
    float g = smoothstep(0.05, 0.95, vGlow);
    vec2 px = max(fwidth(vCorner), vec2(1e-5));
    vec2 d = min(vCorner, 1.0 - vCorner) / px; // to the nearest line, in pixels
    float w = uDot * mix(0.55, 1.0, g);
    float line = 1.0 - smoothstep(w - 0.5, w + 0.75, min(d.x, d.y));
    // squares smaller than a few pixels would become one flat colour
    float room = clamp((1.0 / max(px.x, px.y) - 2.0) / 5.0, 0.0, 1.0);
    c = mix(c, c * mix(vec3(1.0), uLine, 0.55), 0.25 + 0.20 * rim);
    c = mix(c, uLine * (0.55 + 0.45 * light), line * mix(0.25, 0.62, room));
    c = mix(c, mix(uSkin, uGlow, 0.72) * (0.75 + 0.25 * light), g * 0.45);
    c = mix(c, uGlow, g * line);
    c += uLine * rim * 0.28;
  }
  color = vec4(c, 1.0);
}
