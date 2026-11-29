#include "/lib/atmosphere/cloud_integrate.glsl"

/* RENDERTARGETS: 12,13 */
layout(location = 0) out vec4 cloudContribution;
layout(location = 1) out vec4 cloudGuide;

// Other samplers/uniforms come from their guarded helper owners.
uniform sampler2D colortex12;

void main() {
    ivec2 fullPixel;
    if (!selectedFullPixel(gl_FragCoord.xy, textureSize(colortex12, 0), fullPixel)) {
        cloudContribution = vec4(0.0);
        cloudGuide = vec4(0.0);
        return;
    }
    AtmosphereEndpoint endpoint = atmosphereEndpoint(ATMOSPHERE_DEPTH, fullPixel);

    CloudResult cloud = integrateVisibleCloud(endpoint);
    cloudContribution = vec4(cloud.premultiplied, cloud.opacity);
    cloudGuide = vec4(endpoint.guide, cloud.opacity * cloud.distanceAlongRay, 1.0);
}
