#ifndef VEILED_LOCALLIGHT_GLSL
#define VEILED_LOCALLIGHT_GLSL

uniform int heldItemId;
uniform int heldItemId2;
uniform int heldBlockLightValue;
uniform int heldBlockLightValue2;
#ifdef VEILED_HOST_BUILD
uniform int veiledHeldLanternFillHands;
#else
uniform int veiledHeldLanternProxyHands;
#endif
uniform bool firstPersonCamera;
uniform bool isSpectator;

const vec3 blockLightColor = vec3(0.73, 0.86, 1.02);

vec3 vanillaBlockIrradiance(float lightLevel) {
    return pow(lightLevel, 3.5) * 1.3 * blockLightColor;
}

float heldLight(int item, int level, float distanceToLight) {
    float strength = item == 10001 ? 1.0 : clamp(float(level) / 15.0, 0.0, 1.0);
    float falloff = max(1.0 - distanceToLight / (4.0 + 4.0 * strength), 0.0);
    return strength * falloff * falloff;
}

bool allowsHeldLight(int item, int hand) {
#ifdef VEILED_HOST_BUILD
    return item != 10001 || (veiledHeldLanternFillHands & hand) != 0;
#else
    return item != 10001 || (veiledHeldLanternProxyHands & hand) == 0;
#endif
}

vec3 heldIrradiance(vec3 viewPosition, float replacementWeight, uint analyticHands) {
    if (!firstPersonCamera || isSpectator) return vec3(0.0);

    float main = allowsHeldLight(heldItemId, 1) ? heldLight(heldItemId, heldBlockLightValue,
        length(viewPosition - vec3(0.28, -0.42, 0.0))) : 0.0;
    float other = allowsHeldLight(heldItemId2, 2) ? heldLight(heldItemId2, heldBlockLightValue2,
        length(viewPosition - vec3(-0.28, -0.42, 0.0))) : 0.0;
    if (heldItemId == 10001 && (analyticHands & 1u) != 0u) main *= 1.0 - replacementWeight;
    if (heldItemId2 == 10001 && (analyticHands & 2u) != 0u) other *= 1.0 - replacementWeight;
    return blockLightColor * (main + other);
}

vec3 heldIrradiance(vec3 viewPosition) {
    return heldIrradiance(viewPosition, 0.0, 0u);
}

#endif
