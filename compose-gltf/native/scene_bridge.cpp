#include "scene_bridge.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <deque>
#include <limits>
#include <memory>
#include <unordered_map>
#include <utility>
#include <vector>

#include <backend/PixelBufferDescriptor.h>
#include <filament/Camera.h>
#include <filament/Engine.h>
#include <filament/IndirectLight.h>
#include <filament/LightManager.h>
#include <filament/Material.h>
#include <filament/MaterialInstance.h>
#include <filament/RenderableManager.h>
#include <filament/Renderer.h>
#include <filament/RenderTarget.h>
#include <filament/Scene.h>
#include <filament/SwapChain.h>
#include <filament/Texture.h>
#include <filament/TransformManager.h>
#include <filament/View.h>
#include <filament/Viewport.h>
#include <gltfio/AssetLoader.h>
#include <gltfio/FilamentAsset.h>
#include <gltfio/MaterialProvider.h>
#include <gltfio/ResourceLoader.h>
#include <gltfio/TextureProvider.h>
#include <gltfio/materials/uberarchive.h>
#include <math/mat3.h>
#include <math/mat4.h>
#include <math/vec3.h>
#include <utils/EntityManager.h>
#include <utils/NameComponentManager.h>

#ifdef __linux__
#include <dlfcn.h>
#endif

using namespace filament;
using namespace filament::math;
using namespace utils;

namespace {

/// A frame read back from the GPU. Owned jointly by the scene and the pending read, as either may
/// be done with it first.
struct Frame {
    int32_t width;
    int32_t height;
    std::vector<uint8_t> pixels;
    bool ready = false;
};

/// A pick query, which may outlive the model it was made on.
struct Pick {
    bool done = false;
    uint32_t generation;
    Entity entity;
    float depth = 0;
};

#ifdef __linux__
/**
 * Filament asks for OpenGL 4.6 and then for each older version until there is one. The driver answers
 * the ones it lacks with an X error, for which Xlib ends the whole process unless there is a handler.
 */
class IgnoreXErrors {
    using Handler = int (*)(void* display, void* event);
    using SetHandler = Handler (*)(Handler);
    void* const library = dlopen("libX11.so.6", RTLD_LAZY | RTLD_LOCAL);
    SetHandler const setHandler = library ? reinterpret_cast<SetHandler>(dlsym(library, "XSetErrorHandler")) : nullptr;
    Handler const previous = setHandler ? setHandler([](void*, void*) { return 0; }) : nullptr;

public:
    // The library stays loaded: the engine uses it too.
    ~IgnoreXErrors() { if (setHandler) setHandler(previous); }
};

/**
 * Whether there is an X server, without which Filament ends the whole process. Wayland alone has none.
 *
 * The connection is never closed. Some servers, such as Xvfb, start over when the last one is, and refuse
 * new ones in the meantime.
 */
bool hasXServer() {
    static void* const library = dlopen("libX11.so.6", RTLD_LAZY | RTLD_LOCAL);
    static void* display = nullptr;
    if (library && !display) {
        display = reinterpret_cast<void* (*)(char const*)>(dlsym(library, "XOpenDisplay"))(nullptr);
    }
    return display;
}
#endif

Engine* createEngine() {
#ifdef __APPLE__
    return Engine::create();
#else
    // Where there is no Vulkan, which is the default on some systems, the engine aborts instead of failing.
    Engine::Builder builder;
    builder.backend(Engine::Backend::OPENGL);
#ifdef __linux__
    if (!hasXServer()) return nullptr;
    IgnoreXErrors const ignoreXErrors;
    // Otherwise there is a thread that goes through the versions of OpenGL again, for a context of its own,
    // at any time after the engine was created. By then nothing ignores the errors.
    builder.feature("backend.disable_parallel_shader_compile", true);
#endif
    return builder.build();
#endif
}

} // namespace

struct SvScene {
    SvConfig config;

    Engine* engine = nullptr;
    Renderer* renderer = nullptr;
    Scene* scene = nullptr;
    View* view = nullptr;
    Camera* camera = nullptr;
    Entity cameraEntity;
    Entity mainLight;
    IndirectLight* indirectLight = nullptr;
    SwapChain* swapChain = nullptr;
    int32_t width = 1;
    int32_t height = 1;
    bool offscreen = false;
    /// What offscreen frames are drawn to, since not every system gives its own buffers an alpha channel.
    Texture* targetColor = nullptr;
    RenderTarget* target = nullptr;

    NameComponentManager* names = nullptr;
    gltfio::MaterialProvider* materialProvider = nullptr;
    gltfio::AssetLoader* assetLoader = nullptr;
    gltfio::ResourceLoader* resourceLoader = nullptr;
    gltfio::TextureProvider* stbProvider = nullptr;
    gltfio::TextureProvider* ktx2Provider = nullptr;

    std::unique_ptr<uint8_t, decltype(&std::free)> file{ nullptr, &std::free };
    int64_t fileSize = 0;

    gltfio::FilamentAsset* asset = nullptr;
    uint32_t generation = 0;
    std::vector<Entity> entityByNode;
    std::unordered_map<uint32_t, int32_t> nodeByEntity;

    /// Handles are positions in this list. Only the clones are ours to destroy.
    struct Material {
        MaterialInstance* instance;
        bool isClone;
    };
    std::vector<Material> materials;
    std::vector<int32_t> freeMaterials;
    std::unordered_map<MaterialInstance*, int32_t> originalHandles;

    std::deque<std::shared_ptr<Pick>> picks;
    std::deque<std::shared_ptr<Frame>> frames;
    std::shared_ptr<Frame> capture;

    /// Never added to the scene: only its material is of use.
    gltfio::FilamentAsset* ghost = nullptr;

    Entity entityOf(int32_t const node) const {
        return node >= 0 && size_t(node) < entityByNode.size() ? entityByNode[node] : Entity{};
    }

    RenderableManager::Instance renderableOf(int32_t const node) const {
        Entity const entity = entityOf(node);
        return entity ? engine->getRenderableManager().getInstance(entity) : RenderableManager::Instance{};
    }
};

static void setSwapChain(SvScene* s, SwapChain* swapChain) {
    SwapChain* const previous = std::exchange(s->swapChain, swapChain);
    if (previous) {
        s->engine->destroy(previous);
        // The native surface may go away as soon as this returns.
        s->engine->flushAndWait();
    }
    // Frames already read, or on their way, belong to the previous size.
    s->frames.clear();
}

static void setTarget(SvScene* s, Texture* color) {
    RenderTarget* const target = color
            ? RenderTarget::Builder().texture(RenderTarget::AttachmentPoint::COLOR, color).build(*s->engine)
            : nullptr;
    s->view->setRenderTarget(target);
    if (auto* const previous = std::exchange(s->target, target)) s->engine->destroy(previous);
    if (auto* const previous = std::exchange(s->targetColor, color)) s->engine->destroy(previous);
}

SvScene* sv_create(SvConfig const* config) {
    Engine* const engine = createEngine();
    if (!engine) return nullptr;

    auto* const s = new SvScene();
    s->config = *config;
    s->engine = engine;
    s->renderer = engine->createRenderer();
    // The background belongs to whoever shows the frame: everything but the model is transparent.
    Renderer::ClearOptions clearOptions;
    clearOptions.clear = true;
    clearOptions.clearColor = { 0, 0, 0, 0 };
    s->renderer->setClearOptions(clearOptions);

    s->scene = engine->createScene();
    s->cameraEntity = EntityManager::get().create();
    s->camera = engine->createCamera(s->cameraEntity);

    s->view = engine->createView();
    s->view->setScene(s->scene);
    s->view->setCamera(s->camera);
    s->view->setBlendMode(View::BlendMode::TRANSLUCENT);
    s->view->setTransparentPickingEnabled(true);
    s->view->setAntiAliasing(config->antiAliasing == 1 ? View::AntiAliasing::FXAA : View::AntiAliasing::NONE);
    if (config->antiAliasing == 2) {
        View::TemporalAntiAliasingOptions options;
        options.enabled = true;
        s->view->setTemporalAntiAliasingOptions(options);
    }
    if (config->bloom) {
        View::BloomOptions options;
        options.enabled = true;
        options.strength = config->bloomStrength;
        options.threshold = config->bloomThreshold;
        s->view->setBloomOptions(options);
    }
    if (config->fog) {
        View::FogOptions options;
        options.enabled = true;
        options.distance = config->fogDistance;
        options.density = config->fogDensity;
        options.color = { config->fogColor[0], config->fogColor[1], config->fogColor[2] };
        s->view->setFogOptions(options);
    }

    s->mainLight = EntityManager::get().create();
    LightManager::Builder(LightManager::Type::DIRECTIONAL)
            .color({ config->mainColor[0], config->mainColor[1], config->mainColor[2] })
            .intensity(config->mainIntensity)
            .direction({ 0, -1, 0 })
            .castShadows(config->mainCastsShadows)
            .build(*engine, s->mainLight);
    s->scene->addEntity(s->mainLight);

    s->indirectLight = IndirectLight::Builder()
            .irradiance(2, reinterpret_cast<float3 const*>(config->irradiance))
            .intensity(config->irradianceIntensity)
            .build(*engine);
    s->scene->setIndirectLight(s->indirectLight);

    s->names = new NameComponentManager(EntityManager::get());
    s->materialProvider = gltfio::createUbershaderProvider(
            engine, UBERARCHIVE_DEFAULT_DATA, UBERARCHIVE_DEFAULT_SIZE);
    s->assetLoader = gltfio::AssetLoader::create({ engine, s->materialProvider, s->names });
    s->stbProvider = gltfio::createStbProvider(engine);
    s->ktx2Provider = gltfio::createKtx2Provider(engine);
    return s;
}

void sv_destroy(SvScene* s) {
    sv_unload(s);
    setTarget(s, nullptr);
    setSwapChain(s, nullptr);
    if (s->ghost) s->assetLoader->destroyAsset(s->ghost);

    Engine* engine = s->engine;
    delete s->stbProvider;
    delete s->ktx2Provider;
    s->materialProvider->destroyMaterials();
    delete s->materialProvider;
    gltfio::AssetLoader::destroy(&s->assetLoader);
    delete s->names;

    engine->destroy(s->mainLight);
    engine->destroy(s->indirectLight);
    engine->destroy(s->view);
    engine->destroy(s->scene);
    engine->destroyCameraComponent(s->cameraEntity);
    engine->destroy(s->renderer);
    EntityManager::get().destroy(s->mainLight);
    EntityManager::get().destroy(s->cameraEntity);
    Engine::destroy(&engine);
    delete s;
}

void sv_set_layer(SvScene* s, void* layer) {
    s->offscreen = false;
    setSwapChain(s, layer ? s->engine->createSwapChain(layer, SwapChain::CONFIG_TRANSPARENT) : nullptr);
}

void sv_set_offscreen(SvScene* s, int32_t const width, int32_t const height) {
    s->offscreen = true;
    // The engine needs one to draw a frame, even if nothing goes to it.
    if (!s->swapChain) setSwapChain(s, s->engine->createSwapChain(1u, 1u));
    // Frames already read, or on their way, belong to the previous size.
    s->frames.clear();

    int32_t const limit = int32_t(Texture::getMaxTextureSize(*s->engine, Texture::Sampler::SAMPLER_2D));
    int32_t const targetWidth = std::clamp(width, 1, limit);
    int32_t const targetHeight = std::clamp(height, 1, limit);
    setTarget(s, Texture::Builder()
            .width(uint32_t(targetWidth))
            .height(uint32_t(targetHeight))
            .levels(1)
            .format(Texture::InternalFormat::RGBA8)
            .usage(Texture::Usage::COLOR_ATTACHMENT | Texture::Usage::SAMPLEABLE | Texture::Usage::BLIT_SRC)
            .build(*s->engine));
    sv_resize(s, targetWidth, targetHeight);
}

void sv_resize(SvScene* s, int32_t const width, int32_t const height) {
    s->width = std::max(1, width);
    s->height = std::max(1, height);
    s->view->setViewport({ 0, 0, uint32_t(s->width), uint32_t(s->height) });
}

bool sv_has_surface(SvScene const* s) {
    return s->swapChain != nullptr;
}

uint8_t* sv_load_allocate(SvScene* s, int64_t const size) {
    s->file.reset(static_cast<uint8_t*>(std::malloc(size_t(size))));
    s->fileSize = size;
    return s->file.get();
}

bool sv_load_commit(SvScene* s, int32_t const nodeCount) {
    // gltfio keeps its own copy, so ours only has to live until createAsset() returns.
    auto const file = std::exchange(s->file, { nullptr, &std::free });
    if (!file || s->fileSize > std::numeric_limits<uint32_t>::max()) return false;

    sv_unload(s);
    s->asset = s->assetLoader->createAsset(file.get(), uint32_t(s->fileSize));
    if (!s->asset) return false;

    // Nodes were renamed to their index before the file got here: see GlbDocument.kt.
    s->entityByNode.assign(size_t(nodeCount), {});
    Entity const* const entities = s->asset->getEntities();
    for (size_t i = 0, n = s->asset->getEntityCount(); i < n; ++i) {
        char const* const name = s->asset->getName(entities[i]);
        if (!name) continue;
        char* end = nullptr;
        long const node = std::strtol(name, &end, 10);
        if (end == name || *end != '\0' || node < 0 || node >= nodeCount) return false;
        s->entityByNode[size_t(node)] = entities[i];
        s->nodeByEntity[entities[i].getId()] = int32_t(node);
    }

    s->resourceLoader = new gltfio::ResourceLoader({ .engine = s->engine, .normalizeSkinningWeights = true });
    s->resourceLoader->addTextureProvider("image/png", s->stbProvider);
    s->resourceLoader->addTextureProvider("image/jpeg", s->stbProvider);
    s->resourceLoader->addTextureProvider("image/ktx2", s->ktx2Provider);
    return s->resourceLoader->asyncBeginLoad(s->asset);
}

bool sv_load_poll(SvScene* s) {
    if (!s->resourceLoader) return s->asset != nullptr;
    s->resourceLoader->asyncUpdateLoad();
    s->engine->pumpMessageQueues();
    if (s->resourceLoader->asyncGetLoadProgress() < 1.0f) return false;

    delete std::exchange(s->resourceLoader, nullptr);
    s->asset->releaseSourceData();
    s->scene->addEntities(s->asset->getEntities(), s->asset->getEntityCount());
    return true;
}

void sv_unload(SvScene* s) {
    s->generation++;
    if (s->resourceLoader) {
        s->resourceLoader->asyncCancelLoad();
        delete std::exchange(s->resourceLoader, nullptr);
    }
    if (s->asset) {
        s->scene->removeEntities(s->asset->getEntities(), s->asset->getEntityCount());
        // Renderables first: a material instance cannot be destroyed while one uses it.
        s->assetLoader->destroyAsset(std::exchange(s->asset, nullptr));
        s->assetLoader->gc();
    }
    for (auto const& material : s->materials) {
        if (material.isClone && material.instance) s->engine->destroy(material.instance);
    }
    s->materials.clear();
    s->freeMaterials.clear();
    s->originalHandles.clear();
    s->entityByNode.clear();
    s->nodeByEntity.clear();
}

static void writeBounds(float3 const center, float3 const halfExtent, float out[6]) {
    for (int i = 0; i < 3; ++i) {
        out[i] = center[i];
        out[i + 3] = halfExtent[i];
    }
}

void sv_model_bounds(SvScene const* s, float out[6]) {
    Aabb const box = s->asset ? s->asset->getBoundingBox() : Aabb{ float3{ -1 }, float3{ 1 } };
    writeBounds(box.center(), box.extent(), out);
}

bool sv_node_bounds(SvScene const* s, int32_t const node, float out[6]) {
    auto const renderable = s->renderableOf(node);
    if (!renderable) return false;
    Box const& box = s->engine->getRenderableManager().getAxisAlignedBoundingBox(renderable);
    auto const& transforms = s->engine->getTransformManager();
    Box const world = rigidTransform(box, transforms.getWorldTransform(transforms.getInstance(s->entityOf(node))));
    writeBounds(world.center, world.halfExtent, out);
    return true;
}

int32_t sv_primitive_count(SvScene const* s, int32_t const node) {
    auto const renderable = s->renderableOf(node);
    return renderable ? int32_t(s->engine->getRenderableManager().getPrimitiveCount(renderable)) : 0;
}

int32_t sv_material_at(SvScene* s, int32_t const node, int32_t const primitive) {
    MaterialInstance* const instance =
            s->engine->getRenderableManager().getMaterialInstanceAt(s->renderableOf(node), size_t(primitive));
    auto const [entry, isNew] = s->originalHandles.try_emplace(instance, int32_t(s->materials.size()));
    if (isNew) s->materials.push_back({ instance, false });
    return entry->second;
}

void sv_set_material_at(SvScene* s, int32_t const node, int32_t const primitive, int32_t const material) {
    s->engine->getRenderableManager().setMaterialInstanceAt(
            s->renderableOf(node), size_t(primitive), s->materials[size_t(material)].instance);
}

int32_t sv_create_material(SvScene* s, int32_t const original, float const* baseColor, float const* emissive) {
    MaterialInstance* const clone = MaterialInstance::duplicate(s->materials[size_t(original)].instance);
    // Not every material has both: unlit ones, or the one of primitives that cannot be drawn.
    Material const* const material = clone->getMaterial();
    if (baseColor && material->hasParameter("baseColorFactor")) {
        clone->setParameter("baseColorFactor", float4{ baseColor[0], baseColor[1], baseColor[2], baseColor[3] });
    }
    if (emissive && material->hasParameter("emissiveFactor")) {
        clone->setParameter("emissiveFactor", float3{ emissive[0], emissive[1], emissive[2] });
    }
    if (s->freeMaterials.empty()) {
        s->materials.push_back({ clone, true });
        return int32_t(s->materials.size() - 1);
    }
    int32_t const handle = s->freeMaterials.back();
    s->freeMaterials.pop_back();
    s->materials[size_t(handle)] = { clone, true };
    return handle;
}

void sv_destroy_material(SvScene* s, int32_t const material) {
    s->engine->destroy(std::exchange(s->materials[size_t(material)].instance, nullptr));
    s->freeMaterials.push_back(material);
}

bool sv_load_ghost(SvScene* s, uint8_t const* file, int32_t const size) {
    s->ghost = s->assetLoader->createAsset(file, uint32_t(size));
    return s->ghost && s->ghost->getRenderableEntityCount() == 1;
}

int32_t sv_ghost_material(SvScene* s) {
    auto const& renderables = s->engine->getRenderableManager();
    auto const renderable = renderables.getInstance(s->ghost->getRenderableEntities()[0]);
    s->materials.push_back({ renderables.getMaterialInstanceAt(renderable, 0), false });
    return int32_t(s->materials.size() - 1);
}

void sv_set_visible(SvScene* s, int32_t const node, bool const visible) {
    auto const renderable = s->renderableOf(node);
    // Views draw layer 0 only.
    if (renderable) s->engine->getRenderableManager().setLayerMask(renderable, 0x1, visible ? 0x1 : 0x0);
}

void sv_set_transparent_picking(SvScene* s, bool const enabled) {
    s->view->setTransparentPickingEnabled(enabled);
}

void sv_set_camera(SvScene* s, float const eye[3], float const target[3], double const projection[16],
        double const nearPlane, double const farPlane) {
    mat4 matrix;
    std::copy_n(projection, 16, &matrix[0][0]);
    s->camera->setCustomProjection(matrix, nearPlane, farPlane);
    s->camera->lookAt({ eye[0], eye[1], eye[2] }, { target[0], target[1], target[2] }, { 0, 1, 0 });
}

void sv_set_lights(SvScene* s, float const mainDirection[3], float const cameraAxes[9]) {
    auto& lights = s->engine->getLightManager();
    lights.setDirection(lights.getInstance(s->mainLight),
            { mainDirection[0], mainDirection[1], mainDirection[2] });
    // Turns the irradiance, defined in camera space, along with the camera.
    s->indirectLight->setRotation(mat3f{
            float3{ cameraAxes[0], cameraAxes[1], cameraAxes[2] },
            float3{ cameraAxes[3], cameraAxes[4], cameraAxes[5] },
            float3{ cameraAxes[6], cameraAxes[7], cameraAxes[8] },
    });
}

void sv_pick(SvScene* s, int32_t const x, int32_t const y) {
    auto pick = std::make_shared<Pick>();
    pick->generation = s->generation;
    s->picks.push_back(pick);
    s->view->pick(uint32_t(x), uint32_t(s->height - 1 - y),
            [pick](View::PickingQueryResult const& result) {
                pick->entity = result.renderable;
                pick->depth = result.depth;
                pick->done = true;
            });
}

bool sv_take_pick(SvScene* s, int32_t* node, float* depth) {
    if (s->picks.empty() || !s->picks.front()->done) return false;
    auto const pick = s->picks.front();
    s->picks.pop_front();
    auto const found = s->nodeByEntity.find(pick->entity.getId());
    *node = pick->generation == s->generation && found != s->nodeByEntity.end() ? found->second : -1;
    *depth = pick->depth;
    return true;
}

/// Reads the frame being drawn. To be called before it ends.
static std::shared_ptr<Frame> readBack(SvScene* s) {
    auto frame = std::make_shared<Frame>();
    frame->width = s->width;
    frame->height = s->height;
    frame->pixels.resize(size_t(s->width) * size_t(s->height) * 4);
    auto* const owner = new std::shared_ptr<Frame>(frame);
    backend::PixelBufferDescriptor buffer(frame->pixels.data(), frame->pixels.size(),
                    backend::PixelDataFormat::RGBA, backend::PixelDataType::UBYTE,
                    [](void*, size_t, void* user) {
                        auto* const owner = static_cast<std::shared_ptr<Frame>*>(user);
                        (*owner)->ready = true;
                        delete owner;
                    },
                    owner);
    if (s->target) {
        s->renderer->readPixels(s->target, 0, 0, uint32_t(s->width), uint32_t(s->height), std::move(buffer));
    } else {
        s->renderer->readPixels(0, 0, uint32_t(s->width), uint32_t(s->height), std::move(buffer));
    }
    return frame;
}

bool sv_render(SvScene* s, int64_t const frameTimeNanos) {
    if (!s->swapChain) return false;
    // Reading back slower than we draw: wait instead of piling frames up.
    if (s->offscreen && s->frames.size() >= 3) return false;
    if (!s->renderer->beginFrame(s->swapChain, uint64_t(frameTimeNanos))) return false;
    s->renderer->render(s->view);
    if (s->offscreen) s->frames.push_back(readBack(s));
    s->renderer->endFrame();
    return true;
}

bool sv_pump(SvScene* s) {
    s->engine->flush();
    s->engine->pumpMessageQueues();
    return !s->frames.empty() || s->capture;
}

uint8_t const* sv_acquire_frame(SvScene* s, int32_t* width, int32_t* height) {
    // Only the newest finished frame is worth showing.
    while (s->frames.size() >= 2 && s->frames[1]->ready) s->frames.pop_front();
    if (s->frames.empty() || !s->frames.front()->ready) return nullptr;
    *width = s->frames.front()->width;
    *height = s->frames.front()->height;
    return s->frames.front()->pixels.data();
}

void sv_release_frame(SvScene* s) {
    s->frames.pop_front();
}

bool sv_capture(SvScene* s) {
    if (s->offscreen) {
        // Frames are read back anyway.
        if (!sv_render(s, 0)) return false;
        s->capture = s->frames.back();
        return true;
    }
    SwapChain* const swapChain = s->engine->createSwapChain(uint32_t(s->width), uint32_t(s->height),
            SwapChain::CONFIG_TRANSPARENT | SwapChain::CONFIG_READABLE);
    bool const drawn = s->renderer->beginFrame(swapChain);
    if (drawn) {
        s->renderer->render(s->view);
        s->capture = readBack(s);
        s->renderer->endFrame();
    }
    s->engine->destroy(swapChain);
    return drawn;
}

uint8_t const* sv_acquire_capture(SvScene* s, int32_t* width, int32_t* height) {
    if (!s->capture || !s->capture->ready) return nullptr;
    *width = s->capture->width;
    *height = s->capture->height;
    return s->capture->pixels.data();
}

void sv_release_capture(SvScene* s) {
    s->capture.reset();
}
