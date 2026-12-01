#ifndef VEILED_GGX_GLSL
#define VEILED_GGX_GLSL

#include "/lib/reflection/surface_catalogue.glsl"

const float veiledMinGgxAlpha = 1.0 / 4096.0;
const float veiledPi = 3.141592653589793;

vec3 veiledSchlick(vec3 f0, float vh) {
    float x = 1.0 - clamp(vh, 0.0, 1.0);
    return f0 + (1.0 - f0) * (x * x * x * x * x);
}

vec3 veiledGgxReflectance(VeiledPhysicalMaterial material, float nv) {
    if (material.alpha < veiledMinGgxAlpha) return veiledSchlick(material.f0, nv);
    float row = pow(clamp(nv, 0.0, 1.0), 1.0 / 3.0) * float(veiledGgxBasisIntervals);
    int index = int(row);
    vec2 basis = mix(veiledGgxBasis(material.lookup, index),
        veiledGgxBasis(material.lookup, min(index + 1, veiledGgxBasisIntervals)), fract(row));
    return mix(vec3(basis.x), vec3(basis.y), material.f0);
}

float veiledGgxRoot(float a2, float cosine) {
    return sqrt(a2 + (1.0 - a2) * cosine * cosine);
}

vec3 veiledGgxBrdf(VeiledPhysicalMaterial material, vec3 n, vec3 v, vec3 l, out bool valid) {
    valid = true;
    float nv = min(dot(n, v), 1.0);
    float nl = min(dot(n, l), 1.0);
    if (nv <= 0.0 || nl <= 0.0 || material.alpha < veiledMinGgxAlpha) return vec3(0.0);

    vec3 sum = v + l;
    float scale = max(abs(sum.x), max(abs(sum.y), abs(sum.z)));
    if (scale <= 0.0) {
        valid = false;
        return vec3(0.0);
    }
    vec3 h = normalize(sum / scale);
    float nh = clamp(dot(n, h), 0.0, 1.0);
    float a2 = material.alpha * material.alpha;
    vec3 crossNH = cross(n, h);
    float denominator = dot(crossNH, crossNH) + a2 * nh * nh;
    float ratio = material.alpha / denominator;
    float visibility = 0.5 / (nl * veiledGgxRoot(a2, nv) + nv * veiledGgxRoot(a2, nl));
    vec3 brdf = veiledSchlick(material.f0, dot(v, h)) * (ratio * ratio / veiledPi * visibility);
    valid = !any(isnan(brdf)) && !any(isinf(brdf));
    return brdf;
}

void veiledSampleGgx(VeiledPhysicalMaterial material, vec3 n, vec3 v, vec2 random,
        out vec3 l, out vec3 weight, out bool valid) {
    float nv = min(dot(n, v), 1.0);
    valid = nv > 0.0;
    l = reflect(-v, n);
    weight = veiledSchlick(material.f0, nv);
    if (!valid || material.alpha < veiledMinGgxAlpha) return;

    vec3 reference = abs(n.y) < 0.95 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 tangent = normalize(cross(reference, n));
    mat3 frame = mat3(tangent, cross(n, tangent), n);
    vec3 localView = transpose(frame) * v;
    vec3 stretched = normalize(vec3(material.alpha * localView.xy, localView.z));
    float z = mix(-stretched.z, 1.0, random.y);
    float radius = sqrt(max(1.0 - z * z, 0.0));
    float phi = 2.0 * veiledPi * random.x;
    vec3 h = vec3(radius * vec2(cos(phi), sin(phi)), z) + stretched;
    h = frame * normalize(vec3(material.alpha * h.xy, max(h.z, 0.0)));
    l = reflect(-v, h);

    float nl = min(dot(n, l), 1.0);
    if (nl <= 0.0) {
        weight = vec3(0.0);
        return;
    }
    float a2 = material.alpha * material.alpha;
    float sv = veiledGgxRoot(a2, nv);
    float sl = veiledGgxRoot(a2, nl);
    // BRDF times cosine divided by the visible-normal reflection PDF.
    weight = veiledSchlick(material.f0, dot(v, h)) * (nl * (nv + sv) / (nl * sv + nv * sl));
    valid = !any(isnan(weight)) && !any(isinf(weight)) && !any(isnan(l)) && !any(isinf(l));
}

#endif
