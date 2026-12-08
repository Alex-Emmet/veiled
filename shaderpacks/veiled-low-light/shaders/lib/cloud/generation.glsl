#ifndef VEILED_CLOUD_GENERATION_GLSL
#define VEILED_CLOUD_GENERATION_GLSL

uniform vec2 veiledCloudShapeEpoch;

const int cloudExactDay = 16777216;

bool cloudHistoryClockValid(int day, int tick) {
    return day >= -cloudExactDay && day <= cloudExactDay && tick >= 0 && tick < 24000;
}

#endif
