#include "/lib/color.glsl"
#include "/lib/perception_options.glsl"
#include "/lib/pipeline/host.glsl"
#include "/lib/temporal/jitter.glsl"

#ifdef DARK_ADAPTATION
#include "/lib/skylight.glsl"
const bool colortex0MipmapEnabled = true;
#endif

/* RENDERTARGETS: 4 */
layout(location = 0) out vec4 eye;

uniform sampler2D colortex0;
uniform sampler2D colortex4;
uniform float frameTime;
uniform int frameCounter;

void main() {
    ivec2 extent = textureSize(colortex0, 0);
    vec4 previousState =
        texelFetch(colortex4, ivec2(0, 0), 0);
    vec4 previousDescriptor =
        texelFetch(colortex4, ivec2(1, 0), 0);
    vec4 currentDescriptor = vec4(vec2(extent), veiledRenderEpoch);

    bool bridgeAvailable = veiledHostCompatible() && any(notEqual(veiledRenderEpoch, vec2(0.0)));
    bool trackedView = !bridgeAvailable || veiledInteractiveView;
    bool stateValid = trackedView
        && previousState.b == float(frameCounter - 1)
        && frameCounter > 1
        && previousState.a > 0.5
        && all(equal(previousDescriptor, currentDescriptor));

    bool perceptionHistoryValid = stateValid && bridgeAvailable;

    int column = int(gl_FragCoord.x);
    if (column == 1) {
        eye = currentDescriptor;
        return;
    }
    if (column == 2) {
        vec2 jitter = taaCurrentJitterUv();
        eye = vec4(jitter, perceptionHistoryValid ? texelFetch(colortex4, ivec2(2, 0), 0).xy : jitter);
        return;
    }

    float sensitivity = 0.0;
#ifdef DARK_ADAPTATION
    float mip = max(log2(float(min(extent.x, extent.y)) / 12.0), 0.0);
    float average = 0.0;
    float peak = 0.0;
    float totalWeight = 0.0;

    for (int y = -2; y <= 2; ++y) {
        for (int x = -2; x <= 2; ++x) {
            vec2 offset = vec2(x, y) * 0.17;
            float weight = 1.0 - length(offset);
            float light = luminance(
                textureLod(colortex0, 0.5 + offset, mip).rgb
            );
            average += weight * log2(1.0 + 64.0 * light);
            totalWeight += weight;
            peak = max(peak, light * weight);
        }
    }

    float mean = (exp2(average / totalWeight) - 1.0) / 64.0;
    float target = 1.0 - smoothstep(
        0.003, 0.28, max(mean, 0.38 * peak)
    );
    sensitivity = stateValid ? previousState.r : target;
    float seconds = target > sensitivity ? 12.0 : 0.35;
    sensitivity = mix(
        sensitivity,
        target,
        1.0 - exp(-min(frameTime, 0.25) / seconds)
    );
    if (veiledPanoramaMoonPhase != 0) sensitivity = 1.0 - daylight();
#endif

    eye = vec4(
        sensitivity,
        perceptionHistoryValid ? 1.0 : 0.0,
        float(frameCounter),
        trackedView ? 1.0 : 0.0
    );
}
