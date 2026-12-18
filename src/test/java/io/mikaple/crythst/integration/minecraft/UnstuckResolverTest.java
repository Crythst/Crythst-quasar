package io.mikaple.crythst.integration.minecraft;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure tests for the player de-penetration velocity. The old code forced a
 * minimum positive Y, so escaping a wall sideways also produced an upward pop.
 */
class UnstuckResolverTest {
    private static final double EPS = 1.0e-9;

    @Test
    void horizontalEscapeDoesNotInjectUpwardVelocity() {
        for (Vector3d direction : new Vector3d[]{
                new Vector3d(1.0, 0.0, 0.0),
                new Vector3d(-1.0, 0.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(0.0, 0.0, -1.0)}) {
            final Vector3d velocity = UnstuckResolver.velocityForEscape(direction);
            assertEquals(0.0, velocity.y, EPS,
                    "horizontal escape " + direction + " must stay horizontal");
            assertEquals(direction.x * 0.15, velocity.x, EPS);
            assertEquals(direction.z * 0.15, velocity.z, EPS);
        }
    }

    @Test
    void verticalEscapeFollowsTheActualDirection() {
        final Vector3d up = UnstuckResolver.velocityForEscape(new Vector3d(0.0, 1.0, 0.0));
        assertTrue(up.y > 0.0);
        assertEquals(0.15, up.y, EPS);

        final Vector3d down = UnstuckResolver.velocityForEscape(new Vector3d(0.0, -1.0, 0.0));
        assertTrue(down.y < 0.0);
        assertEquals(-0.15, down.y, EPS);
    }
}
