package io.mikaple.crythst.api.physics.boundary;

import io.mikaple.crythst.api.world.RegionBounds;
import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.physics.body.BodyDef;
import io.mikaple.crythst.physics.body.BodyHandle;
import io.mikaple.crythst.physics.bullet.BulletPhysicsEngine;
import io.mikaple.crythst.physics.shape.Shapes;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import io.mikaple.crythst.physics.world.WorldSettings;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionBoundaryTest {
    private static final double STEP = 1.0 / 60.0;

    @Test
    void aVeryFastBodyStopsAtTheFirstBoundaryPlane() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = movingBody(world, 5.0, 10_000.0);
            final RegionBoundary boundary = RegionBoundaries.add(world,
                    RegionBoundaryDef.builder(region3d()).body(body).build());

            world.step(STEP);

            final Aabb bounds = body.obb().toAabb();
            assertTrue(bounds.max().x <= 11.0 + 1.0e-6,
                    "body escaped the east plane: " + bounds);
            assertTrue(bounds.max().x > 10.9,
                    "body should stop at the east plane, not before it: " + bounds);
            assertEquals(0.0, body.linearVelocity().x, 1.0e-9);
            assertTrue(boundary.clampCount() > 0);
        }
    }

    @Test
    void negativeHighSpeedAlsoStopsAtTheFirstPlane() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = movingBody(world, 6.0, -10_000.0);
            RegionBoundaries.add(world,
                    RegionBoundaryDef.builder(region3d()).body(body).build());

            world.step(STEP);

            final Aabb bounds = body.obb().toAabb();
            assertTrue(bounds.min().x >= -1.0e-6,
                    "body escaped the west plane: " + bounds);
            assertTrue(bounds.min().x < 0.1,
                    "body should stop at the west plane, not before it: " + bounds);
            assertEquals(0.0, body.linearVelocity().x, 1.0e-9);
        }
    }

    @Test
    void xzOnlyRegionLeavesVerticalMotionFree() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = world.createBody(BodyDef.dynamic(Shapes.cube(1.0))
                    .position(new Vector3d(5.0, 5.0, 5.0))
                    .linearVelocity(new Vector3d(10_000.0, 1_000.0, 0.0))
                    .gravityScale(0.0)
                    .allowSleep(false)
                    .build());
            RegionBoundaries.add(world, RegionBoundaryDef.builder(
                    RegionBounds.xzOnly(0, 0, 10, 10)).body(body).build());

            world.step(STEP);

            final Aabb bounds = body.obb().toAabb();
            assertTrue(bounds.max().x <= 11.0 + 1.0e-6);
            assertTrue(bounds.max().y > 20.0,
                    "Y must not be constrained by an XZ-only region: " + bounds);
        }
    }

    @Test
    void bodyStartingOutsideIsSnappedToTheNearestBoundary() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = movingBody(world, 100.0, 0.0);
            RegionBoundaries.add(world,
                    RegionBoundaryDef.builder(region3d()).body(body).build());

            world.step(STEP);

            final Aabb bounds = body.obb().toAabb();
            assertTrue(bounds.max().x <= 11.0 + 1.0e-6, "body was not pulled inside: " + bounds);
            assertTrue(bounds.min().x >= -1.0e-6, "body crossed the west plane: " + bounds);
        }
    }

    @Test
    void filterCanExcludeABody() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = movingBody(world, 5.0, 1_000.0);
            RegionBoundaries.add(world, RegionBoundaryDef.builder(region3d())
                    .filter(candidate -> candidate.id() != body.id())
                    .build());

            world.step(STEP);

            assertTrue(body.transform().position().x > 20.0,
                    "an excluded body must keep moving: " + body.transform().position());
        }
    }

    @Test
    void removingTheBoundaryAllowsTheBodyToMoveAgain() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = movingBody(world, 5.0, 1_000.0);
            final RegionBoundary boundary = RegionBoundaries.add(world,
                    RegionBoundaryDef.builder(region3d()).body(body).build());
            world.step(STEP);
            final double clampedX = body.transform().position().x;
            boundary.close();

            body.setLinearVelocity(new Vector3d(1_000.0, 0.0, 0.0));
            world.step(STEP);

            assertTrue(body.transform().position().x > clampedX + 1.0,
                    "removed boundary still constrained the body");
            assertFalse(RegionBoundaries.list(world).contains(boundary));
        }
    }

    @Test
    void asymmetricCompoundShapeUsesTransformDeltaNotAabbCentre() {
        try (PhysicsWorld world = world()) {
            final var compound = io.mikaple.crythst.physics.shape.CompoundShape.builder()
                    .add(Shapes.cube(1.0))
                    .add(Shapes.cube(1.0), io.mikaple.crythst.math.Transform3d.of(
                            new Vector3d(2.0, 0.0, 0.0)))
                    .build();
            final BodyHandle body = world.createBody(BodyDef.dynamic(compound)
                    .position(new Vector3d(0.0, 5.0, 5.0))
                    .linearVelocity(new Vector3d(10_000.0, 0.0, 0.0))
                    .gravityScale(0.0)
                    .allowSleep(false)
                    .build());
            RegionBoundaries.add(world,
                    RegionBoundaryDef.builder(region3d()).body(body).build());

            world.step(STEP);

            final Aabb bounds = body.obb().toAabb();
            assertTrue(bounds.max().x <= 11.0 + 1.0e-6,
                    "asymmetric compound escaped the region: " + bounds);
            assertTrue(body.transform().position().x < 9.0,
                    "the AABB centre must not be written as the transform position: "
                            + body.transform().position());
        }
    }

    @Test
    void explicitBodyIndexOnlyConstrainsListedBodies() {
        try (PhysicsWorld world = world()) {
            final BodyHandle listed = movingBody(world, 5.0, 10_000.0);
            final BodyHandle other = movingBody(world, 5.0, 10_000.0);
            RegionBoundaries.add(world, RegionBoundaryDef.builder(region3d())
                    .bodies(java.util.List.of(listed))
                    .build());

            world.step(STEP);

            assertTrue(listed.obb().toAabb().max().x <= 11.0 + 1.0e-6,
                    "the listed body should be clamped");
            assertTrue(other.transform().position().x > 20.0,
                    "an unlisted body must not be clamped by the explicit index");
        }
    }

    @Test
    void aBoundaryAddedDuringBeforeStepStillClampsThatSameStep() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = movingBody(world, 5.0, 10_000.0);
            final RegionBoundary[] installed = new RegionBoundary[1];
            world.addStepListener(new io.mikaple.crythst.physics.world.StepListener() {
                private boolean added;

                @Override
                public void beforeStep(PhysicsWorld stepped, double fixedTimeStep) {
                    if (!added) {
                        added = true;
                        installed[0] = RegionBoundaries.add(stepped,
                                RegionBoundaryDef.builder(region3d()).body(body).build());
                    }
                }
            });

            world.step(STEP);

            final Aabb bounds = body.obb().toAabb();
            assertTrue(bounds.max().x <= 11.0 + 1.0e-6,
                    "a boundary installed during beforeStep missed its first sweep: " + bounds);
            assertTrue(installed[0] != null);
        }
    }

    @Test
    void oversizedBodyDoesNotEscapeOrCrash() {
        try (PhysicsWorld world = world()) {
            final BodyHandle body = world.createBody(BodyDef.dynamic(Shapes.cube(8.0))
                    .position(new Vector3d(0.5, 0.5, 0.5))
                    .gravityScale(0.0)
                    .allowSleep(false)
                    .build());
            final RegionBoundary boundary = RegionBoundaries.add(world,
                    RegionBoundaryDef.builder(RegionBounds.fromCorners(0, 0, 0, 0, 0, 0))
                            .body(body)
                            .build());

            world.step(STEP);

            assertTrue(boundary.clampCount() > 0,
                    "an oversized body should still be reported as clamped");
        }
    }

    private static PhysicsWorld world() {
        return BulletPhysicsEngine.create().createWorld(
                WorldSettings.defaults().withGravity(new Vector3d()));
    }

    private static BodyHandle movingBody(PhysicsWorld world, double x, double vx) {
        return world.createBody(BodyDef.dynamic(Shapes.cube(1.0))
                .position(new Vector3d(x, 5.0, 5.0))
                .linearVelocity(new Vector3d(vx, 0.0, 0.0))
                .gravityScale(0.0)
                .allowSleep(false)
                .build());
    }

    private static RegionBounds region3d() {
        return RegionBounds.fromCorners(0, 0, 10, 10, 0, 10);
    }
}
