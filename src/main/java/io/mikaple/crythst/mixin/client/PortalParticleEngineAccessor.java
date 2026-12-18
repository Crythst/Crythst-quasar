package io.mikaple.crythst.mixin.client;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.ParticleRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.Queue;

/**
 * Read-only view of the client particle engine for portal particle rebasing.
 *
 * <p>{@code ParticleEngine} exposes no iteration API. The portal traversal uses
 * one bounded pass over the live groups plus the pending spawn queue, so no
 * particle is missed between the network packet and the next engine tick.</p>
 */
@Mixin(ParticleEngine.class)
public interface PortalParticleEngineAccessor {
    @Accessor("particles")
    Map<ParticleRenderType, ParticleGroup<?>> crythst$particleGroups();

    @Accessor("particlesToAdd")
    Queue<Particle> crythst$pendingParticles();
}
