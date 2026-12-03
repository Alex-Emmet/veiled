#ifndef VEILED_DIELECTRIC_GLSL
#define VEILED_DIELECTRIC_GLSL

float veiledDielectricFresnel(float cosIncident, float incidentIor, float transmittedIor) {
    if (incidentIor == transmittedIor) return 0.0;
    float ci = clamp(cosIncident, 0.0, 1.0);
    float eta = incidentIor / transmittedIor;
    float sinTransmitted2 = eta * eta * max(1.0 - ci * ci, 0.0);
    if (sinTransmitted2 >= 1.0) return 1.0;
    float ct = sqrt(1.0 - sinTransmitted2);
    float rs = (incidentIor * ci - transmittedIor * ct) / (incidentIor * ci + transmittedIor * ct);
    float rp = (transmittedIor * ci - incidentIor * ct) / (transmittedIor * ci + incidentIor * ct);
    return 0.5 * (rs * rs + rp * rp);
}

struct VeiledDielectricInterface {
    vec3 reflectedDirection;
    vec3 transmittedDirection;
    float reflectance;
    float eta;
    bool totalInternalReflection;
};

VeiledDielectricInterface veiledInterface(vec3 incident, vec3 normal, float incidentIor, float transmittedIor) {
    float cosine = clamp(-dot(incident, normal), 0.0, 1.0);
    float eta = incidentIor / transmittedIor;
    bool tir = incidentIor != transmittedIor && eta * eta * max(1.0 - cosine * cosine, 0.0) >= 1.0;
    return VeiledDielectricInterface(reflect(incident, normal),
        tir ? vec3(0.0) : refract(incident, normal, eta),
        veiledDielectricFresnel(cosine, incidentIor, transmittedIor), eta, tir);
}

#endif
