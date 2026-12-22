// The web counterpart of native/scene_bridge.cpp: the same operations, over Filament's JS bindings.
// Loaded after filament.js as a classic script, and called from SceneBridge.kt.
//
// Objects made by embind live in the WebAssembly heap until delete() is called on them, so every
// temporary one is deleted here.

(() => {
    'use strict';

    let engineReady = null;

    /** Loads Filament's WebAssembly module, once per page. */
    function init() {
        engineReady ??= new Promise((resolve, reject) => {
            const wasmFailure = (event) => {
                // filament.js neither catches nor reports a module that fails to load.
                if (!Filament.isReady) reject(event.reason);
            };
            window.addEventListener('unhandledrejection', wasmFailure);
            Filament.init([], () => {
                window.removeEventListener('unhandledrejection', wasmFailure);
                resolve();
            });
        }).catch((error) => {
            engineReady = null;
            throw error;
        });
        return engineReady;
    }

    /** Runs `block` on an embind object, which is then deleted. */
    function using(object, block) {
        try {
            return block(object);
        } finally {
            object.delete();
        }
    }

    class Scene {
        constructor(config) {
            this.config = config;

            // Filament draws to a canvas of its own, in a context that Compose never touches.
            this.canvas = document.createElement('canvas');
            this.canvas.style.display = 'none';
            document.body.appendChild(this.canvas);
            if (!this.canvas.getContext('webgl2', { alpha: true, antialias: false, depth: true })) {
                this.canvas.remove();
                throw new Error('WebGL 2 is not available');
            }

            const engine = this.engine = Filament.Engine.create(this.canvas, { alpha: true });
            this.swapChain = engine.createSwapChain();
            this.renderer = engine.createRenderer();
            this.renderer.setClearOptions({ clearColor: [0, 0, 0, 0], clear: true });
            this.scene = engine.createScene();
            this.cameraEntity = Filament.EntityManager.get().create();
            this.camera = engine.createCamera(this.cameraEntity);

            const view = this.view = engine.createView();
            view.setScene(this.scene);
            view.setCamera(this.camera);
            view.setBlendMode(Filament.View$BlendMode.TRANSLUCENT);
            view.setTransparentPickingEnabled(true);
            view.setAntiAliasing(config.antiAliasing === 'FXAA'
                ? Filament.View$AntiAliasing.FXAA : Filament.View$AntiAliasing.NONE);
            if (config.antiAliasing === 'TAA') view.setTemporalAntiAliasingOptions({ enabled: true });
            if (config.bloom) view.setBloomOptions({ enabled: true, ...config.bloom });
            if (config.fog) view.setFogOptions({ enabled: true, ...config.fog });

            this.mainLight = Filament.EntityManager.get().create();
            Filament.LightManager.Builder(Filament.LightManager$Type.DIRECTIONAL)
                .color(config.mainColor)
                .intensity(config.mainIntensity)
                .direction([0, -1, 0])
                .castShadows(config.mainCastsShadows)
                .build(engine, this.mainLight);
            this.scene.addEntity(this.mainLight);

            this.indirectLight = Filament.IndirectLight.Builder()
                .irradianceSh(2, new Float32Array(config.irradiance))
                .intensity(config.irradianceIntensity)
                .build(engine);
            this.scene.setIndirectLight(this.indirectLight);

            this.lights = engine.getLightManager();
            this.renderables = engine.getRenderableManager();
            this.transforms = engine.getTransformManager();

            this.materialProvider = new Filament.gltfio$UbershaderProvider(engine);
            this.assetLoader = new Filament.gltfio$AssetLoader(engine, this.materialProvider);
            this.stbProvider = new Filament.gltfio$StbProvider(engine);
            this.ktx2Provider = new Filament.gltfio$Ktx2Provider(engine);

            // Never added to the scene: only its material is of use.
            this.ghost = null;
            this.file = null;
            this.asset = null;
            this.resourceLoader = null;
            this.generation = 0;
            this.picks = [];
            this.clearNodes();
        }

        clearNodes() {
            this.entities = [];
            this.entityByNode = new Map();
            this.nodeByEntity = new Map();
            // Handles are positions in this list. Only the clones are ours to destroy.
            this.materials = [];
            this.freeMaterials = [];
            this.originalHandles = new Map();
        }

        destroy() {
            this.unload();
            if (this.ghost) this.assetLoader.destroyAsset(this.ghost);
            const engine = this.engine;
            this.lights.delete();
            this.renderables.delete();
            this.transforms.delete();
            this.stbProvider.delete();
            this.ktx2Provider.delete();
            this.materialProvider.destroyMaterials?.();
            Filament.Engine.destroy(engine);
            // Browsers keep the memory of a context, and only allow a few, until they collect it.
            engine.context.getExtension('WEBGL_lose_context')?.loseContext();
            this.canvas.remove();
        }

        resize(width, height) {
            this.canvas.width = width;
            this.canvas.height = height;
            this.view.setViewport([0, 0, width, height]);
        }

        // Loading: allocate the file, write it, and commit.

        allocate(size) {
            this.file?.delete();
            this.file = new Filament.driver$BufferDescriptor(size);
        }

        write(offset, bytes) {
            // Growing the heap detaches earlier views of it, so it is looked up every time.
            this.file.getBytes().set(new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength), offset);
        }

        commit(nodeCount) {
            // gltfio keeps its own copy, so this one only has to live until the asset is created.
            const file = this.file;
            this.file = null;
            this.unload();
            this.asset = using(file, () => this.assetLoader._createAsset(file)) ?? null;
            if (!this.asset) return false;

            // Nodes were renamed to their index before the file got here: see GlbDocument.kt.
            this.entities = using(this.asset._getEntities(), Filament.vectorToArray);
            for (const entity of this.entities) {
                const name = this.asset.getName(entity);
                if (!name) continue;
                const node = Number(name);
                if (!Number.isInteger(node) || node < 0 || node >= nodeCount) return false;
                this.entityByNode.set(node, entity);
                this.nodeByEntity.set(entity.getId(), node);
            }

            this.resourceLoader = new Filament.gltfio$ResourceLoader(this.engine, true);
            this.resourceLoader.addStbProvider('image/png', this.stbProvider);
            this.resourceLoader.addStbProvider('image/jpeg', this.stbProvider);
            this.resourceLoader.addKtx2Provider('image/ktx2', this.ktx2Provider);
            return this.resourceLoader.asyncBeginLoad(this.asset);
        }

        poll() {
            if (!this.resourceLoader) return this.asset !== null;
            this.resourceLoader.asyncUpdateLoad();
            this.engine.execute();
            if (this.resourceLoader.asyncGetLoadProgress() < 1) return false;

            this.resourceLoader.delete();
            this.resourceLoader = null;
            this.asset.releaseSourceData();
            using(this.asset._getEntities(), (entities) => this.scene._addEntities(entities));
            return true;
        }

        unload() {
            this.generation++;
            this.file?.delete();
            this.file = null;
            this.resourceLoader?.delete();
            this.resourceLoader = null;
            if (this.asset) {
                using(this.asset._getEntities(), (entities) => this.scene._removeEntities(entities));
                this.assetLoader.destroyAsset(this.asset);
                this.asset = null;
            }
            for (const material of this.materials) {
                if (material?.isClone) this.engine.destroyMaterialInstance(material.instance);
            }
            for (const entity of this.entities) entity.delete();
            this.clearNodes();
            this.engine.execute();
        }

        /** Turns the file just written into the model whose material ghostMaterial() returns. */
        commitGhost() {
            const file = this.file;
            this.file = null;
            this.ghost = using(file, () => this.assetLoader._createAsset(file)) ?? null;
            return this.ghost !== null;
        }

        modelBounds() {
            const { min, max } = this.asset.getBoundingBox();
            return new Float32Array([
                ...[0, 1, 2].map((i) => (min[i] + max[i]) / 2),
                ...[0, 1, 2].map((i) => (max[i] - min[i]) / 2),
            ]);
        }

        /** Runs `block` with the node's renderable, unless it has no geometry. */
        withRenderable(node, block) {
            const entity = this.entityByNode.get(node);
            if (!entity || !this.renderables.hasComponent(entity)) return null;
            return using(this.renderables.getInstance(entity), block);
        }

        nodeBounds(node) {
            return this.withRenderable(node, (renderable) => {
                const { center, halfExtent } = this.renderables.getAxisAlignedBoundingBox(renderable);
                const m = using(this.transforms.getInstance(this.entityByNode.get(node)),
                    (transform) => this.transforms.getWorldTransform(transform));
                const world = new Float32Array(6);
                for (let row = 0; row < 3; ++row) {
                    world[row] = m[12 + row];
                    for (let column = 0; column < 3; ++column) {
                        world[row] += m[column * 4 + row] * center[column];
                        world[row + 3] += Math.abs(m[column * 4 + row]) * halfExtent[column];
                    }
                }
                return world;
            });
        }

        primitiveCount(node) {
            return this.withRenderable(node, (renderable) => this.renderables.getPrimitiveCount(renderable)) ?? 0;
        }

        materialAt(node, primitive) {
            const instance = this.withRenderable(node,
                (renderable) => this.renderables.getMaterialInstanceAt(renderable, primitive));
            // Every call makes a new JS object; the address inside is what identifies the material.
            const address = instance.$$.ptr;
            let handle = this.originalHandles.get(address);
            if (handle === undefined) {
                handle = this.materials.push({ instance, isClone: false }) - 1;
                this.originalHandles.set(address, handle);
            }
            return handle;
        }

        setMaterialAt(node, primitive, material) {
            this.withRenderable(node, (renderable) =>
                this.renderables.setMaterialInstanceAt(renderable, primitive, this.materials[material].instance));
        }

        createMaterial(original, baseColor, emissive) {
            const instance = this.materials[original].instance.duplicate();
            // The one of primitives that cannot be drawn has neither, and setting them would abort.
            const isUsable = instance.getMaterial().getName().startsWith('base_');
            if (baseColor && isUsable) instance.setFloat4Parameter('baseColorFactor', baseColor);
            if (emissive && isUsable) instance.setFloat3Parameter('emissiveFactor', emissive);
            const handle = this.freeMaterials.pop() ?? this.materials.length;
            this.materials[handle] = { instance, isClone: true };
            return handle;
        }

        destroyMaterial(material) {
            this.engine.destroyMaterialInstance(this.materials[material].instance);
            this.materials[material] = null;
            this.freeMaterials.push(material);
        }

        ghostMaterial() {
            const [entity] = this.ghost.getRenderableEntities();
            const instance = using(this.renderables.getInstance(entity),
                (renderable) => this.renderables.getMaterialInstanceAt(renderable, 0));
            return this.materials.push({ instance, isClone: false }) - 1;
        }

        setVisible(node, visible) {
            // Views draw layer 0 only.
            this.withRenderable(node,
                (renderable) => this.renderables.setLayerMask(renderable, 0x1, visible ? 0x1 : 0x0));
        }

        setTransparentPicking(enabled) {
            this.view.setTransparentPickingEnabled(enabled);
        }

        setCamera(eyeX, eyeY, eyeZ, targetX, targetY, targetZ, projection, near, far) {
            this.camera.setCustomProjection(projection, near, far);
            this.camera.lookAt([eyeX, eyeY, eyeZ], [targetX, targetY, targetZ], [0, 1, 0]);
        }

        setLights(x, y, z, cameraAxes) {
            using(this.lights.getInstance(this.mainLight), (light) => this.lights.setDirection(light, [x, y, z]));
            // Turns the irradiance, defined in camera space, along with the camera.
            this.indirectLight.setRotation(cameraAxes);
        }

        pick(x, y) {
            const pick = { generation: this.generation, node: undefined };
            this.picks.push(pick);
            this.view.pick(x, this.canvas.height - 1 - y, ({ renderable, depth }) => {
                pick.depth = depth;
                const isCurrent = pick.generation === this.generation;
                pick.node = (isCurrent ? this.nodeByEntity.get(renderable.getId()) : undefined) ?? -1;
                renderable.delete();
            });
        }

        /** The oldest pick, with -1 as its node if it missed, or null while it has not finished. */
        takePick() {
            return this.picks[0]?.node === undefined ? null : this.picks.shift();
        }

        render() {
            if (!this.renderer.beginFrame(this.swapChain)) return false;
            this.renderer.renderView(this.view);
            this.renderer.endFrame();
            this.engine.execute();
            return true;
        }

        pump() {
            this.engine.execute();
        }

        /** The pixels of the frame just drawn, premultiplied. As copyTo(), it cannot be called later. */
        capture() {
            const { width, height } = this.canvas;
            const copy = new OffscreenCanvas(width, height).getContext('2d');
            copy.drawImage(this.canvas, 0, 0);
            const { data } = copy.getImageData(0, 0, width, height);
            for (let i = 0; i < data.length; i += 4) {
                const alpha = data[i + 3];
                if (alpha === 255) continue;
                for (let c = 0; c < 3; ++c) data[i + c] = data[i + c] * alpha / 255;
            }
            return { width, height, data };
        }

        /** Copies the frame just drawn. It only exists until the browser gets control back. */
        copyTo(gl, texture) {
            gl.bindTexture(gl.TEXTURE_2D, texture);
            gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, true);
            gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
            gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, gl.RGBA, gl.UNSIGNED_BYTE, this.canvas);
            gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
            gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
            gl.bindTexture(gl.TEXTURE_2D, null);
        }
    }

    globalThis.ComposeGltfBridge = {
        init,
        createScene: (config) => new Scene(JSON.parse(config)),
    };
})();
