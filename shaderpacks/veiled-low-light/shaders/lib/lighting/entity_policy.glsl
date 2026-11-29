// lib/lighting/entity_policy.glsl
const int VEILED_ENTITY_PRESENTATION = 1;
const int VEILED_ENTITY_BLOB_SHADOW = 2;

bool receivesCelestialEntityLight(int id) {
    return id != VEILED_ENTITY_PRESENTATION
        && id != VEILED_ENTITY_BLOB_SHADOW;
}
