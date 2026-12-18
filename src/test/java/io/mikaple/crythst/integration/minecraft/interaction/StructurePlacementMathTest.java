package io.mikaple.crythst.integration.minecraft.interaction;

import io.mikaple.crythst.math.Transform3d;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StructurePlacementMathTest {
    private static final Transform3d IDENTITY = new Transform3d(
            new Vector3d(10.0, 64.0, -3.0), new Quaterniond());

    @Test
    void identityPoseKeepsLocalFace() {
        for (Direction face : Direction.values()) {
            assertEquals(face, StructurePlacementMath.worldFace(IDENTITY, face),
                    "face " + face);
        }
    }

    @Test
    void rotatedPoseTransformsFaceIntoWorldSpace() {
        final Transform3d yaw90 = new Transform3d(new Vector3d(), new Quaterniond().rotateY(Math.PI / 2.0));

        // Right-handed +90 deg yaw maps local +X to world -Z (north).
        assertEquals(Direction.NORTH, StructurePlacementMath.worldFace(yaw90, Direction.EAST));
        assertEquals(Direction.SOUTH, StructurePlacementMath.worldFace(yaw90, Direction.WEST));
        assertEquals(Direction.UP, StructurePlacementMath.worldFace(yaw90, Direction.UP));
        assertEquals(Direction.DOWN, StructurePlacementMath.worldFace(yaw90, Direction.DOWN));
    }

    @Test
    void syntheticClickStaysInsideTheClickedVoxel() {
        final BlockHitResult east = StructurePlacementMath.blockHit(
                new Vector3d(2.0, 1.3, 0.7), Direction.EAST);

        assertEquals(new BlockPos(1, 1, 0), east.getBlockPos());
        assertEquals(Direction.EAST, east.getDirection());
        assertFalse(east.isInside());
        assertEquals(2.0, east.getLocation().x, 1.0e-9);
        assertEquals(1.3, east.getLocation().y, 1.0e-9);
        assertEquals(0.7, east.getLocation().z, 1.0e-9);
        // Slab/stair vanilla rules compare the click fraction with 0.5.
        assertTrue(east.getLocation().y - east.getBlockPos().getY() < 0.5);

        final BlockHitResult high = StructurePlacementMath.blockHit(
                new Vector3d(2.0, 1.7, 0.7), Direction.EAST);
        assertEquals(new BlockPos(1, 1, 0), high.getBlockPos());
        assertTrue(high.getLocation().y - high.getBlockPos().getY() > 0.5);
    }

    @Test
    void negativeFacesAlsoSelectTheClickedVoxel() {
        final BlockHitResult west = StructurePlacementMath.blockHit(
                new Vector3d(-2.0, 1.3, 0.7), Direction.WEST);
        final BlockHitResult down = StructurePlacementMath.blockHit(
                new Vector3d(1.3, -2.0, 0.7), Direction.DOWN);

        assertEquals(new BlockPos(-2, 1, 0), west.getBlockPos());
        assertEquals(new BlockPos(1, -2, 0), down.getBlockPos());
        assertTrue(down.getLocation().y - down.getBlockPos().getY() < 0.5);
    }

    @Test
    void pillarAxisComesFromTheClickedWorldFace() {
        // RotatedPillarBlock#getStateForPlacement uses getClickedFace().getAxis().
        assertEquals(Direction.Axis.Y, Direction.UP.getAxis());
        assertEquals(Direction.Axis.Y, Direction.DOWN.getAxis());
        assertEquals(Direction.Axis.X, Direction.EAST.getAxis());
        assertEquals(Direction.Axis.Z, Direction.NORTH.getAxis());
    }

    @Test
    void onlyIntegerAlignedIdentityPosesUseTheExactGridShape() {
        assertTrue(StructurePlacementMath.isAxisAlignedGrid(IDENTITY, 1.0));
        assertFalse(StructurePlacementMath.isAxisAlignedGrid(IDENTITY, 1.5),
                "scaled structures need a world-space outline");
        assertFalse(StructurePlacementMath.isAxisAlignedGrid(
                new Transform3d(new Vector3d(0.5, 64.0, 0.0), new Quaterniond()), 1.0),
                "fractional translations are not on the block grid");
        assertFalse(StructurePlacementMath.isAxisAlignedGrid(
                new Transform3d(new Vector3d(), new Quaterniond().rotateY(Math.PI / 2.0)), 1.0),
                "rotated structures use the world-box fallback");
    }

    @Test
    void gridBlockPositionUsesTheVoxelLowerCorner() {
        assertEquals(new BlockPos(12, 64, -3),
                StructurePlacementMath.gridBlockPos(IDENTITY, 2, 0, 0, 1.0));
    }

    @Test
    void yawAndPitchRoundTripVanillaViewVectors() {
        final float[] yaws = {-135.0f, -90.0f, -45.0f, 0.0f, 45.0f, 90.0f, 135.0f, 180.0f};
        final float[] pitches = {-90.0f, -45.0f, 0.0f, 30.0f, 90.0f};
        for (float yaw : yaws) {
            for (float pitch : pitches) {
                final Vector3d look = vanillaViewVector(yaw, pitch);
                assertEquals(wrapDegrees(yaw), wrapDegrees(
                                StructurePlacementMath.lookYaw(look)), 1.0e-3,
                        "yaw for " + yaw + "/" + pitch);
                assertEquals(pitch, StructurePlacementMath.lookPitch(look), 1.0e-3,
                        "pitch for " + yaw + "/" + pitch);
                assertEquals(Direction.fromYRot(yaw),
                        StructurePlacementMath.horizontalDirection(
                                StructurePlacementMath.lookYaw(look)),
                        "horizontal direction for " + yaw + "/" + pitch);
            }
        }
    }

    @Test
    void yawUsesMinecraftSignConvention() {
        assertEquals(0.0f, StructurePlacementMath.lookYaw(new Vector3d(0.0, 0.0, 1.0)),
                1.0e-6, "south is yaw 0");
        assertEquals(-90.0f, StructurePlacementMath.lookYaw(new Vector3d(1.0, 0.0, 0.0)),
                1.0e-6, "east is yaw -90");
        assertEquals(90.0f, StructurePlacementMath.lookYaw(new Vector3d(-1.0, 0.0, 0.0)),
                1.0e-6, "west is yaw 90");
        assertEquals(180.0f, Math.abs(StructurePlacementMath.lookYaw(
                        new Vector3d(0.0, 0.0, -1.0))),
                1.0e-6, "north is yaw +/-180");
    }

    @Test
    void pitchUsesMinecraftSignConvention() {
        assertEquals(90.0f, StructurePlacementMath.lookPitch(new Vector3d(0.0, -1.0, 0.0)),
                1.0e-6, "looking down is positive pitch");
        assertEquals(-90.0f, StructurePlacementMath.lookPitch(new Vector3d(0.0, 1.0, 0.0)),
                1.0e-6, "looking up is negative pitch");
    }

    @Test
    void orderedLookingDirectionsContainsAllSixAxesAndOpposites() {
        final Direction[] directions = StructurePlacementMath.orderedLookingDirections(
                new Vector3d(0.9, 0.2, -0.3));
        assertEquals(6, directions.length);
        for (int i = 0; i < 3; i++) {
            assertEquals(directions[i].getOpposite(), directions[5 - i],
                    "entry " + (5 - i) + " must be the opposite of entry " + i);
        }
        final boolean[] seen = new boolean[Direction.values().length];
        for (Direction direction : directions) {
            assertFalse(seen[direction.ordinal()], "duplicate direction " + direction);
            seen[direction.ordinal()] = true;
        }
        for (boolean value : seen) {
            assertTrue(value, "every direction must appear once");
        }
    }

    @Test
    void orderedLookingDirectionsOrdersAxesLikeVanilla() {
        assertArrayEquals(
                new Direction[]{Direction.SOUTH, Direction.DOWN, Direction.WEST,
                        Direction.EAST, Direction.UP, Direction.NORTH},
                StructurePlacementMath.orderedLookingDirections(new Vector3d(0.0, 0.0, 1.0)),
                "looking south");
        assertArrayEquals(
                new Direction[]{Direction.EAST, Direction.DOWN, Direction.NORTH,
                        Direction.SOUTH, Direction.UP, Direction.WEST},
                StructurePlacementMath.orderedLookingDirections(new Vector3d(1.0, 0.0, 0.0)),
                "looking east");
        assertArrayEquals(
                new Direction[]{Direction.UP, Direction.SOUTH, Direction.WEST,
                        Direction.EAST, Direction.NORTH, Direction.DOWN},
                StructurePlacementMath.orderedLookingDirections(new Vector3d(0.0, 1.0, 0.1)),
                "looking mostly up");
        assertArrayEquals(
                new Direction[]{Direction.DOWN, Direction.SOUTH, Direction.WEST,
                        Direction.EAST, Direction.NORTH, Direction.UP},
                StructurePlacementMath.orderedLookingDirections(new Vector3d(0.0, -1.0, 0.1)),
                "looking mostly down");
        assertArrayEquals(
                new Direction[]{Direction.EAST, Direction.NORTH, Direction.UP,
                        Direction.DOWN, Direction.SOUTH, Direction.WEST},
                StructurePlacementMath.orderedLookingDirections(new Vector3d(0.9, 0.2, -0.3)),
                "diagonal look");
    }

    private static Vector3d vanillaViewVector(float yaw, float pitch) {
        final double yawRad = Math.toRadians(yaw);
        final double pitchRad = Math.toRadians(pitch);
        return new Vector3d(
                -Math.sin(yawRad) * Math.cos(pitchRad),
                -Math.sin(pitchRad),
                Math.cos(yawRad) * Math.cos(pitchRad));
    }

    private static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }
}
