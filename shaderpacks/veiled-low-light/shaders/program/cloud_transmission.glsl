#include "/lib/cloudShadow.glsl"

/* RENDERTARGETS: 8 */
layout(location = 0) out float lightTransmission;

void main() {
    lightTransmission = 1.0;

    CloudLayer layer = cloudLayer();
    if (layer.density <= 0.0 || !hasSkylight) return;

    bool lunar;
    vec3 directionView = skyLightDirection(lunar);
    if (lunar && directMoonlight() <= 0.0) return;

    vec3 directionWorld =
        worldDirectionFromView(directionView);
    if (directionWorld.y <= 0.0) return;

    ivec2 extent = textureSize(colortex8, 0);
    vec2 position = cloudFieldPosition(gl_FragCoord.xy, extent) * layer.period;

    lightTransmission = cloudLightTransmission(
        layer,
        vec3(position.x, layer.base, position.y),
        directionWorld,
        cloudTraceLimit
    );
}
