// A C API over the parts of Filament the viewer needs, shared by iOS (cinterop) and desktop (JNI).
//
// Mirrors RenderBackend.kt: no decisions are taken here. Every function must be called on the thread
// that created the scene. Nodes are glTF node indices; materials are handles valid until the model
// is unloaded.

#ifndef SCENE_BRIDGE_H
#define SCENE_BRIDGE_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct SvScene SvScene;

typedef struct SvConfig {
    float mainColor[3];  // linear
    float mainIntensity;
    bool mainCastsShadows;
    float irradiance[12];  // 2 bands of spherical harmonics, in camera space
    float irradianceIntensity;
    int32_t antiAliasing;  // 0: none, 1: FXAA, 2: TAA
    bool bloom;
    float bloomStrength;
    bool bloomThreshold;
    bool fog;
    float fogDistance;
    float fogDensity;
    float fogColor[3];  // linear
} SvConfig;

SvScene* sv_create(const SvConfig* config);
void sv_destroy(SvScene* scene);

// Draws to a CAMetalLayer, which the caller keeps alive until it is replaced. NULL detaches it.
void sv_set_layer(SvScene* scene, void* layer);
// Draws offscreen instead, with frames available through sv_acquire_frame().
void sv_set_offscreen(SvScene* scene, int32_t width, int32_t height);
void sv_resize(SvScene* scene, int32_t width, int32_t height);
bool sv_has_surface(const SvScene* scene);

// Loading: allocate the file, fill it in, and commit. The buffer is gone once committed.
uint8_t* sv_load_allocate(SvScene* scene, int64_t size);
bool sv_load_commit(SvScene* scene, int32_t nodeCount);
bool sv_load_poll(SvScene* scene);
void sv_unload(SvScene* scene);

// Boxes are center and half extent.
void sv_model_bounds(const SvScene* scene, float out[6]);
bool sv_node_bounds(const SvScene* scene, int32_t node, float out[6]);

int32_t sv_primitive_count(const SvScene* scene, int32_t node);
int32_t sv_material_at(SvScene* scene, int32_t node, int32_t primitive);
void sv_set_material_at(SvScene* scene, int32_t node, int32_t primitive, int32_t material);
// Either color may be NULL to keep the original's. Both are linear.
int32_t sv_create_material(SvScene* scene, int32_t original, const float* baseColor, const float* emissive);
void sv_destroy_material(SvScene* scene, int32_t material);

// Loads the model whose material sv_ghost_material() returns. To be called once.
bool sv_load_ghost(SvScene* scene, const uint8_t* file, int32_t size);
int32_t sv_ghost_material(SvScene* scene);
void sv_set_visible(SvScene* scene, int32_t node, bool visible);
void sv_set_transparent_picking(SvScene* scene, bool enabled);

// The projection is a column-major matrix in OpenGL's convention.
void sv_set_camera(SvScene* scene, const float eye[3], const float target[3], const double projection[16],
                   double nearPlane, double farPlane);
void sv_set_lights(SvScene* scene, const float mainDirection[3], const float cameraAxes[9]);

// Coordinates have their origin at the top left. The result shows up in sv_take_pick().
void sv_pick(SvScene* scene, int32_t x, int32_t y);
// Returns whether a pick finished, storing its node, or -1 for none, and its depth, which
// goes from 1 to 0. Picks finish in order.
bool sv_take_pick(SvScene* scene, int32_t* node, float* depth);

bool sv_render(SvScene* scene, int64_t frameTimeNanos);
// Runs callbacks of finished work. Returns whether a frame is still being read back.
bool sv_pump(SvScene* scene);

// The latest offscreen frame not acquired yet, as premultiplied RGBA rows from the top, or NULL.
// Valid until released.
const uint8_t* sv_acquire_frame(SvScene* scene, int32_t* width, int32_t* height);
void sv_release_frame(SvScene* scene);

// Draws a frame to be read back, whatever the scene is displayed on. Returns false if the engine
// skipped it. The result shows up in sv_acquire_capture(), just like frames.
bool sv_capture(SvScene* scene);
const uint8_t* sv_acquire_capture(SvScene* scene, int32_t* width, int32_t* height);
void sv_release_capture(SvScene* scene);

#ifdef __cplusplus
}
#endif

#endif
