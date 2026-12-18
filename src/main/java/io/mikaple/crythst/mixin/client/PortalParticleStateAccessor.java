package io.mikaple.crythst.mixin.client;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Access to a particle's previous-tick position.
 *
 * <p>{@link Particle#setPos(double, double, double)} updates the bounding box
 * and current position but deliberately leaves {@code xo/yo/zo} alone; those
 * fields are the start of the render interpolation. A portal teleport must
 * update both, otherwise one frame draws a particle streaking from the entry
 * side to the exit side.</p>
 */
@Mixin(Particle.class)
public interface PortalParticleStateAccessor {
    @Accessor("x")
    double crythst$x();

    @Accessor("y")
    double crythst$y();

    @Accessor("z")
    double crythst$z();

    @Accessor("xd")
    double crythst$xd();

    @Accessor("yd")
    double crythst$yd();

    @Accessor("zd")
    double crythst$zd();

    @Accessor("xo")
    double crythst$xo();

    @Accessor("xo")
    void crythst$setXo(double value);

    @Accessor("yo")
    double crythst$yo();

    @Accessor("yo")
    void crythst$setYo(double value);

    @Accessor("zo")
    double crythst$zo();

    @Accessor("zo")
    void crythst$setZo(double value);
}
