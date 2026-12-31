#version 150

// The fourth component is zero along the original buckyball edges.
in vec4 point;
uniform mat4 projection;
uniform mat4 modelView;
uniform vec4 layers[48];

noperspective out float edgeDistance;
flat out vec4 fill;
flat out vec3 wire;
flat out float terrain;

void main() {
    int base = gl_InstanceID * 3;
    vec4 shell = layers[base];
    float c = shell.y;
    float s = shell.z;
    float cy = c * c - s * s;
    float sy = 2.0 * c * s;
    vec3 p = point.xyz;
    p.yz = mat2(c, s, -s, c) * p.yz;
    p.xz = mat2(cy, -sy, sy, cy) * p.xz;
    gl_Position = projection * modelView * vec4(p * shell.x, 1.0);
    // Keep the zero set on the correct side when the near plane clips the triangle.
    edgeDistance = gl_Position.w < 0.0 ? -point.w : point.w;
    terrain = shell.w;
    fill = layers[base + 1];
    wire = layers[base + 2].rgb;
}
