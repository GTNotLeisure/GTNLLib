#version 150

uniform sampler2D sceneDepth;
uniform ivec2 depthOrigin;
uniform float depthScale;

noperspective in float edgeDistance;
flat in vec4 fill;
flat in vec3 wire;
flat in float terrain;
out vec4 fragColor;

void main() {
    // Bound the derivative on edge-on triangles so the silhouette does not light up.
    vec2 gradient = vec2(dFdx(edgeDistance), dFdy(edgeDistance));
    float gradientSq = min(dot(gradient, gradient), 0.0064);
    float contour = 0.0;
    if (terrain > 0.0) {
        float scene = texelFetch(sceneDepth, ivec2(gl_FragCoord.xy) - depthOrigin, 0).r;
        float band = depthScale * gl_FragCoord.w * gl_FragCoord.w;
        // Give a subpixel world-space band a continuous screen-space footprint.
        float gap = scene - gl_FragCoord.z;
        float pixel = length(vec2(dFdx(gap), dFdy(gap)));
        pixel = max(min(pixel, 32.0 * band), 1e-8);
        float width = max(band, 1.75 * pixel);
        if (scene < 1.0) contour = clamp((width - gap) / pixel + 0.5, 0.0, 1.0);
    }

    vec4 surface = vec4(fill.rgb, 1.0) * 0.2;
    if (edgeDistance * edgeDistance < 2.25 * gradientSq) {
        float pixels = abs(edgeDistance) * inversesqrt(max(gradientSq, 1e-14));
        float opacity = 0.8 * clamp(1.5 - pixels, 0.0, 1.0);
        surface = mix(surface, vec4(wire, 1.0), opacity);
    }
    vec4 contact = vec4(min(wire * 1.3, vec3(1.0)), 1.0);
    fragColor = mix(surface, contact, contour) * fill.a;
}
