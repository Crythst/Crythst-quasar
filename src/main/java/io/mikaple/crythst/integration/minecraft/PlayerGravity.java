package io.mikaple.crythst.integration.minecraft;

import io.mikaple.crythst.Crythst;
import io.mikaple.crythst.integration.minecraft.player.PlayerRenderFrame;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player gravity direction.
 *
 * <p>By default a player uses vanilla gravity (straight down). A feature mod or
 * the {@code /crythst playergravity} command can install a fixed direction or a
 * "look" mode where the player's view vector <em>at the moment the mode is
 * enabled</em> becomes "down". The sampled direction is frozen so the camera
 * frame does not chase the mouse; the mixin in
 * {@code io.mikaple.crythst.mixin.LivingEntityTravelMixin} replaces the vanilla
 * downward gravity application for that player.</p>
 *
 * <p>{@link #up(Player)}, {@link #viewRotation(Player)} and
 * {@link #lookDirection(Player)} expose the same frame to the client camera
 * ({@code io.mikaple.crythst.mixin.client.CameraGravityMixin}) and to the
 * player collision box.</p>
 *
 * <p>In a singleplayer world the integrated server and client share this map, so
 * client prediction follows the same direction. Dedicated-server sync is not
 * implemented yet.</p>
 */
public final class PlayerGravity {
    private enum Mode {
        FIXED,
        LOOK
    }

    private record Entry(Mode mode, Vector3d direction) {
    }

    private static final Map<UUID, Entry> ENTRIES = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Vector3d> WORLD_DIRECTIONS = new ConcurrentHashMap<>();

    private PlayerGravity() {
    }

    /**
     * Makes the dimension's players follow the physics world gravity direction
     * unless they have a per-player override. Called by `/crythst gravity`.
     */
    public static void setWorldDirection(ResourceKey<Level> dimension, Vector3dc downDirection) {
        if (downDirection == null || downDirection.lengthSquared() < 1.0e-12) {
            WORLD_DIRECTIONS.remove(dimension);
            return;
        }
        WORLD_DIRECTIONS.put(dimension, new Vector3d(downDirection).normalize());
    }

    public static void setFixed(Player player, Vector3dc downDirection) {
        final Vector3d direction = new Vector3d(downDirection);
        if (direction.lengthSquared() < 1.0e-12) {
            throw new IllegalArgumentException("Gravity direction must not be zero");
        }
        direction.normalize();
        ENTRIES.put(player.getUUID(), new Entry(Mode.FIXED, direction));
    }

    /**
     * Samples the player's current rendered view direction and uses it as
     * gravity "down".
     *
     * <p>The sample uses {@link #lookDirection(Player)}, so re-applying look
     * gravity while a directional frame is already active samples what the
     * gravity-rotated camera actually shows ({@code Q * vanillaLook}) rather
     * than the raw vanilla yaw/pitch vector. With vanilla gravity this is
     * exactly the plain look vector.</p>
     *
     * <p>The direction is captured once, at the moment this method is called;
     * it does not keep following the mouse. This is deliberate. A camera frame
     * derived from the instantaneous look vector is a feedback loop: with
     * {@code Q = rotationTo(worldUp, -look)}, the rendered forward
     * {@code Q * look} becomes independent of yaw at zero pitch, so the world
     * only rolls and never turns. Freezing "down" makes {@code Q} stable and
     * every later mouse movement a normal rotation inside the gravity frame.
     * Call this method again to re-sample a new direction.</p>
     *
     * <p>Looking straight down samples vanilla down, so
     * {@link #hasDirectionalGravity(Player)} stays {@code false} and nothing
     * rotates. The useful case is looking along a wall or the horizon.</p>
     */
    public static void setLook(Player player) {
        final Vector3d direction = lookDirection(player);
        if (direction.lengthSquared() < 1.0e-12) {
            direction.set(0.0, -1.0, 0.0);
        } else {
            direction.normalize();
        }
        ENTRIES.put(player.getUUID(), new Entry(Mode.LOOK, direction));
        Crythst.LOGGER.info("Crythst player gravity look snapshot: down=({}, {}, {})",
                String.format("%.3f", direction.x), String.format("%.3f", direction.y),
                String.format("%.3f", direction.z));
    }

    public static void reset(Player player) {
        ENTRIES.remove(player.getUUID());
    }

    public static void clearAll() {
        ENTRIES.clear();
        WORLD_DIRECTIONS.clear();
    }

    public static boolean hasOverride(Player player) {
        return ENTRIES.containsKey(player.getUUID());
    }

    /**
     * @return downward unit vector, or {@code null} when vanilla gravity applies
     */
    public static Vector3d direction(Player player) {
        final Entry entry = ENTRIES.get(player.getUUID());
        if (entry == null) {
            final Vector3d world = WORLD_DIRECTIONS.get(player.level().dimension());
            return world == null ? null : new Vector3d(world);
        }
        if (entry.mode == Mode.LOOK) {
            // Normally populated by setLook. Keep a defensive fallback for an
            // entry created before the snapshot field existed.
            if (entry.direction != null) {
                return new Vector3d(entry.direction);
            }
            final Vec3 look = player.getLookAngle();
            final Vector3d direction = new Vector3d(look.x, look.y, look.z);
            if (direction.lengthSquared() < 1.0e-12) {
                return new Vector3d(0.0, -1.0, 0.0);
            }
            return direction.normalize();
        }
        return new Vector3d(entry.direction);
    }

    /**
     * Whether {@code player} currently uses a real directional gravity field.
     *
     * <p>This is {@code false} for the vanilla default (including a world or
     * fixed direction that is numerically indistinguishable from straight
     * down). All gravity-aware client code should use this guard so the
     * default path stays bit-for-bit identical to vanilla.</p>
     */
    public static boolean hasDirectionalGravity(Player player) {
        if (player == null) {
            return false;
        }
        final Vector3d direction = direction(player);
        if (direction == null || direction.lengthSquared() < 1.0e-12) {
            return false;
        }
        // 1e-8 squared distance ~= 1e-4 rad from straight down.
        return !isVanillaDown(direction);
    }

    /**
     * Up direction of the player's gravity frame: {@code -direction(player)}.
     *
     * <p>The collision box and the camera should use this as "up". It is
     * always a unit vector and falls back to world up {@code (0,1,0)} when
     * vanilla gravity applies.</p>
     */
    public static Vector3d up(Player player) {
        final Vector3d direction = player == null ? null : direction(player);
        if (direction == null) {
            return new Vector3d(0.0, 1.0, 0.0);
        }
        return direction.negate();
    }

    /**
     * Rotation that maps world up {@code (0,1,0)} onto the player's gravity
     * up, i.e. the rotation taking vanilla space into the player's gravity
     * frame.
     *
     * <p>The returned quaternion is the identity when no directional gravity
     * applies (or when gravity points straight down). Client code composes it
     * <em>on the left</em> of the vanilla camera orientation so that the
     * camera's local up becomes {@link #up(Player)} while its yaw/pitch remain
     * the vanilla frame's values.</p>
     */
    public static Quaterniond viewRotation(Player player) {
        if (!hasDirectionalGravity(player)) {
            return new Quaterniond();
        }
        return rotationForUp(up(player));
    }

    /**
     * Pure frame helper: shortest-arc rotation that maps world up
     * {@code (0,1,0)} onto {@code up}.
     *
     * <p>This is the {@code Q} used by the camera, avatar and debug hitbox.
     * It is exposed separately from {@link #viewRotation(Player)} so the
     * composition can be tested without a live {@link Player}. A degenerate or
     * zero {@code up} yields the identity.</p>
     */
    public static Quaterniond rotationForUp(Vector3dc up) {
        if (up == null || up.lengthSquared() < 1.0e-20) {
            return new Quaterniond();
        }
        final Vector3d normalized = new Vector3d(up).normalize();
        return new Quaterniond().rotationTo(0.0, 1.0, 0.0,
                normalized.x, normalized.y, normalized.z);
    }

    /**
     * Pure frame helper: rotates a camera position offset from {@code eye}
     * into the gravity frame.
     *
     * <p>Vanilla computes the third-person camera position in the world-up
     * frame as {@code eye + offset}. Composing the whole view by {@code Q}
     * rotates that offset too, so the new position is
     * {@code eye + Q * offset}. A zero offset (first person) is unchanged, and
     * applying the conjugate restores the original position.</p>
     */
    public static Vector3d rotateOffset(Quaterniondc rotation, Vector3dc eye,
                                        Vector3dc cameraPosition) {
        return new Vector3d(cameraPosition).sub(eye).rotate(rotation).add(eye);
    }

    /**
     * The player's vanilla look vector rotated into the gravity frame.
     *
     * <p>This is the direction that matches what the gravity-rotated camera
     * shows, and therefore the vector interaction raycasts should use when
     * directional gravity is active. Returns the plain vanilla look vector
     * (a fresh, normalized copy) when no directional gravity applies.</p>
     */
    public static Vector3d lookDirection(Player player) {
        final Vec3 look = player.getLookAngle();
        return lookDirection(new Vector3d(look.x, look.y, look.z), direction(player));
    }

    /**
     * Partial-tick form of {@link #lookDirection(Player)}.
     *
     * <p>{@link Entity#getViewVector(float)} interpolates the player's rotation
     * just like the renderer does. Rotating that vector by {@code Q} gives the
     * exact direction the gravity-rotated camera shows for the current frame,
     * which is what client picking and interaction rays need. When no
     * directional gravity applies the plain vanilla view vector is returned
     * (normalized) and no rotation is applied.</p>
     */
    public static Vector3d lookDirection(Player player, float partialTicks) {
        final Vec3 look = player.getViewVector(partialTicks);
        return lookDirection(new Vector3d(look.x, look.y, look.z), direction(player));
    }

    /**
     * The player's head look vector rotated into the gravity frame.
     *
     * <p>Attack-range components use {@link Entity#getHeadLookAngle()}, which
     * can differ from the camera view vector while the head is turning. Keep
     * that distinction but apply the same gravity frame.</p>
     */
    public static Vector3d headLookDirection(Player player) {
        final Vec3 look = player.getHeadLookAngle();
        return lookDirection(new Vector3d(look.x, look.y, look.z), direction(player));
    }

    /**
     * The eye position raycasts should start from, in the gravity frame.
     *
     * <p>Vanilla uses {@code feet + (0, eyeHeight, 0)} in world-up space. Under
     * directional gravity the rendered camera uses
     * {@code feet + Q * (0, eyeHeight, 0)}, so interaction rays must use the
     * same anchor or a sideways-gravity player picks from a point offset from
     * the crosshair. This overload uses the current server tick.</p>
     */
    public static Vec3 eyePosition(Player player) {
        return eyePosition((Entity) player, 1.0F);
    }

    /**
     * Partial-tick eye position in the gravity frame.
     *
     * <p>Non-player entities and players without directional gravity return
     * {@link Entity#getEyePosition(float)} unchanged, so vanilla behaviour is
     * bit-for-bit preserved and {@code Q} is never applied twice.</p>
     */
    public static Vec3 eyePosition(Entity entity, float partialTicks) {
        if (entity == null) {
            return Vec3.ZERO;
        }
        if (!(entity instanceof Player player) || !hasDirectionalGravity(player)) {
            return entity.getEyePosition(partialTicks);
        }
        final Quaterniond rotation = viewRotation(player);
        final Vec3 feet = entity.getPosition(partialTicks);
        final Vector3d eye = PlayerRenderFrame.eye(
                new Vector3d(feet.x, feet.y, feet.z),
                rotation,
                entity.getEyeHeight());
        return new Vec3(eye.x, eye.y, eye.z);
    }

    /**
     * Partial-tick view vector in the gravity frame.
     *
     * <p>This is the direct replacement for
     * {@link Entity#getViewVector(float)} in client picking code. No rotation
     * is applied for other entities or for vanilla gravity.</p>
     */
    public static Vec3 viewVector(Entity entity, float partialTicks) {
        if (entity == null) {
            return Vec3.ZERO;
        }
        if (!(entity instanceof Player player) || !hasDirectionalGravity(player)) {
            return entity.getViewVector(partialTicks);
        }
        final Vector3d look = lookDirection(player, partialTicks);
        return new Vec3(look.x, look.y, look.z);
    }

    /**
     * Head look vector in the gravity frame, matching
     * {@link Entity#getHeadLookAngle()} for non-gravity callers.
     */
    public static Vec3 headLookVector(Entity entity) {
        if (entity == null) {
            return Vec3.ZERO;
        }
        if (!(entity instanceof Player player) || !hasDirectionalGravity(player)) {
            return entity.getHeadLookAngle();
        }
        final Vector3d look = headLookDirection(player);
        return new Vec3(look.x, look.y, look.z);
    }

    /**
     * Pure form of {@link #lookDirection(Player)}: rotates a vanilla view
     * vector into the gravity frame defined by a downward direction.
     *
     * <p>The returned vector has unit length (provided {@code vanillaLook} is
     * non-zero). It equals {@code Q * vanillaLook}, where {@code Q} maps world
     * up onto {@code -downDirection}; this is the same {@code Q} the camera and
     * avatar use. A {@code null}, zero or vanilla-down {@code downDirection}
     * returns the normalized vanilla look unchanged, matching
     * {@link #hasDirectionalGravity(Player)}.</p>
     *
     * @param vanillaLook  view vector in the world-up frame
     * @param downDirection gravity "down", need not be normalized
     */
    public static Vector3d lookDirection(Vector3dc vanillaLook, Vector3dc downDirection) {
        if (vanillaLook == null || vanillaLook.lengthSquared() < 1.0e-20) {
            return new Vector3d();
        }
        final Vector3d look = new Vector3d(vanillaLook).normalize();
        if (downDirection == null || downDirection.lengthSquared() < 1.0e-20) {
            return look;
        }
        final Vector3d down = new Vector3d(downDirection).normalize();
        if (isVanillaDown(down)) {
            return look;
        }
        return rotationForUp(new Vector3d(down).negate()).transform(look);
    }

    private static boolean isVanillaDown(Vector3dc unitDown) {
        return unitDown.distanceSquared(0.0, -1.0, 0.0) <= 1.0e-8;
    }

    /**
     * Orthonormal basis used to map vanilla WASD input into the gravity frame.
     *
     * <p>{@code forward} lies in the plane perpendicular to {@code up}.
     * {@code right} is {@code forward x up}, so it is the camera's right-hand
     * side. Vanilla's {@code xxa} input is <em>positive when strafing left</em>
     * (A is {@code +1}, D is {@code -1}); movement therefore uses
     * {@code -right} for the {@code input.x} component. Keeping that sign is
     * what stops A/D from being inverted relative to the rotated camera.</p>
     */
    public record MovementFrame(Vector3d forward, Vector3d right, Vector3d up) {
    }

    /**
     * Builds the movement frame from the gravity-frame look direction.
     *
     * <p>{@code look} is projected onto the plane perpendicular to {@code up}.
     * When that projection is degenerate (looking straight along up or down),
     * {@code fallbackForward} is projected instead. If the fallback is also
     * degenerate, a deterministic perpendicular of {@code up} is used, so the
     * returned frame is always orthonormal and never contains NaN or a zero
     * forward vector.</p>
     *
     * @param look            desired forward, normally
     *                        {@link #lookDirection(Player)}; may be any
     *                        non-zero length
     * @param up              gravity up, normally {@link #up(Player)}
     * @param fallbackForward a fallback forward already expressed in the
     *                        gravity frame (for example the vanilla yaw forward
     *                        rotated by {@link #viewRotation(Player)}) or a
     *                        previously valid forward
     */
    public static MovementFrame movementFrame(Vector3dc look, Vector3dc up,
                                              Vector3dc fallbackForward) {
        final Vector3d normalizedUp = up == null || up.lengthSquared() < 1.0e-20
                ? new Vector3d(0.0, 1.0, 0.0)
                : new Vector3d(up).normalize();

        Vector3d forward = projectOntoPlane(look, normalizedUp);
        if (forward == null) {
            forward = projectOntoPlane(fallbackForward, normalizedUp);
        }
        if (forward == null) {
            forward = stablePerpendicular(normalizedUp);
        }

        final Vector3d right = new Vector3d(forward).cross(normalizedUp).normalize();
        return new MovementFrame(forward, right, normalizedUp);
    }

    /**
     * Applies vanilla {@code Entity.getInputVector} semantics in a movement
     * frame: normalize input longer than one, scale by {@code speed}, and map
     * {@code input.z} onto {@code forward} and {@code input.x} onto the
     * camera's left. The input Y component is kept on world Y, exactly like
     * vanilla.
     *
     * <p>This mirrors the early-out and normalization thresholds of
     * {@code Entity.getInputVector}, so replacing vanilla's world-yaw rotation
     * with this method does not change speed for diagonal or longer input.</p>
     */
    public static Vector3d movementInGravityFrame(Vector3dc input, double speed,
                                                  MovementFrame frame) {
        if (input == null || frame == null) {
            return new Vector3d();
        }
        final double lengthSquared = input.lengthSquared();
        if (lengthSquared < 1.0e-7) {
            return new Vector3d();
        }

        final Vector3d scaled = new Vector3d(input);
        if (lengthSquared > 1.0) {
            scaled.normalize();
        }
        scaled.mul(speed);

        // +input.x is vanilla "strafe left", so add -right * input.x.
        final Vector3d world = new Vector3d(frame.forward).mul(scaled.z);
        world.fma(-scaled.x, frame.right);
        // getInputVector leaves the Y component untouched.
        world.y += scaled.y;
        return world;
    }

    private static Vector3d projectOntoPlane(Vector3dc direction, Vector3dc unitUp) {
        if (direction == null || direction.lengthSquared() < 1.0e-20) {
            return null;
        }
        final Vector3d projected = new Vector3d(direction);
        projected.fma(-projected.dot(unitUp), unitUp);
        if (projected.lengthSquared() < 1.0e-12) {
            return null;
        }
        return projected.normalize();
    }

    /**
     * Deterministic unit vector perpendicular to {@code unitUp}, used only when
     * both the look and fallback directions are parallel to gravity up/down.
     */
    private static Vector3d stablePerpendicular(Vector3dc unitUp) {
        final double ax = Math.abs(unitUp.x());
        final double ay = Math.abs(unitUp.y());
        final double az = Math.abs(unitUp.z());
        final Vector3d axis;
        if (ax <= ay && ax <= az) {
            axis = new Vector3d(1.0, 0.0, 0.0);
        } else if (ay <= az) {
            axis = new Vector3d(0.0, 1.0, 0.0);
        } else {
            axis = new Vector3d(0.0, 0.0, 1.0);
        }
        final Vector3d forward = axis.fma(-axis.dot(unitUp), unitUp);
        return forward.normalize();
    }

    public static String describe(Player player) {
        final Entry entry = ENTRIES.get(player.getUUID());
        if (entry == null) {
            final Vector3d world = WORLD_DIRECTIONS.get(player.level().dimension());
            return world == null ? "vanilla (0,-1,0)"
                    : String.format("world (%.3f, %.3f, %.3f)", world.x, world.y, world.z);
        }
        if (entry.direction == null) {
            return "look direction (not sampled)";
        }
        final String prefix = entry.mode == Mode.LOOK ? "look snapshot " : "";
        return prefix + String.format("(%.3f, %.3f, %.3f)",
                entry.direction.x, entry.direction.y, entry.direction.z);
    }
}
