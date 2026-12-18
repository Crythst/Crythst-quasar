package io.mikaple.crythst.integration.minecraft.collision;

import io.mikaple.crythst.integration.minecraft.entity.EntityStructureSolver;
import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.material.PhysicsMaterial;
import io.mikaple.crythst.physics.voxel.VoxelBox;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Movement-level tests for the structure collision kernel.
 *
 * <p>These tests never touch Minecraft: they exercise the same pure geometry
 * that {@code Entity.move} calls, so a regression in sliding, support, ceiling
 * handling or tunneling is visible without a game client.</p>
 */
class StructureMotionSolverTest {
    private static final double EPS = 1.0e-6;

    private static VoxelBox box(int x, int y, int z, int sx, int sy, int sz) {
        return new VoxelBox(x, y, z, sx, sy, sz, PhysicsMaterial.STONE, 1.0);
    }

    private static Aabb entityBox(double minX, double minY, double minZ,
                                  double maxX, double maxY, double maxZ) {
        return new Aabb(new Vector3d(minX, minY, minZ), new Vector3d(maxX, maxY, maxZ));
    }

    private static StructureCollisionSource source(Transform3d pose,
                                                   List<VoxelBox> boxes,
                                                   double blockScale) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (VoxelBox box : boxes) {
            for (int corner = 0; corner < 8; corner++) {
                final Vector3d point = pose.transformPoint(new Vector3d(
                        ((corner & 1) == 0 ? box.minX() : box.minX() + box.sizeX()) * blockScale,
                        ((corner & 2) == 0 ? box.minY() : box.minY() + box.sizeY()) * blockScale,
                        ((corner & 4) == 0 ? box.minZ() : box.minZ() + box.sizeZ()) * blockScale
                ));
                minX = Math.min(minX, point.x);
                minY = Math.min(minY, point.y);
                minZ = Math.min(minZ, point.z);
                maxX = Math.max(maxX, point.x);
                maxY = Math.max(maxY, point.y);
                maxZ = Math.max(maxZ, point.z);
            }
        }
        final StructureCollisionBox structure = new StructureCollisionBox(
                1L, pose, boxes, blockScale,
                new Aabb(new Vector3d(minX, minY, minZ), new Vector3d(maxX, maxY, maxZ)));
        return new StructureCollisionSource() {
            @Override
            public List<StructureCollisionBox> candidates(Aabb query) {
                return structure.worldBounds().intersects(query)
                        ? List.of(structure) : List.of();
            }

            @Override
            public double maxCorrection() {
                return 4.0;
            }

            @Override
            public String side() {
                return "test";
            }
        };
    }

    private static StructureMotionSolver.Result solve(Aabb box, Vector3d motion,
                                                     boolean onGround, double stepHeight,
                                                     StructureCollisionSource source) {
        return StructureMotionSolver.solve(
                new StructureMotionSolver.Input(box, motion, stepHeight, onGround, motion.y, true),
                source);
    }

    @Test
    void wallStopsIntoSurfaceMotionAndPreservesTangentialMotion() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 2, 2)), 1.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(1.05, 0.0, 0.2, 1.65, 1.8, 0.8),
                new Vector3d(-0.3, 0.0, 0.2),
                false, 0.6, source);

        assertTrue(result.touched());
        assertTrue(result.horizontalCollision());
        assertTrue(result.motion().x <= 0.001, "must not cross the wall: " + result.motion());
        assertTrue(result.motion().x >= -0.06, "must not be flung away: " + result.motion());
        assertEquals(0.2, result.motion().z, 1.0e-3, "tangential motion is preserved");
        assertEquals(1.0, result.contacts().get(0).normal().x, 0.2);
    }

    @Test
    void jumpingIntoAWallKeepsVerticalSpeedAcrossABoxSeam() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 2, 2), box(0, 2, 0, 1, 2, 2)), 1.0);
        final Vector3d jump = new Vector3d(-0.3, 0.42, 0.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(1.0, 0.0, 0.2, 1.6, 1.8, 0.8), jump, true, 0.6, source);

        assertTrue(result.horizontalCollision());
        assertFalse(result.stepped());
        assertEquals(0.0, result.motion().x, EPS);
        assertEquals(jump.y, result.motion().y, EPS);
        assertEquals(jump.y, StructureMotionSolver.filterVelocity(jump, result.contacts()).y, EPS);
    }

    @Test
    void holdingForwardAgainstAWallPreservesExactYOnEveryRisingTick() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 4, 2)), 1.0);
        Aabb player = entityBox(1.0, 0.0, 0.2, 1.6, 1.8, 0.8);
        double jumpY = 0.42f;
        for (int tick = 0; tick < 6; tick++) {
            final var result = solve(player, new Vector3d(-0.3, jumpY, 0.0), tick == 0, 0.6, source);
            assertTrue(result.horizontalCollision());
            assertFalse(result.verticalCollision());
            assertEquals(jumpY, result.motion().y, "vanilla compares Y exactly on tick " + tick);
            player = player.offset(result.motion());
            jumpY = (jumpY - 0.08) * 0.98f;
        }
    }

    @Test
    void nearlyUprightWallDoesNotReportAVerticalCollision() {
        final Transform3d pose = Transform3d.of(new Vector3d(), new Quaterniond().rotateZ(1.0e-6));
        final StructureCollisionSource source = source(pose, List.of(box(0, 0, 0, 1, 4, 2)), 1.0);
        final double jumpY = 0.42f;
        final var result = solve(entityBox(1.0, 1.5, 0.2, 1.6, 3.3, 0.8),
                new Vector3d(-0.3, jumpY, 0.0), true, 0.6, source);

        assertTrue(result.horizontalCollision());
        assertFalse(result.verticalCollision());
        assertEquals(jumpY, result.motion().y);
    }

    @Test
    void pressingAgainstASteepWallDoesNotInterruptTheFall() {
        final Transform3d pose = Transform3d.of(new Vector3d(), new Quaterniond().rotateZ(Math.toRadians(8.0)));
        final StructureCollisionSource source = source(pose, List.of(box(0, 0, 0, 1, 8, 2)), 1.0);
        final Vector3d motion = new Vector3d(-0.2, -0.17, 0.0);
        final var result = solve(entityBox(0.61, 3.0, 0.2, 1.21, 4.8, 0.8), motion,
                false, 0.6, source);

        assertTrue(result.horizontalCollision());
        assertFalse(result.verticalCollisionBelow());
        assertFalse(result.support());
        assertEquals(motion.y, result.motion().y);
        assertEquals(motion.y, StructureMotionSolver.filterVelocity(motion, result.contacts()).y);
    }

    @Test
    void fallingBesideTheUpperEdgeOfASteepFaceDoesNotLandOnItsWorldBounds() {
        final Transform3d pose = Transform3d.of(new Vector3d(), new Quaterniond().rotateX(Math.toRadians(75.0)));
        final StructureCollisionSource source = source(pose, List.of(box(0, 0, 0, 2, 1, 8)), 1.0);
        final Vector3d motion = new Vector3d(0.0, -0.16, -0.004);
        final Aabb player = entityBox(0.2, 0.265, 0.971, 0.8, 2.065, 1.571);
        for (boolean onGround : new boolean[]{false, true}) {
            final var result = solve(player, motion, onGround, 0.6, source);
            assertTrue(result.horizontalCollision());
            assertFalse(result.support());
            assertFalse(result.stepped());
            assertEquals(motion.y, result.motion().y);
        }
    }

    @Test
    void fallingOntoTheShallowFaceOfTheSameTiltedWallStillLands() {
        final Transform3d pose = Transform3d.of(new Vector3d(), new Quaterniond().rotateX(Math.toRadians(75.0)));
        final StructureCollisionSource source = source(pose, List.of(box(0, 0, 0, 2, 1, 8)), 1.0);
        final Vector3d motion = new Vector3d(0.0, -0.4, 0.0);
        final var result = solve(entityBox(0.2, 0.4, 0.3, 0.8, 2.2, 0.9), motion,
                false, 0.6, source);

        assertTrue(result.verticalCollisionBelow());
        assertTrue(result.support());
        assertTrue(result.contacts().getFirst().normal().y > 0.9);
    }

    @Test
    void fallingAlongASeamInAVerticalWallDoesNotLandOnTheLowerBox() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 2, 2), box(0, 2, 0, 1, 2, 2)), 1.0);
        final Vector3d motion = new Vector3d(-0.2, -0.17, 0.0);
        final var result = solve(entityBox(1.0, 2.01, 0.2, 1.6, 3.81, 0.8), motion,
                false, 0.6, source);

        assertTrue(result.horizontalCollision());
        assertFalse(result.support());
        assertEquals(motion.y, result.motion().y);
    }

    @Test
    void grazingASeamWithSlowInwardMotionDoesNotBrieflyStopTheFall() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 2, 2), box(0, 2, 0, 1, 2, 2)), 1.0);
        Aabb player = entityBox(0.9995, 2.005, 0.2, 1.5995, 3.805, 0.8);
        final Vector3d motion = new Vector3d(-0.004, -0.06, 0.05);
        for (int tick = 0; tick < 4; tick++) {
            final var result = solve(player, motion, false, 0.6, source);
            assertFalse(result.verticalCollision(), "unexpected contact on tick " + tick);
            assertEquals(motion.y, result.motion().y);
            assertEquals(motion.z, result.motion().z);
            player = player.offset(result.motion());
        }
    }

    @Test
    void slidingAlongAWallDoesNotCatchOnTheNextBox() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 4, 2), box(0, 0, 2, 1, 4, 2)), 1.0);
        final Vector3d motion = new Vector3d(-0.08, 0.0, 0.10);
        final var result = solve(entityBox(1.0, 1.0, 1.39, 1.6, 2.8, 1.99), motion,
                false, 0.6, source);

        assertTrue(result.horizontalCollision());
        assertEquals(motion.z, result.motion().z);
        assertEquals(motion.z, StructureMotionSolver.filterVelocity(motion, result.contacts()).z);
    }

    @Test
    void jumpingIntoAWallStillStopsUnderARealCeiling() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 4, 2), box(1, 2, 0, 2, 1, 2)), 1.0);
        final Vector3d jump = new Vector3d(-0.3, 0.42, 0.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(1.0, 0.0, 0.2, 1.6, 1.8, 0.8), jump, true, 0.6, source);

        assertEquals(0.0, result.motion().x, EPS);
        assertEquals(0.2, result.motion().y, EPS);
        assertEquals(0.0, StructureMotionSolver.filterVelocity(jump, result.contacts()).y, EPS);
    }

    @Test
    void floorProvidesSupportWithoutSidewaysPush() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 4, 1, 4)), 1.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.2, 1.05, 0.2, 0.8, 1.9, 0.8),
                new Vector3d(0.0, -0.2, 0.0),
                true, 0.6, source);

        assertTrue(result.touched());
        assertTrue(result.support());
        assertTrue(result.verticalCollisionBelow());
        assertTrue(result.contacts().get(0).normal().y > 0.99);
        assertEquals(-0.05, result.motion().y, 1.0e-3);
        assertEquals(0.0, result.motion().x, 1.0e-4);
        assertEquals(0.0, result.motion().z, 1.0e-4);
    }

    @Test
    void ceilingStopsUpwardMotion() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 2, 0, 4, 1, 4)), 1.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.2, 0.1, 0.2, 0.8, 1.9, 0.8),
                new Vector3d(0.0, 0.5, 0.0),
                false, 0.6, source);

        assertTrue(result.touched());
        assertTrue(result.verticalCollision());
        assertFalse(result.verticalCollisionBelow());
        assertTrue(result.contacts().get(0).normal().y < -0.99);
        assertEquals(0.1, result.motion().y, 1.0e-3);
    }

    @Test
    void rotatedFloorIsRecognisedAsSupport() {
        final Quaterniond rotation = new Quaterniond().rotateZ(Math.toRadians(8.0));
        final Transform3d pose = Transform3d.of(new Vector3d(0.0, -0.2, 0.0), rotation);
        final StructureCollisionSource source = source(pose,
                List.of(box(-8, 0, -8, 16, 1, 16)), 1.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.0, 1.0, 0.0, 0.6, 2.8, 0.6),
                new Vector3d(0.0, -0.4, 0.0),
                true, 0.6, source);

        assertTrue(result.touched());
        assertTrue(result.support());
        final Vector3d normal = result.contacts().get(0).normal();
        assertTrue(normal.y > 0.8, "rotated floor normal should still point up: " + normal);
    }

    @Test
    void structureStepUpLiftsOntoLowLedge() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(
                        box(0, 0, 0, 8, 1, 8),
                        box(0, 1, 0, 1, 1, 8)
                ), 0.5);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.51, 0.5, 0.2, 1.11, 2.3, 0.8),
                new Vector3d(-0.2, -0.02, 0.0),
                true, 0.6, source);

        assertTrue(result.stepped(), "a 0.5 m ledge must be stepped onto");
        assertTrue(result.motion().y > 0.5, "step lift is part of the allowed motion: "
                + result.motion());
        assertTrue(result.motion().x < 0.0, "forward motion continues after the step");
    }

    @Test
    void contactFreeStepUpStillUsesTheSolvedMotion() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 1, 0, 1, 1, 8)), 0.5);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.51, 0.5, 0.2, 1.11, 2.3, 0.8),
                new Vector3d(-0.2, 0.0, 0.0),
                true, 0.6, source);

        assertTrue(result.stepped());
        assertTrue(result.contacts().isEmpty());
        assertTrue(result.touched(), "the movement path must retain the step-up");
        assertEquals(0.6, result.motion().y, 1.0e-9);
    }

    @Test
    void zeroStepHeightEntityDoesNotClimbTheSameLedge() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(
                        box(0, 0, 0, 8, 1, 8),
                        box(0, 1, 0, 1, 1, 8)
                ), 0.5);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.51, 0.5, 0.2, 1.11, 2.3, 0.8),
                new Vector3d(-0.2, -0.02, 0.0),
                true, 0.0, source);

        assertFalse(result.stepped(), "step height zero must not step");
        assertTrue(result.motion().y < 0.05,
                "must not be lifted over the wall: " + result.motion());
        assertTrue(result.motion().x > -0.1,
                "horizontal motion must be blocked: " + result.motion());
    }

    @Test
    void embeddedEntityIsPushedOutOnce() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 1, 1)), 1.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(0.2, 0.1, 0.2, 0.8, 1.9, 0.8),
                new Vector3d(),
                false, 0.6, source);

        assertTrue(result.touched());
        assertTrue(result.motion().length() > 0.5,
                "an embedded entity must be separated, not nudged: " + result.motion());
    }

    @Test
    void sourceCorrectionCapLimitsStalePoseFlings() {
        final StructureCollisionBox structure = new StructureCollisionBox(
                7L, Transform3d.identity(), List.of(box(0, 0, 0, 1, 1, 1)), 1.0,
                new Aabb(new Vector3d(0, 0, 0), new Vector3d(1, 1, 1)));
        final StructureCollisionSource capped = new StructureCollisionSource() {
            @Override
            public List<StructureCollisionBox> candidates(Aabb query) {
                return List.of(structure);
            }

            @Override
            public double maxCorrection() {
                return 0.1;
            }

            @Override
            public String side() {
                return "test";
            }
        };
        final StructureMotionSolver.Result result = solve(
                entityBox(0.2, 0.1, 0.2, 0.8, 1.9, 0.8),
                new Vector3d(),
                false, 0.6, capped);

        assertTrue(result.touched());
        assertTrue(result.motion().length() <= 0.1 + 1.0e-6,
                "correction must respect the source cap: " + result.motion());
    }

    @Test
    void fastEntityDoesNotTunnelThroughAThinWall() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 2, 2)), 1.0);
        final StructureMotionSolver.Result result = solve(
                entityBox(-0.8, 0.1, 0.2, -0.2, 1.9, 0.8),
                new Vector3d(3.0, 0.0, 0.0),
                false, 0.6, source);

        assertTrue(result.touched());
        assertTrue(result.motion().x < 0.25,
                "high-speed motion must stop at the wall: " + result.motion());
        assertTrue(result.motion().x > -0.2,
                "the entity must not be pushed through the far side: " + result.motion());
    }

    @Test
    void contactNormalsOnlyRemoveInwardVelocity() {
        final List<StructureMotionSolver.Contact> contacts = List.of(
                new StructureMotionSolver.Contact(1L, new Vector3d(-1.0, 0.0, 0.0), 0.1));
        final Vector3d filtered = StructureMotionSolver.filterVelocity(
                new Vector3d(0.3, -0.1, 0.2), contacts);
        assertEquals(0.0, filtered.x, EPS);
        assertEquals(-0.1, filtered.y, EPS);
        assertEquals(0.2, filtered.z, EPS);
    }

    @Test
    void noStructureKeepsTheExactMotion() {
        final StructureCollisionSource empty = new StructureCollisionSource() {
            @Override
            public List<StructureCollisionBox> candidates(Aabb query) {
                return List.of();
            }

            @Override
            public double maxCorrection() {
                return 1.0;
            }

            @Override
            public String side() {
                return "test";
            }
        };
        final Vector3d motion = new Vector3d(0.12, -0.08, -0.03);
        final StructureMotionSolver.Result result = solve(
                entityBox(10.0, 10.0, 10.0, 10.6, 11.8, 10.6),
                motion, true, 0.6, empty);
        assertEquals(motion.x, result.motion().x, EPS);
        assertEquals(motion.y, result.motion().y, EPS);
        assertEquals(motion.z, result.motion().z, EPS);
        assertFalse(result.touched());
    }

    @Test
    void substepsAreBoundedAndLocalPlayerUsesEight() {
        assertEquals(8, StructureMotionSolver.substeps(new Vector3d(0.01, 0.0, 0.0), true));
        assertEquals(1, StructureMotionSolver.substeps(new Vector3d(0.0, 0.0, 0.0), false));
        assertEquals(StructureMotionSolver.MAX_SUBSTEPS,
                StructureMotionSolver.substeps(new Vector3d(10.0, 0.0, 0.0), false));
        assertNotNull(StructureMotionSolver.substeps(new Vector3d(0.02, 0.0, 0.0), false));
    }

    @Test
    void crouchedPlayerSlidingOnAFloorKeepsHorizontalMotion() {
        final StructureCollisionSource floor = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 8, 1, 8)), 1.0);
        // Sneaking height is 1.5 instead of 1.8; the feet stay on the floor.
        final Aabb crouched = entityBox(1.0, 1.0, 1.0, 1.6, 2.5, 1.6);
        final StructureMotionSolver.Result result = solve(
                crouched, new Vector3d(0.12, -0.08, 0.0), true, 0.6, floor);

        assertTrue(result.touched());
        assertTrue(result.support(), "crouched feet must still find the floor: " + result);
        assertTrue(result.contacts().get(0).normal().y > 0.99);
        assertEquals(0.12, result.motion().x, 1.0e-6,
                "support must not cancel horizontal walking while crouched");
        assertEquals(0.0, result.motion().z, 1.0e-6);
        assertTrue(Math.abs(result.motion().y) < 0.02,
                "floor contact should only cancel the downward step: " + result.motion());
    }

    @Test
    void crouchedDiagonalWalkingPreservesBothTangentialAxes() {
        final StructureCollisionSource floor = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 8, 1, 8)), 1.0);
        final Aabb crouched = entityBox(2.0, 1.0, 2.0, 2.6, 2.5, 2.6);
        final StructureMotionSolver.Result result = solve(
                crouched, new Vector3d(0.09, -0.08, 0.07), true, 0.6, floor);

        assertTrue(result.support());
        assertEquals(0.09, result.motion().x, 1.0e-6);
        assertEquals(0.07, result.motion().z, 1.0e-6);
    }

    @Test
    void sneakEdgeProtectionIsRestoredWhenTheStructureSupportsTheTarget() {
        final StructureCollisionSource floor = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 8, 1, 8)), 1.0);
        final Aabb crouched = entityBox(2.0, 1.0, 2.0, 2.6, 2.5, 2.6);
        final Vector3d clipped = new Vector3d(0.0, -0.08, 0.0);
        final Vector3d intended = new Vector3d(0.15, -0.08, 0.10);

        final Vector3d restored = StructureMotionSolver.restoreSneakMotion(
                crouched, clipped, intended, 0.6, floor);

        assertEquals(0.15, restored.x, 1.0e-9);
        assertEquals(0.10, restored.z, 1.0e-9);
        assertEquals(-0.08, restored.y, 1.0e-9);
    }

    @Test
    void sneakEdgeProtectionStillStopsAtARealStructureEdge() {
        final StructureCollisionSource smallFloor = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 1, 1, 1)), 1.0);
        // Most of the crouched footprint is past the +X edge of the floor.
        final Aabb crouched = entityBox(0.8, 1.0, 0.2, 1.4, 2.5, 0.8);
        final Vector3d clipped = new Vector3d(0.0, -0.08, 0.0);
        final Vector3d intended = new Vector3d(0.20, -0.08, 0.0);

        final Vector3d restored = StructureMotionSolver.restoreSneakMotion(
                crouched, clipped, intended, 0.6, smallFloor);

        assertEquals(0.0, restored.x, 1.0e-9,
                "without support the vanilla edge protection must remain");
        assertEquals(-0.08, restored.y, 1.0e-9);
    }

    @Test
    void floorUnderTheFeetIsNotAStepSurface() {
        final StructureCollisionSource floor = source(Transform3d.identity(),
                List.of(box(0, 0, 0, 8, 1, 8)), 1.0);
        final Aabb player = entityBox(0.5, 1.0, 0.5, 1.1, 2.8, 1.1);
        final List<StructureCollisionBox> structures = floor.candidates(player.expand(4.0));

        assertFalse(StructureMotionSolver.hasStepSurface(
                        player, player.min().y, 0.6, structures),
                "the floor the player already stands on must never count as a step");
    }

    @Test
    void aSurfaceWithinStepHeightIsAStepSurface() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(
                        box(0, 0, 0, 8, 1, 8),
                        box(0, 1, 0, 1, 1, 8)
                ), 0.5);
        final Aabb player = entityBox(0.49, 0.5, 0.2, 1.09, 2.3, 0.8);
        final List<StructureCollisionBox> structures = source.candidates(player.expand(4.0));

        assertTrue(StructureMotionSolver.hasStepSurface(
                        player, 0.5, 0.6, structures),
                "a 0.5 m ledge must still be recognised as a step");
    }

    @Test
    void aSurfaceAboveStepHeightIsNotAStepSurface() {
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(
                        box(0, 0, 0, 8, 1, 8),
                        box(0, 1, 0, 1, 2, 8)
                ), 0.5);
        final Aabb player = entityBox(0.49, 0.5, 0.2, 1.09, 2.3, 0.8);
        final List<StructureCollisionBox> structures = source.candidates(player.expand(4.0));

        assertFalse(StructureMotionSolver.hasStepSurface(
                        player, 0.5, 0.6, structures),
                "a wall taller than the step height must not be climbed");
    }

    @Test
    void aStationaryPlayerIsNotLiftedByAShortLedgeBesideIt() {
        // This is the moving-platform case: the structure overlaps the player
        // horizontally, but the player is not walking into it. The old gate
        // only looked for any support and added a full step height.
        final StructureCollisionSource source = source(Transform3d.identity(),
                List.of(
                        box(0, 0, 0, 8, 1, 8),
                        box(3, 1, 0, 1, 1, 8)
                ), 0.5);
        // Only 0.1 m of the footprint overlaps the short ledge, so the solver
        // must choose the horizontal exit rather than the ledge top.
        final StructureMotionSolver.Result result = solve(
                entityBox(0.9, 0.5, 0.2, 1.6, 2.3, 0.8),
                new Vector3d(0.0, -0.02, 0.0),
                true, 0.6, source);

        assertFalse(result.stepped(), "a side overlap without horizontal intent is not a step");
        assertTrue(result.motion().y < 0.05,
                "the player must not receive an unexplained upward pop: " + result.motion());
    }

    @Test
    void crouchedPlayerOnAMovingPlatformKeepsWalkAndPlatformMotion() {
        final double platformStep = 0.05;
        final double walkStep = 0.08;
        Aabb crouched = entityBox(2.0, 1.0, 2.0, 2.6, 2.5, 2.6);
        double playerX = 2.0;
        double playerY = 1.0;

        for (int tick = 0; tick < 20; tick++) {
            final Transform3d pose = Transform3d.of(
                    new Vector3d(tick * platformStep, 0.0, 0.0));
            final StructureCollisionSource moving = source(pose,
                    List.of(box(0, 0, 0, 12, 1, 12)), 1.0);
            // The riding pass adds the platform's tick delta to the player's
            // velocity; the crouched foot box still gets the walk input.
            final Vector3d motion = new Vector3d(platformStep + walkStep, -0.08, 0.0);
            final StructureMotionSolver.Result result = solve(
                    crouched, motion, true, 0.6, moving);

            assertTrue(result.support(), "moving platform must stay support");
            assertEquals(platformStep + walkStep, result.motion().x, 1.0e-6,
                    "platform carry and crouched walking must both survive");
            playerX += result.motion().x;
            playerY += result.motion().y;
            crouched = entityBox(playerX, playerY, 2.0,
                    playerX + 0.6, playerY + 1.5, 2.6);
        }

        assertEquals(2.0 + 20 * (platformStep + walkStep), playerX, 1.0e-6);
        assertEquals(1.0, playerY, 0.02, "crouched platform support must not sink");
    }

    /**
     * Exact resting feet height for an AABB on a rotateZ-tilted top face.
     *
     * <p>The touching corner is {@code (maxX, minY)}. The face is the plane
     * {@code localY = topLocalY}, so {@code -wx*sin + wy*cos = topLocalY} and
     * therefore {@code wy = (topLocalY + wx*sin) / cos}.</p>
     */
    private static double restingMinY(double degrees, double maxX, double topLocalY) {
        final double rad = Math.toRadians(degrees);
        return (topLocalY + maxX * Math.sin(rad)) / Math.cos(rad);
    }

    private static Aabb restingBoxOnTilt(double degrees, double topLocalY) {
        final double maxX = 1.6;
        final double minY = restingMinY(degrees, maxX, topLocalY);
        return entityBox(1.0, minY, 0.2, maxX, minY + 1.8, 0.8);
    }

    @Test
    void staticTiltedPlatformNeverLiftsAStandingPlayer() {
        // Nothing moves: only gravity acts. A tilted face normal carries a
        // horizontal part, so pushing along it left residual overlap that each
        // substep turned into extra travel. The push must clear the plane
        // vertically: neither lifting the player nor letting it sink.
        for (double degrees : new double[]{2.0, 5.0, 8.0, 12.0, 20.0, 30.0}) {
            final StructureCollisionSource tilted = source(
                    Transform3d.of(new Vector3d(),
                            new Quaterniond().rotateZ(Math.toRadians(degrees))),
                    List.of(box(0, 0, 0, 8, 1, 8)), 1.0);

            final StructureMotionSolver.Result result = solve(
                    restingBoxOnTilt(degrees, 1.0),
                    new Vector3d(0.0, -0.08, 0.0), true, 0.6, tilted);

            assertEquals(0.0, result.motion().y, 1.0e-6,
                    "a static tilted platform must neither lift nor sink a standing "
                            + "player at " + degrees + " deg: " + result.motion());
            assertEquals(0.0, result.motion().x, 1.0e-6,
                    "a floor contact must not shove the player sideways at "
                            + degrees + " deg: " + result.motion());
            assertTrue(result.support(), "the tilted top face must still support");
        }
    }

    @Test
    void staticTiltedPlatformDoesNotTurnWalkingIntoUpwardVelocity() {
        // Walking uphill must only gain the real geometric climb. Projecting the
        // velocity against a tilted floor normal used to add upward velocity on
        // top of that, which read as a phantom bounce.
        for (double degrees : new double[]{5.0, 12.0, 20.0}) {
            final StructureCollisionSource tilted = source(
                    Transform3d.of(new Vector3d(),
                            new Quaterniond().rotateZ(Math.toRadians(degrees))),
                    List.of(box(0, 0, 0, 8, 1, 8)), 1.0);
            final Aabb resting = restingBoxOnTilt(degrees, 1.0);

            for (double vx : new double[]{0.2, -0.2}) {
                final Vector3d motion = new Vector3d(vx, -0.08, 0.0);
                final StructureMotionSolver.Result result = solve(
                        resting, motion, true, 0.6, tilted);

                final Vector3d filtered = StructureMotionSolver.filterVelocity(
                        motion, result.contacts());
                assertEquals(0.0, filtered.y, 1.0e-9,
                        "walking on a tilted floor must not create upward velocity at "
                                + degrees + " deg, vx=" + vx + ": " + filtered);

                // The allowed vertical travel is the genuine climb along the
                // slope, never more.
                final double climb = vx * Math.tan(Math.toRadians(degrees));
                assertTrue(result.motion().y <= climb + 1.0e-3,
                        "uphill travel must not exceed the geometric climb at "
                                + degrees + " deg, vx=" + vx + ": " + result.motion());
            }
        }
    }

    @Test
    void verticalOffsetClearsATiltedFloorUsingVerticalTravelOnly() {
        // A 0.2 m overlap along a 12 deg normal needs 0.2 / cos(12 deg) of
        // vertical travel; anything smaller leaves the box inside the plane.
        final Vector3d normal = new Vector3d(-Math.sin(Math.toRadians(12.0)),
                Math.cos(Math.toRadians(12.0)), 0.0);
        final Vector3d offset = StructureMotionSolver.verticalOffset(normal, 0.2);

        assertEquals(0.0, offset.x, EPS, "a floor exit must not move the entity sideways");
        assertEquals(0.0, offset.z, EPS, "a floor exit must not move the entity sideways");
        assertEquals(0.2 / Math.cos(Math.toRadians(12.0)), offset.y, 1.0e-9,
                "vertical travel must clear the tilted plane exactly");
    }

    @Test
    void verticalOffsetKeepsCeilingsPushingDown() {
        final Vector3d normal = new Vector3d(0.0, -1.0, 0.0);
        final Vector3d offset = StructureMotionSolver.verticalOffset(normal, 0.2);

        assertEquals(-0.2, offset.y, 1.0e-9, "a ceiling exit must push down");
        assertEquals(0.0, offset.x, EPS);
        assertEquals(0.0, offset.z, EPS);
    }

    @Test
    void verticalOffsetIsBoundedAndIgnoresNonPositiveDepth() {
        // A degenerate normal must not divide by ~zero.
        final Vector3d flat = new Vector3d(1.0, 0.0, 0.0);
        final Vector3d offset = StructureMotionSolver.verticalOffset(flat, 1.0);
        assertTrue(Math.abs(offset.y) <= 1.0 / EntityStructureSolver.MIN_SUPPORT_NORMAL_Y + EPS,
                "the push must stay bounded for a non-support normal: " + offset);

        assertEquals(0.0, StructureMotionSolver.verticalOffset(
                new Vector3d(0.0, 1.0, 0.0), 0.0).y, EPS, "no overlap means no push");
        assertEquals(0.0, StructureMotionSolver.verticalOffset(
                new Vector3d(0.0, 1.0, 0.0), -0.1).y, EPS, "negative depth means no push");
    }

    @Test
    void filterVelocityStillLetsAnEntitySlideAlongAWall() {
        // Wall contacts keep the full projection: only floors and ceilings are
        // restricted to the vertical axis.
        final List<StructureMotionSolver.Contact> wall = List.of(
                new StructureMotionSolver.Contact(1L, new Vector3d(1.0, 0.0, 0.0), 0.1));
        final Vector3d filtered = StructureMotionSolver.filterVelocity(
                new Vector3d(-0.3, -0.5, 0.2), wall);

        assertEquals(0.0, filtered.x, EPS, "motion into the wall is removed");
        assertEquals(-0.5, filtered.y, EPS, "tangential vertical motion is preserved");
        assertEquals(0.2, filtered.z, EPS, "tangential horizontal motion is preserved");
    }

    @Test
    void filterVelocityCancelsOnlyTheIntoComponentOfAFloor() {
        final List<StructureMotionSolver.Contact> floor = List.of(
                new StructureMotionSolver.Contact(1L, new Vector3d(0.0, 1.0, 0.0), 0.1));

        final Vector3d falling = StructureMotionSolver.filterVelocity(
                new Vector3d(0.3, -0.5, 0.2), floor);
        assertEquals(0.0, falling.y, EPS, "downward motion into a floor is cancelled");
        assertEquals(0.3, falling.x, EPS, "horizontal motion is untouched");
        assertEquals(0.2, falling.z, EPS, "horizontal motion is untouched");

        // A jump must survive: it points away from the floor.
        final Vector3d jumping = StructureMotionSolver.filterVelocity(
                new Vector3d(0.3, 0.42, 0.2), floor);
        assertEquals(0.42, jumping.y, EPS, "upward motion away from a floor is preserved");
    }
}
