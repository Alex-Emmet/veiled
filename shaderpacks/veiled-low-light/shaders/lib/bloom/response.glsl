#include "/lib/color.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"

vec4 extractBloomResponse(vec3 radiance, float signedShaft, float gaze) {
    vec3 color = max(radiance, vec3(0.0));
    float brightness = luminance(color);
    float threshold = veiledBloomThresholdValue() * mix(1.0, 0.45, gaze);
    float knee = veiledBloomKneeValue();
    float soft = clamp(brightness - threshold + knee, 0.0, 2.0 * knee);
    float excess = max(brightness - threshold, soft * soft / (4.0 * knee));
    float shaft = 0.0;
#ifdef VEILED_FOG
    float light = abs(signedShaft);
    shaft = signedShaft < 0.0
        ? 0.32 * light * smoothstep(0.0002, 0.005, light)
        : min(light, 1.0) * smoothstep(0.012, 0.15, light);
#endif
    return vec4(color * (excess / max(brightness, 1e-6)), shaft);
}

vec3 composeBloomResponse(vec3 perceptionResponse, vec4 filtered) {
    vec3 bloom = max(filtered.rgb, vec3(0.0))
        + vec3(0.87, 0.94, 1.0) * max(filtered.a, 0.0) * 0.32;
    return perceptionResponse + bloom * veiledBloomStrengthValue();
}
