package io.mikaple.crythst.client.render.portal;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.nio.file.Path;

/**
 * A {@link TextureHandle} facade over a portal capture {@link RenderTarget}.
 *
 * <p>The texture manager resolves the handle's {@code textureView()} on every
 * {@code PreparedRenderType} build, so swapping the view here immediately
 * changes what a portal RenderType samples without a resource reload. The
 * render target owns the GPU resources; this wrapper never closes them.</p>
 */
@Deprecated(forRemoval = true)
public final class PortalViewTexture implements TextureHandle {
    private final String label;
    private GpuTextureView textureView;
    private GpuSampler sampler;

    PortalViewTexture(String label, RenderTarget target, GpuSampler sampler) {
        this.label = label;
        setTarget(target, sampler);
    }

    void setTarget(RenderTarget target, GpuSampler sampler) {
        this.textureView = target.getColorTextureView();
        this.sampler = sampler;
    }

    @Override
    public GpuTextureView textureView() {
        return textureView;
    }

    @Override
    public GpuSampler sampler() {
        return sampler;
    }

    String label() {
        return label;
    }

    /** The render target owns these resources. Do not close them here. */
    public void close() {
        // Intentionally empty.
    }

    /** Registers the provider and forces the handle to be created immediately. */
    static void register(TextureManager textureManager, Identifier textureId,
                         PortalViewTexture texture) {
        textureManager.registerProvider(textureId, new Provider(texture));
        textureManager.getTexture(textureId);
    }

    private static final class State implements TextureProvider.IntermediaryResources {
        @Override
        public void close() {
        }
    }

    private static final class Provider implements TextureProvider<State, PortalViewTexture> {
        private final PortalViewTexture texture;

        private Provider(PortalViewTexture texture) {
            this.texture = texture;
        }

        @Override
        public State prepareState(ResourceManager resources, Identifier id) throws IOException {
            return new State();
        }

        @Override
        public State missingState() {
            return new State();
        }

        @Override
        public PortalViewTexture createTexture(State state, Identifier id) {
            return texture;
        }

        @Override
        public void dumpContents(Identifier id, Path path, PortalViewTexture handle) {
        }

        @Override
        public void releaseTexture(PortalViewTexture handle) {
            // The render target owns the GPU resources.
        }
    }
}
