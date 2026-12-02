/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 scene;

uniform sampler2D colortex0;
uniform sampler2D colortex1;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
    scene.a = texelFetch(colortex1, pixel, 0).r;
}
