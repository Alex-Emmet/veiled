layout(local_size_x = 8, local_size_y = 8) in;
const vec2 workGroupsRender = vec2(1.0, 1.0);

uniform sampler2D colortex0;
uniform sampler2D depthtex1;
layout(rgba32f) uniform writeonly image2D veiledOpaqueSnapshot;

void main() {
    ivec2 pixel = ivec2(gl_GlobalInvocationID.xy);
    if (any(greaterThanEqual(pixel, imageSize(veiledOpaqueSnapshot)))) return;
    imageStore(veiledOpaqueSnapshot, pixel,
        vec4(texelFetch(colortex0, pixel, 0).rgb, texelFetch(depthtex1, pixel, 0).r));
}
