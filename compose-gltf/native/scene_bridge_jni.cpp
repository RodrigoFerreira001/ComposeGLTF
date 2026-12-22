// JNI entry points of dev.catbit.composegltf.internal.NativeBridge.

#include "scene_bridge.h"

#include <jni.h>

namespace {

SvScene* scene(jlong handle) {
    return reinterpret_cast<SvScene*>(handle);
}

/// Copies a small Java array to the stack.
template<int N>
struct Floats {
    float values[N] = {};
    bool present;
    Floats(JNIEnv* env, jfloatArray array) : present(array != nullptr) {
        if (present) env->GetFloatArrayRegion(array, 0, N, values);
    }
    float const* orNull() const { return present ? values : nullptr; }
};

} // namespace

#define BRIDGE(type, name) \
    extern "C" JNIEXPORT type JNICALL Java_dev_catbit_composegltf_internal_NativeBridge_##name

BRIDGE(jlong, create)(JNIEnv* env, jobject, jfloatArray packed) {
    // Same order as NativeBridge.create().
    Floats<28> const f(env, packed);
    float const* v = f.values;
    auto const next = [&v] { return *v++; };
    SvConfig config = {};
    for (float& c : config.mainColor) c = next();
    config.mainIntensity = next();
    config.mainCastsShadows = next() != 0;
    for (float& c : config.irradiance) c = next();
    config.irradianceIntensity = next();
    config.antiAliasing = int32_t(next());
    config.bloom = next() != 0;
    config.bloomStrength = next();
    config.bloomThreshold = next() != 0;
    config.fog = next() != 0;
    config.fogDistance = next();
    config.fogDensity = next();
    for (float& c : config.fogColor) c = next();
    return reinterpret_cast<jlong>(sv_create(&config));
}

BRIDGE(void, destroy)(JNIEnv*, jobject, jlong handle) {
    sv_destroy(scene(handle));
}

BRIDGE(void, setOffscreen)(JNIEnv*, jobject, jlong handle, jint width, jint height) {
    sv_set_offscreen(scene(handle), width, height);
}

BRIDGE(jboolean, hasSurface)(JNIEnv*, jobject, jlong handle) {
    return sv_has_surface(scene(handle));
}

BRIDGE(jlong, allocateFile)(JNIEnv*, jobject, jlong handle, jlong size) {
    return reinterpret_cast<jlong>(sv_load_allocate(scene(handle), size));
}

BRIDGE(void, writeFile)(JNIEnv* env, jobject, jlong address, jbyteArray bytes, jint offset, jint length) {
    env->GetByteArrayRegion(bytes, offset, length, reinterpret_cast<jbyte*>(address));
}

BRIDGE(jboolean, commitFile)(JNIEnv*, jobject, jlong handle, jint nodeCount) {
    return sv_load_commit(scene(handle), nodeCount);
}

BRIDGE(jboolean, pollLoad)(JNIEnv*, jobject, jlong handle) {
    return sv_load_poll(scene(handle));
}

BRIDGE(void, unload)(JNIEnv*, jobject, jlong handle) {
    sv_unload(scene(handle));
}

BRIDGE(void, modelBounds)(JNIEnv* env, jobject, jlong handle, jfloatArray out) {
    float bounds[6];
    sv_model_bounds(scene(handle), bounds);
    env->SetFloatArrayRegion(out, 0, 6, bounds);
}

BRIDGE(jboolean, nodeBounds)(JNIEnv* env, jobject, jlong handle, jint node, jfloatArray out) {
    float bounds[6];
    if (!sv_node_bounds(scene(handle), node, bounds)) return false;
    env->SetFloatArrayRegion(out, 0, 6, bounds);
    return true;
}

BRIDGE(jint, primitiveCount)(JNIEnv*, jobject, jlong handle, jint node) {
    return sv_primitive_count(scene(handle), node);
}

BRIDGE(jint, materialAt)(JNIEnv*, jobject, jlong handle, jint node, jint primitive) {
    return sv_material_at(scene(handle), node, primitive);
}

BRIDGE(void, setMaterialAt)(JNIEnv*, jobject, jlong handle, jint node, jint primitive, jint material) {
    sv_set_material_at(scene(handle), node, primitive, material);
}

BRIDGE(jint, createMaterial)(JNIEnv* env, jobject, jlong handle, jint original, jfloatArray baseColor,
        jfloatArray emissive) {
    return sv_create_material(scene(handle), original, Floats<4>(env, baseColor).orNull(),
            Floats<3>(env, emissive).orNull());
}

BRIDGE(void, destroyMaterial)(JNIEnv*, jobject, jlong handle, jint material) {
    sv_destroy_material(scene(handle), material);
}

BRIDGE(void, setCamera)(JNIEnv* env, jobject, jlong handle, jfloat eyeX, jfloat eyeY, jfloat eyeZ, jfloat targetX,
        jfloat targetY, jfloat targetZ, jdoubleArray projection, jdouble nearPlane, jdouble farPlane) {
    float const eye[] = { eyeX, eyeY, eyeZ };
    float const target[] = { targetX, targetY, targetZ };
    double matrix[16];
    env->GetDoubleArrayRegion(projection, 0, 16, matrix);
    sv_set_camera(scene(handle), eye, target, matrix, nearPlane, farPlane);
}

BRIDGE(void, setLights)(JNIEnv* env, jobject, jlong handle, jfloat x, jfloat y, jfloat z, jfloatArray cameraAxes) {
    float const direction[] = { x, y, z };
    sv_set_lights(scene(handle), direction, Floats<9>(env, cameraAxes).values);
}

BRIDGE(void, pick)(JNIEnv*, jobject, jlong handle, jint x, jint y) {
    sv_pick(scene(handle), x, y);
}

// The picked node, -1 for none, or -2 while no pick has finished.
BRIDGE(jint, takePick)(JNIEnv* env, jobject, jlong handle, jfloatArray depthOut) {
    int32_t node;
    float depth;
    if (!sv_take_pick(scene(handle), &node, &depth)) return -2;
    env->SetFloatArrayRegion(depthOut, 0, 1, &depth);
    return node;
}

BRIDGE(jboolean, loadGhost)(JNIEnv* env, jobject, jlong handle, jbyteArray file) {
    jsize const size = env->GetArrayLength(file);
    jbyte* const bytes = env->GetByteArrayElements(file, nullptr);
    bool const loaded = sv_load_ghost(scene(handle), reinterpret_cast<uint8_t*>(bytes), size);
    env->ReleaseByteArrayElements(file, bytes, JNI_ABORT);
    return loaded;
}

BRIDGE(jint, ghostMaterial)(JNIEnv*, jobject, jlong handle) {
    return sv_ghost_material(scene(handle));
}

BRIDGE(void, setVisible)(JNIEnv*, jobject, jlong handle, jint node, jboolean visible) {
    sv_set_visible(scene(handle), node, visible);
}

BRIDGE(void, setTransparentPicking)(JNIEnv*, jobject, jlong handle, jboolean enabled) {
    sv_set_transparent_picking(scene(handle), enabled);
}

BRIDGE(jboolean, capture)(JNIEnv*, jobject, jlong handle) {
    return sv_capture(scene(handle));
}

// The pixels of a finished capture, which is released, or null while there is none.
BRIDGE(jbyteArray, takeCapture)(JNIEnv* env, jobject, jlong handle, jintArray size) {
    int32_t dimensions[2];
    uint8_t const* const pixels = sv_acquire_capture(scene(handle), &dimensions[0], &dimensions[1]);
    if (!pixels) return nullptr;
    env->SetIntArrayRegion(size, 0, 2, dimensions);
    jsize const length = dimensions[0] * dimensions[1] * 4;
    jbyteArray const copy = env->NewByteArray(length);
    if (copy) env->SetByteArrayRegion(copy, 0, length, reinterpret_cast<jbyte const*>(pixels));
    sv_release_capture(scene(handle));
    return copy;
}

BRIDGE(jboolean, render)(JNIEnv*, jobject, jlong handle, jlong frameTimeNanos) {
    return sv_render(scene(handle), frameTimeNanos);
}

BRIDGE(jboolean, pump)(JNIEnv*, jobject, jlong handle) {
    return sv_pump(scene(handle));
}

BRIDGE(jlong, acquireFrame)(JNIEnv* env, jobject, jlong handle, jintArray size) {
    int32_t dimensions[2];
    uint8_t const* const pixels = sv_acquire_frame(scene(handle), &dimensions[0], &dimensions[1]);
    if (pixels) env->SetIntArrayRegion(size, 0, 2, dimensions);
    return reinterpret_cast<jlong>(pixels);
}

BRIDGE(void, releaseFrame)(JNIEnv*, jobject, jlong handle) {
    sv_release_frame(scene(handle));
}
