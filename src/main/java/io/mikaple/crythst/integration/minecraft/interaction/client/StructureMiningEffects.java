package io.mikaple.crythst.integration.minecraft.interaction.client;

import io.mikaple.crythst.integration.minecraft.interaction.StructureParticleMath;
import io.mikaple.crythst.integration.minecraft.selection.StructureBlockHitResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;

/**
 * Client-side hit effects for a structure mining session.
 *
 * <p>Vanilla sends a {@code 2019}/{@code 2020} level event for every held
 * destroy tick; {@code 2020} (every fourth tick) also plays the block's hit
 * sound. The structure miner deliberately does not run vanilla block breaking,
 * so those events never reach the client. This class reproduces the same
 * effects against the live structure pose instead of a real {@link BlockPos}.</p>
 *
 * <p>Effects are local, bounded and only run while a structure target is being
 * mined. The particle uses the voxel's real block state and the hit's local
 * face, then transforms the sampled point through the structure pose, so
 * rotated and scaled structures emit debris from their actual surface.</p>
 */
public final class StructureMiningEffects {
    /** Vanilla uses a sound every fourth held-destroy tick. */
    private static final int SOUND_INTERVAL_TICKS = 4;
    private static final double PARTICLE_MARGIN = 0.1;
    private static final float PARTICLE_POWER = 0.2F;
    private static final float PARTICLE_SCALE = 0.6F;

    private static long lastBodyId = Long.MIN_VALUE;
    private static int lastVoxelX;
    private static int lastVoxelY;
    private static int lastVoxelZ;
    private static long lastTick = Long.MIN_VALUE;
    private static long nextSoundTick;

    private StructureMiningEffects() {
    }

    /**
     * Emits one held-mining tick of particles, and the vanilla hit sound on
     * every fourth tick. Safe to call more than once in one client tick; only
     * the first call has an effect.
     */
    public static void tick(Minecraft minecraft, StructureBlockHitResult hit) {
        if (minecraft == null || minecraft.level == null || hit == null
                || hit.structurePose() == null || hit.blockState() == null
                || hit.blockState().isAir()) {
            return;
        }
        final var player = minecraft.player;
        if (player == null) {
            return;
        }
        final long tick = player.tickCount;
        if (tick == lastTick) {
            return;
        }
        lastTick = tick;

        if (!sameTarget(hit)) {
            lastBodyId = hit.bodyId();
            lastVoxelX = hit.voxelX();
            lastVoxelY = hit.voxelY();
            lastVoxelZ = hit.voxelZ();
            // Vanilla's first held-destroy event is 2020, so the first tick
            // already plays the hit sound.
            nextSoundTick = tick;
        }

        final BlockState state = hit.blockState();
        if (state.getRenderShape() != RenderShape.INVISIBLE
                && state.shouldSpawnTerrainParticles()) {
            spawnParticle(minecraft, minecraft.level, hit, state, player.getRandom());
        }
        if (tick >= nextSoundTick) {
            nextSoundTick = tick + SOUND_INTERVAL_TICKS;
            playHitSound(state, minecraft.level, hit.getLocation());
        }
    }

    /** Drops per-target scheduling state, for example when mining is cancelled. */
    public static void stop() {
        lastBodyId = Long.MIN_VALUE;
        lastVoxelX = 0;
        lastVoxelY = 0;
        lastVoxelZ = 0;
        lastTick = Long.MIN_VALUE;
        nextSoundTick = 0L;
    }

    private static boolean sameTarget(StructureBlockHitResult hit) {
        return lastBodyId == hit.bodyId()
                && lastVoxelX == hit.voxelX()
                && lastVoxelY == hit.voxelY()
                && lastVoxelZ == hit.voxelZ();
    }

    private static void spawnParticle(Minecraft minecraft, ClientLevel level,
                                      StructureBlockHitResult hit,
                                      BlockState state, RandomSource random) {
        final AABB bounds = particleBounds(level, hit, state);
        double x = random.nextDouble() * (bounds.maxX - bounds.minX - PARTICLE_MARGIN * 2.0)
                + PARTICLE_MARGIN + bounds.minX;
        double y = random.nextDouble() * (bounds.maxY - bounds.minY - PARTICLE_MARGIN * 2.0)
                + PARTICLE_MARGIN + bounds.minY;
        double z = random.nextDouble() * (bounds.maxZ - bounds.minZ - PARTICLE_MARGIN * 2.0)
                + PARTICLE_MARGIN + bounds.minZ;

        // Match ClientLevel#addBreakingParticles: bias the sampled point just
        // outside the visible face so debris appears to leave the surface.
        switch (hit.localFace()) {
            case DOWN -> y = bounds.minY - PARTICLE_MARGIN;
            case UP -> y = bounds.maxY + PARTICLE_MARGIN;
            case NORTH -> z = bounds.minZ - PARTICLE_MARGIN;
            case SOUTH -> z = bounds.maxZ + PARTICLE_MARGIN;
            case WEST -> x = bounds.minX - PARTICLE_MARGIN;
            case EAST -> x = bounds.maxX + PARTICLE_MARGIN;
        }

        final Vector3d world = StructureParticleMath.worldPosition(
                hit.structurePose(), hit.voxelX(), hit.voxelY(), hit.voxelZ(),
                hit.blockScale(), x, y, z);

        // TerrainParticle only needs the state for the sprite and the real
        // BlockPos for positional tint lookup. The state itself is the live
        // structure voxel, not the (usually air) world block under the hit.
        final Particle particle = new TerrainParticle(level,
                world.x, world.y, world.z, 0.0, 0.0, 0.0,
                state, hit.getBlockPos());
        particle.setPower(PARTICLE_POWER);
        particle.scale(PARTICLE_SCALE);
        if (minecraft.particleEngine != null) {
            minecraft.particleEngine.add(particle);
        }
    }

    private static AABB particleBounds(ClientLevel level, StructureBlockHitResult hit,
                                       BlockState state) {
        try {
            final VoxelShape shape = state.getShape(level, hit.getBlockPos());
            if (!shape.isEmpty()) {
                return shape.bounds();
            }
        } catch (RuntimeException ignored) {
            // A modded state can fail to resolve a shape outside its own level.
        }
        return new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
    }

    private static void playHitSound(BlockState state, ClientLevel level, Vec3 location) {
        final BlockSoundSet sound = state.getSounds(level);
        if (sound.hitSound().isEmpty()) {
            return;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getSoundManager() == null) {
            return;
        }
        minecraft.getSoundManager().play(new SimpleSoundInstance(
                sound.hitSound().get(),
                SoundSource.BLOCKS,
                (sound.volume() + 1.0F) / 8.0F,
                sound.pitch() * 0.5F,
                SoundInstance.createUnseededRandom(),
                BlockPos.containing(location)));
    }
}
