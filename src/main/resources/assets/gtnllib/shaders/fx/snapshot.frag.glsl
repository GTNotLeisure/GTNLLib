#version 120

uniform sampler2D colors;
uniform sampler2D depths;

varying vec2 uv;

void main() {
    gl_FragColor = vec4(texture2D(colors, uv).rgb, 1.0);
    gl_FragDepth = texture2D(depths, uv).r;
}
