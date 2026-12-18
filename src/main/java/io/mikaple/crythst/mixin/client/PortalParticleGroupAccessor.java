package io.mikaple.crythst.mixin.client;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Queue;

/**
 * Exposes one render group's particle queue to the portal rebase pass.
 *
 * <p>{@code ParticleGroup#particles} is protected because groups own their
 * storage. The rebase pass only reads the queue on the client thread and uses
 * the public {@code Particle} mutators, so it cannot corrupt a group's
 * bookkeeping.</p>
 */
@Mixin(ParticleGroup.class)
public interface PortalParticleGroupAccessor {
    @Accessor("particles")
    Queue<Particle> crythst$particles();
}
