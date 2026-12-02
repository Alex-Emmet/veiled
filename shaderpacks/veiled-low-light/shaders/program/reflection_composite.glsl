/* RENDERTARGETS: 0,25 */
layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 carried;

uniform bool veiledReflectionTargetsReady;
uniform sampler2D colortex0;
uniform sampler2D colortex25;
uniform sampler2D colortex28;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
    carried = vec4(0.0);
    if (!veiledReflectionTargetsReady) return;

    vec4 raw = texelFetch(colortex25, pixel, 0);
    vec4 estimate = texelFetch(colortex28, pixel, 0);
    carried.rgb = raw.a > 0.5 && estimate.a >= 1.0 ? estimate.rgb : raw.rgb;
    scene.rgb += carried.rgb;
}
