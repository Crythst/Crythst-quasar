package io.mikaple.crythst.client.render.structure.moving;

import com.mojang.blaze3d.vertex.PoseStack;
import io.mikaple.crythst.client.network.ClientBlockEntity;
import io.mikaple.crythst.client.network.ClientBlockEntitySnapshot;
import io.mikaple.crythst.client.network.ClientStructureCache;
import io.mikaple.crythst.client.network.ClientStructureSnapshot;
import io.mikaple.crythst.client.render.RenderFrameClock;
import io.mikaple.crythst.client.render.structure.selection.StructureOutlineTransform;
import io.mikaple.crythst.integration.fabric.client.ClientPhysicsView;
import io.mikaple.crythst.integration.minecraft.structure.StructureBlockSnapshots;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import io.mikaple.crythst.physics.structure.StructureCut;
import io.mikaple.crythst.physics.structure.StructureRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Renders piston moving blocks that live inside a physics structure.
 *
 * <p>{@code moving_piston} has no block model; vanilla draws it through
 * {@code PistonMovingBlockEntityRenderer} using the moved state, progress and
 * direction. A batched section mesh cannot represent that transient,
 * fractional translation. This renderer submits the same vanilla moving-block
 * feature at the structure voxel's camera-relative pose, offset by the piston
 * progress, so rotating/scaled structures keep a correct moving block instead
 * of an invisible or statically baked block.</p>
 */
public final class StructureMovingBlockRenderer {
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();

    private StructureMovingBlockRenderer() {
    }

    public static void register() {
        if (REGISTERED.compareAndSet(false, true)) {
            LevelRenderEvents.COLLECT_SUBMITS.register(StructureMovingBlockRenderer::collect);
        }
    }

    private static void collect(LevelSubmitContext context) {
        final LevelRenderState state = context.levelState();
        submit(Minecraft.getInstance(), state == null ? null : state.cameraRenderState,
                context.poseStack(), context.submitNodeCollector());
    }

    public static void submit(Minecraft minecraft, CameraRenderState cameraState,
                              PoseStack poseStack, SubmitNodeCollector collector) {
        final ClientLevel level = minecraft.level;
        if (level == null || cameraState == null || cameraState.pos == null
                || poseStack == null || collector == null) {
            return;
        }
        final Vec3 camera = cameraState.pos;
        final Vector3d cameraPos = new Vector3d(camera.x, camera.y, camera.z);
        final long now = RenderFrameClock.frameNanos();

        // Singleplayer / integrated server: live render states plus the
        // server-thread block snapshot. Local body ids win over network data.
        final Set<Long> localBodyIds = new HashSet<>();
        for (PhysicsStructure structure : ClientPhysicsView.structures()) {
            if (structure.closed()) {
                continue;
            }
            final StructureRenderState render = structure.renderStateAt(now);
            final long bodyId = render.bodyId();
            localBodyIds.add(bodyId);
            final StructureBlockSnapshots.Snapshot snapshot =
                    StructureBlockSnapshots.get(level.dimension(), bodyId);
            if (snapshot == null || snapshot.movingBlocks().isEmpty()) {
                continue;
            }
            final StructureCut cut = snapshot.cut();
            final double scale = render.blockScale();
            final Transform3d pose = render.pose();
            for (StructureBlockSnapshots.MovingBlock moving : snapshot.movingBlocks()) {
                if (moving.state() == null || moving.state().isAir()) {
                    continue;
                }
                final int voxelX = snapshot.minX() + moving.x();
                final int voxelY = snapshot.minY() + moving.y();
                final int voxelZ = snapshot.minZ() + moving.z();
                if (!isVisibleUnderCut(cut, voxelX, voxelY, voxelZ)) {
                    continue;
                }
                submitMoving(level, pose, scale, voxelX, voxelY, voxelZ,
                        moving.state(), moving.progress(), moving.direction(),
                        moving.extending(), cameraPos, poseStack, collector);
            }
        }

        // Multiplayer: immutable snapshots and block-entity updates from the
        // server. Skip bodies already rendered from the integrated server so a
        // structure is never drawn twice in singleplayer.
        for (ClientStructureSnapshot network : ClientStructureCache.snapshots()) {
            final long bodyId = network.bodyId();
            if (localBodyIds.contains(bodyId)) {
                continue;
            }
            final ClientBlockEntitySnapshot blockEntities =
                    ClientStructureCache.blockEntities(bodyId);
            if (blockEntities == null || blockEntities.isEmpty()) {
                continue;
            }
            final StructureCut cut = network.cut();
            final double scale = network.blockScale();
            final Transform3d pose = ClientStructureCache.interpolatedPose(bodyId, now);
            for (ClientBlockEntity entry : blockEntities.entries()) {
                final int voxelX = network.bounds().minX() + entry.x();
                final int voxelY = network.bounds().minY() + entry.y();
                final int voxelZ = network.bounds().minZ() + entry.z();
                if (!network.bounds().contains(voxelX, voxelY, voxelZ)
                        || !isVisibleUnderCut(cut, voxelX, voxelY, voxelZ)) {
                    continue;
                }
                final BlockState state = network.blockStateAt(voxelX, voxelY, voxelZ);
                if (state == null || !state.is(Blocks.MOVING_PISTON)) {
                    continue;
                }
                final CompoundTag data = entry.data();
                if (!data.contains("blockState")) {
                    continue;
                }
                final BlockState moved = BlockState.CODEC
                        .parse(NbtOps.INSTANCE, data.get("blockState"))
                        .result().orElse(null);
                if (moved == null || moved.isAir()) {
                    continue;
                }
                final Direction facing = Direction.byName(
                        data.getStringOr("facing", "up"));
                submitMoving(level, pose, scale, voxelX, voxelY, voxelZ,
                        moved, data.getFloatOr("progress", 0.0f),
                        facing == null ? Direction.UP : facing,
                        data.getBooleanOr("extending", false),
                        cameraPos, poseStack, collector);
            }
        }
    }

    private static void submitMoving(ClientLevel level, Transform3d pose, double scale,
                                     int voxelX, int voxelY, int voxelZ,
                                     BlockState state, float progress, Direction direction,
                                     boolean extending, Vector3d cameraPos,
                                     PoseStack poseStack, SubmitNodeCollector collector) {
        final Vector3d worldCenter = pose.transformPoint(new Vector3d(
                (voxelX + 0.5) * scale,
                (voxelY + 0.5) * scale,
                (voxelZ + 0.5) * scale));
        final BlockPos tintPos = BlockPos.containing(
                worldCenter.x, worldCenter.y, worldCenter.z);

        final MovingBlockRenderState renderState = new MovingBlockRenderState();
        renderState.blockState = state;
        renderState.blockPos = tintPos;
        renderState.randomSeedPos = tintPos;
        renderState.biome = level.getBiome(tintPos);
        renderState.cardinalLighting = level.cardinalLighting();
        renderState.lightEngine = level.getLightEngine();

        final Matrix4f matrix = StructureOutlineTransform.cameraRelativeMatrix(
                pose, voxelX, voxelY, voxelZ, scale, cameraPos);
        poseStack.pushPose();
        try {
            poseStack.mulPose(matrix);
            // PistonMovingBlockEntity#getExtendedProgress: extending moves from
            // -1 to 0, retracting from +1 to 0. The entity is stored at the
            // destination cell.
            final float extended = extending ? progress - 1.0f : 1.0f - progress;
            poseStack.translate(
                    direction.getStepX() * extended,
                    direction.getStepY() * extended,
                    direction.getStepZ() * extended);
            collector.submitMovingBlock(poseStack, renderState, 0);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * Moving blocks cannot be partially clipped, so a cell sliced by the cut
     * plane is skipped entirely instead of being drawn on both cut pieces.
     */
    private static boolean isVisibleUnderCut(StructureCut cut, int voxelX, int voxelY, int voxelZ) {
        if (cut == null) {
            return true;
        }
        return !cut.cutsCell(voxelX, voxelY, voxelZ)
                && cut.keeps(voxelX + 0.5, voxelY + 0.5, voxelZ + 0.5);
    }
}
