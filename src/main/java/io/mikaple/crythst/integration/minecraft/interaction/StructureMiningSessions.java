package io.mikaple.crythst.integration.minecraft.interaction;

import io.mikaple.crythst.Crythst;
import io.mikaple.crythst.integration.minecraft.EmptyPhysicsLevel;
import io.mikaple.crythst.integration.minecraft.LevelPhysics;
import io.mikaple.crythst.integration.minecraft.MinecraftPhysics;
import io.mikaple.crythst.integration.minecraft.PlayerGravity;
import io.mikaple.crythst.integration.minecraft.operation.StructureOperationRedirector;
import io.mikaple.crythst.integration.minecraft.operation.VoidMiningSession;
import io.mikaple.crythst.integration.minecraft.selection.StructureBlockHitResult;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Server-authoritative long-press mining against structure voxels.
 *
 * <p>Each player has at most one session. A client START raycasts again,
 * checks reach/occlusion and maps the voxel into the auxiliary void level.
 * Every server tick the session advances vanilla destroy progress
 * ({@code BlockState#getDestroyProgress}, tool/enchantment/effect rules).
 * When progress reaches 1.0 it invokes vanilla
 * {@code ServerPlayerGameMode#destroyBlock} against the auxiliary level:
 * drops, XP, statistics and block rules come from vanilla. A final
 * mirror/projection pass moves block changes and spawned entities back to the
 * host world.</p>
 *
 * <p>Vanilla {@code handleBlockBreakAction} is deliberately not used for the
 * start/stop transitions: it requires the player to be within interaction
 * range of the target {@code BlockPos}, but the target is an auxiliary-region
 * coordinate far from the player. Calling it would silently reject every
 * session and leave long-press mining inert. Destroy progress, tool rules and
 * completion are still the vanilla ones; only the range gate is bypassed by
 * calling {@code destroyBlock} directly on the validated target.</p>
 *
 * <p>Client TICK packets are heartbeats, not progress claims. The client may
 * disconnect or release early; {@link VoidMiningSession#HEARTBEAT_TIMEOUT_TICKS}
 * stops the session if heartbeats stop. Creative mode completes through the
 * redirector's immediate vanilla {@code destroyBlock} on START.</p>
 */
public final class StructureMiningSessions {
    /**
     * How many server ticks a session survives without a fresh matching raycast
     * from the client. A TICK heartbeat still arrives and still refreshes the
     * session; this grace only relaxes the real-block occlusion check so a
     * one-tick ray miss cannot abort an otherwise valid long-press.
     */
    private static final int TARGET_GRACE_TICKS = 3;
    /** Minimum spacing for per-tick diagnostics when mining debug is enabled. */
    private static final long DEBUG_INTERVAL_TICKS = 20L;

    private static final Map<ServerPlayer, Active> ACTIVE = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_DEBUG_TICK = new WeakHashMap<>();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();

    private StructureMiningSessions() {
    }

    private static boolean debugEnabled() {
        return Boolean.getBoolean("crythst.mining.debug");
    }

    /**
     * Mining diagnostics. START/STOP/BREAK/FAIL are always emitted when the
     * debug system property is set; repeated per-tick events are rate-limited.
     */
    private static void debug(ServerPlayer player, String event, String format, Object... args) {
        if (!debugEnabled()) {
            return;
        }
        final long now = player == null || player.level() == null
                ? 0L : player.level().getGameTime();
        final boolean important = "START".equals(event) || "STOP".equals(event)
                || "BREAK".equals(event) || "FAIL".equals(event);
        if (!important) {
            final Long previous = LAST_DEBUG_TICK.get(player);
            if (previous != null && now - previous < DEBUG_INTERVAL_TICKS) {
                return;
            }
        }
        LAST_DEBUG_TICK.put(player, now);
        Crythst.LOGGER.info("Crythst mining {} player={} {}",
                event,
                player == null ? "?" : player.getGameProfile().name(),
                String.format(format, args));
    }

    /** Registers the per-server-tick progress pass. Safe to call repeatedly. */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        ServerTickEvents.END_SERVER_TICK.register(StructureMiningSessions::tickAll);
    }

    /**
     * Starts or refreshes a mining session.
     *
     * @return {@code true} when vanilla/redirect handling owns the click;
     *         {@code false} when the caller should use the legacy custom break
     *         fallback (redirect disabled or auxiliary block unavailable)
     */
    public static boolean start(ServerPlayer player, StructureBlockHitResult hit) {
        if (!StructureOperationRedirector.enabled()) {
            debug(player, "REJECT", "redirect disabled");
            return false;
        }
        if (player == null || hit == null || hit.structure() == null) {
            debug(player, "REJECT", "no player/structure hit");
            return false;
        }
        if (player.isSpectator()) {
            debug(player, "REJECT", "spectator");
            return false;
        }
        final boolean creative = player.gameMode().isCreative();
        // The dedicated game mode starts in SURVIVAL. Creative uses the
        // redirector's immediate destroy. Adventure must not get a session:
        // falling back lets the real player game mode apply its restrictions.
        if (!creative && !player.gameMode().isSurvival()) {
            debug(player, "REJECT", "mode=%s is neither survival nor creative",
                    player.gameMode());
            return false;
        }
        final StructureOperationRedirector.Mapped mapped =
                StructureOperationRedirector.map(player, hit);
        debug(player, "START", "mode=%s creative=%s target=%d,%d,%d mapped=%s",
                player.gameMode(), creative,
                hit.voxelX(), hit.voxelY(), hit.voxelZ(), mapped != null);

        final PhysicsStructure structure = hit.structure();
        final VoidMiningSession.Target target = target(hit);
        final Item tool = player.getMainHandItem().getItem();
        final long now = player.level().getGameTime();

        final Active existing = ACTIVE.get(player);
        if (existing != null) {
            final VoidMiningSession.Step step =
                    existing.session.start(now, target, tool, creative);
            if (step == VoidMiningSession.Step.NONE) {
                // Duplicate START from the attack callback plus the payload.
                existing.hit = hit;
                existing.confirmedTick = now;
                debug(player, "START", "duplicate, progress kept");
                return true;
            }
            ACTIVE.remove(player);
            if (step == VoidMiningSession.Step.BREAK) {
                rememberCompleted(player, structure, hit, existing.session, tool,
                        mapped, now);
                if (!breakImmediately(player, mapped, hit).handled()) {
                    // Do not keep a completion marker for a failed immediate
                    // break; the next START may legitimately retry it.
                    ACTIVE.remove(player);
                }
                return true;
            }
            // STARTED means the target/tool changed; fall through to a fresh
            // session. ABORTED/other states also simply restart.
        }

        final VoidMiningSession session = new VoidMiningSession();
        final VoidMiningSession.Step step = session.start(now, target, tool, creative);
        if (step == VoidMiningSession.Step.BREAK) {
            // Remember the creative completion before breaking so the attack
            // callback and the explicit START payload cannot destroy the same
            // target twice.
            rememberCompleted(player, structure, hit, session, tool, mapped, now);
            if (!breakImmediately(player, mapped, hit).handled()) {
                ACTIVE.remove(player);
            }
            return true;
        }
        if (step != VoidMiningSession.Step.STARTED) {
            debug(player, "REJECT", "session start returned %s", step);
            return false;
        }

        if (mapped == null) {
            // The auxiliary block is unavailable, but the structure state is
            // still usable. Keep the same held-progress semantics and break
            // through the custom editable-volume path instead of breaking on
            // the first click.
            ACTIVE.put(player, new Active(structure, hit, session, tool,
                    hit.blockState(), true, now));
            debug(player, "START", "fallback: auxiliary block unavailable");
            return true;
        }

        final LevelPhysics physics = physicsOf(player);
        final EmptyPhysicsLevel.LiveBlock after = physics == null ? null
                : physics.liveBlock(structure, hit.voxelX(), hit.voxelY(), hit.voxelZ());
        if (after == null || after.state().isAir()) {
            session.abort();
            StructureOperationRedirector.finishOperation(player);
            debug(player, "FAIL", "auxiliary block disappeared before session start");
            return true;
        }

        ACTIVE.put(player, new Active(structure, hit, session, tool, after.state(),
                false, now));
        return true;
    }

    /** Keeps a creative completion in ACTIVE to collapse duplicate STARTs. */
    private static void rememberCompleted(ServerPlayer player, PhysicsStructure structure,
                                          StructureBlockHitResult hit,
                                          VoidMiningSession session, Item tool,
                                          @Nullable StructureOperationRedirector.Mapped mapped,
                                          long now) {
        if (mapped == null) {
            // The immediate fallback already breaks once through the custom
            // path; no auxiliary target exists to guard.
            return;
        }
        ACTIVE.put(player, new Active(structure, hit, session, tool,
                mapped.live().state(), false, now));
    }

    /**
     * Refreshes the heartbeat for a client TICK packet. The optional fresh hit
     * updates the stored world point when it still describes the same
     * body/voxel; a miss or a different target does not cancel the session,
     * because the server tick validates reach/occlusion independently and a
     * new target is selected through START.
     */
    public static boolean heartbeat(ServerPlayer player, @Nullable StructureBlockHitResult hit) {
        if (player == null) {
            return false;
        }
        final Active active = ACTIVE.get(player);
        if (active == null) {
            // A START can be lost to a transient server-side ray miss or a
            // client/server target race. A TICK heartbeat with a fresh hit is
            // enough to recover the session instead of mining nothing until the
            // player releases and clicks again.
            if (hit != null) {
                debug(player, "START", "recovered session from TICK heartbeat");
                return start(player, hit);
            }
            debug(player, "TICK", "no active session and no fresh hit");
            return false;
        }
        if (active.session.completed()) {
            // Creative already broke this target. Keep the marker until the
            // next tick observes the removed/replaced block.
            active.confirmedTick = player.level().getGameTime();
            return true;
        }
        if (!active.session.active()) {
            ACTIVE.remove(player);
            return false;
        }
        final long now = player.level().getGameTime();
        final boolean matching = hit != null && hit.structure() == active.structure
                && target(hit).equals(active.session.target());
        if (!matching) {
            // A new target is selected through START, not TICK. Ignore a
            // mismatched or missing optional raycast instead of killing a
            // still valid session during server/client look latency.
            hit = null;
        }
        final VoidMiningSession.Target target = active.session.target();
        final VoidMiningSession.Step step = active.session.heartbeat(
                now, target, player.getMainHandItem().getItem());
        if (step == VoidMiningSession.Step.ABORTED) {
            ACTIVE.remove(player);
            debug(player, "FAIL", "heartbeat rejected (target/tool changed)");
            return false;
        }
        if (hit != null) {
            active.hit = hit;
            active.confirmedTick = now;
        }
        debug(player, "TICK", "progress=%.3f confirmed=%s",
                active.session.progress(), matching);
        return true;
    }

    /** Stops and removes the player's session, if any. */
    public static void stop(ServerPlayer player) {
        if (player == null) {
            return;
        }
        final Active active = ACTIVE.remove(player);
        if (active != null) {
            active.session.stop();
            debug(player, "STOP", "released progress=%.3f", active.session.progress());
        }
    }

    private static void tickAll(MinecraftServer server) {
        if (ACTIVE.isEmpty()) {
            return;
        }
        for (Map.Entry<ServerPlayer, Active> entry : List.copyOf(ACTIVE.entrySet())) {
            final ServerPlayer player = entry.getKey();
            final Active active = entry.getValue();
            if (player == null || player.hasDisconnected() || player.isRemoved()
                    || player.isSpectator()
                    || !(player.level() instanceof ServerLevel host)) {
                ACTIVE.remove(player);
                debug(player, "FAIL", "player disconnected/removed/spectator/not server");
                continue;
            }
            final LevelPhysics physics = MinecraftPhysics.getIfPresent(host);
            if (physics == null || active.structure.closed()) {
                ACTIVE.remove(player);
                debug(player, "FAIL", "physics/structure unavailable");
                continue;
            }
            final VoidMiningSession.Target target = active.session.target();
            if (target == null) {
                ACTIVE.remove(player);
                debug(player, "FAIL", "session has no target");
                continue;
            }
            final EmptyPhysicsLevel.LiveBlock live = active.fallback ? null
                    : physics.liveBlock(active.structure, target.x(), target.y(), target.z());
            if (!active.fallback && (live == null || live.state() != active.expectedState)) {
                // Another edit removed/changed the voxel, or the auxiliary
                // chunk unloaded. Never guess: drop this session.
                ACTIVE.remove(player);
                debug(player, "FAIL", "auxiliary voxel changed/unloaded (live=%s)",
                        live == null ? "null" : live.state());
                continue;
            }
            if (active.session.completed()) {
                // Keep the completed marker until the removed target is gone
                // from the auxiliary level. It only exists to collapse a
                // duplicate creative START and never advances progress again.
                if (active.fallback || live == null
                        || live.state() != active.expectedState) {
                    ACTIVE.remove(player);
                }
                continue;
            }
            final long now = host.getGameTime();
            if (!stillValid(player, active, live, now)) {
                ACTIVE.remove(player);
                debug(player, "FAIL", "tick validation failed");
                continue;
            }

            final VoidMiningSession.Step checked = active.session.checkHeartbeat(now);
            if (checked == VoidMiningSession.Step.EXPIRED) {
                ACTIVE.remove(player);
                debug(player, "FAIL", "heartbeat expired");
                continue;
            }

            // Advance server-owned vanilla progress. The per-tick value is the
            // same BlockState#getDestroyProgress the vanilla game mode uses.
            final float perTick = active.fallback
                    ? active.expectedState.getDestroyProgress(
                            player, player.level(), active.hit.getBlockPos())
                    : live.state().getDestroyProgress(player, live.level(), live.pos());
            final VoidMiningSession.Step step = active.session.tick(now, perTick);
            if (step == VoidMiningSession.Step.BREAK) {
                ACTIVE.remove(player);
                debug(player, "BREAK", "elapsedTicks=%d perTick=%.4f fallback=%s",
                        now - active.session.startTick(), perTick, active.fallback);
                if (active.fallback) {
                    breakCompletedFallback(player, active);
                } else {
                    breakCompleted(player, active, live);
                }
            } else if (step == VoidMiningSession.Step.EXPIRED
                    || step == VoidMiningSession.Step.ABORTED) {
                ACTIVE.remove(player);
                debug(player, "FAIL", "session %s", step);
            }
        }
    }

    private static boolean stillValid(ServerPlayer player, Active active,
                                      @Nullable EmptyPhysicsLevel.LiveBlock live, long now) {
        final Vec3 eye = PlayerGravity.eyePosition(player);
        final double range = player.blockInteractionRange();
        if (eye.distanceToSqr(active.hit.getLocation()) > range * range + 1.0e-6) {
            return false;
        }
        // A fresh matching TICK raycast refreshes confirmedTick. During the
        // short grace window a transient real-block clip miss must not kill a
        // long-press, but after it the normal occlusion rule applies again.
        if (now - active.confirmedTick > TARGET_GRACE_TICKS
                && !StructureInteraction.isStructureInFrontOfRealBlocks(player, active.hit)) {
            return false;
        }
        if (player.getMainHandItem().getItem() != active.tool) {
            return false;
        }
        if (!player.gameMode().isSurvival()) {
            // The session only runs for survival; never let a mode change
            // bypass adventure/creative restrictions.
            return false;
        }
        return active.fallback || (live != null && !live.state().isAir());
    }

    private static void breakCompleted(ServerPlayer player, Active active,
                                       EmptyPhysicsLevel.LiveBlock live) {
        // One break per player per tick. A duplicate session or a competing
        // custom fallback cannot break twice.
        if (!StructureInteraction.beginMine(player)) {
            debug(player, "FAIL", "break guard already used this tick");
            return;
        }
        final StructureOperationRedirector.Mapped mapped =
                new StructureOperationRedirector.Mapped(
                        active.structure, live,
                        StructureOperationRedirector.auxiliaryHit(active.hit, live.pos()),
                        active.hit.voxelX(), active.hit.voxelY(), active.hit.voxelZ());
        // breakMapped runs vanilla destroyBlock in the auxiliary level (drops,
        // XP, statistics, durability and tool rules) and then mirrors/projects
        // the consequences back to the host world.
        final StructureOperationRedirector.Result result =
                StructureOperationRedirector.breakMapped(player, mapped);
        debug(player, "BREAK", "void result=%s", result.status());
        if (!result.handled()
                && StructureOperationRedirector.shouldFallback(result.status())) {
            // The redirect itself is no longer usable (for example the
            // auxiliary region disappeared between validation and completion).
            // Only then repair through the custom editable-volume path.
            debug(player, "FAIL", "void unavailable, using custom break fallback");
            StructureInteraction.breakBlock(player, active.hit);
        }
    }

    private static void breakCompletedFallback(ServerPlayer player, Active active) {
        if (!StructureInteraction.beginMine(player)) {
            debug(player, "FAIL", "fallback break guard already used this tick");
            return;
        }
        final StructureInteraction.BreakResult result =
                StructureInteraction.breakBlock(player, active.hit);
        debug(player, "BREAK", "custom fallback success=%s", result.success());
    }

    private static StructureOperationRedirector.Result breakImmediately(
            ServerPlayer player,
            @Nullable StructureOperationRedirector.Mapped mapped,
            StructureBlockHitResult hit) {
        if (!StructureInteraction.beginMine(player)) {
            return StructureOperationRedirector.Result.of(
                    StructureOperationRedirector.Status.FAILED);
        }
        if (mapped == null) {
            final StructureInteraction.BreakResult result =
                    StructureInteraction.breakBlock(player, hit);
            debug(player, "BREAK", "immediate custom fallback success=%s", result.success());
            return new StructureOperationRedirector.Result(
                    result.success() ? StructureOperationRedirector.Status.HANDLED
                            : StructureOperationRedirector.Status.FAILED,
                    result.success() ? net.minecraft.world.InteractionResult.SUCCESS
                            : net.minecraft.world.InteractionResult.FAIL);
        }
        final StructureOperationRedirector.Result result =
                StructureOperationRedirector.breakMapped(player, mapped);
        debug(player, "BREAK", "immediate void result=%s", result.status());
        return result;
    }

    private static LevelPhysics physicsOf(ServerPlayer player) {
        return MinecraftPhysics.getIfPresent((ServerLevel) player.level());
    }

    private static VoidMiningSession.Target target(StructureBlockHitResult hit) {
        return new VoidMiningSession.Target(
                hit.bodyId(), hit.voxelX(), hit.voxelY(), hit.voxelZ());
    }

    /** Mutable per-player session wrapper; only touched on the server thread. */
    private static final class Active {
        private final PhysicsStructure structure;
        private StructureBlockHitResult hit;
        private final VoidMiningSession session;
        private final Item tool;
        private final BlockState expectedState;
        private final boolean fallback;
        /** Last tick with a fresh raycast that matched this exact target. */
        private long confirmedTick;

        private Active(PhysicsStructure structure, StructureBlockHitResult hit,
                       VoidMiningSession session, Item tool, BlockState expectedState,
                       boolean fallback, long confirmedTick) {
            this.structure = structure;
            this.hit = hit;
            this.session = session;
            this.tool = tool;
            this.expectedState = expectedState;
            this.fallback = fallback;
            this.confirmedTick = confirmedTick;
        }
    }
}
