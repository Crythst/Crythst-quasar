package io.mikaple.crythst.integration.minecraft.debug;

import io.mikaple.crythst.Crythst;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Temporary opt-in diagnostics for any Crythst code path that injects
 * <em>positive</em> world-Y motion into a player.
 *
 * <p>Enable with {@code -Dcrythst.playerUpward.debug=true}. Each source is
 * logged at most once per entity per second so a per-tick impulse cannot flood
 * the log. The switch is intentionally a system property rather than a config
 * option: it is meant for reproducing a single bug report, not for normal
 * gameplay.</p>
 */
public final class PlayerUpwardDebug {
    /** System property that enables the diagnostics. */
    public static final String PROPERTY = "crythst.playerUpward.debug";

    private static final boolean ENABLED = Boolean.getBoolean(PROPERTY);
    private static final long INTERVAL_NANOS = 1_000_000_000L;
    private static final int MAX_KEYS = 4096;
    private static final Map<String, Long> LAST_LOG_NANOS = new ConcurrentHashMap<>();

    private PlayerUpwardDebug() {
    }

    public static boolean enabled() {
        return ENABLED;
    }

    /**
     * Records one upward injection. The call is ignored unless the switch is
     * on and the resulting velocity is actually positive.
     *
     * @param source       short label for the code path, e.g. {@code "unstuck"}
     * @param entity       affected entity, used for the UUID and position
     * @param beforeY      velocity Y before the injection
     * @param afterY       velocity Y after the injection
     * @param structureIds structure body ids involved, or {@code "-"}
     */
    public static void log(String source, Entity entity, double beforeY, double afterY,
                           String structureIds) {
        if (!ENABLED || !(afterY > 1.0e-9)) {
            return;
        }
        final UUID id = entity == null ? null : entity.getUUID();
        final String key = (id == null ? "-" : id.toString()) + '|' + source;
        final long now = System.nanoTime();
        final Long previous = LAST_LOG_NANOS.get(key);
        if (previous != null && now - previous < INTERVAL_NANOS) {
            return;
        }
        if (LAST_LOG_NANOS.size() > MAX_KEYS) {
            LAST_LOG_NANOS.clear();
        }
        LAST_LOG_NANOS.put(key, now);

        final double x = entity == null ? Double.NaN : entity.getX();
        final double y = entity == null ? Double.NaN : entity.getY();
        final double z = entity == null ? Double.NaN : entity.getZ();
        Crythst.LOGGER.info(
                "[player-upward] source={} structure={} entity={} yBefore={} yAfter={} position=({}, {}, {})",
                source, structureIds,
                entity == null ? "-" : entity.getType().toString(),
                fmt(beforeY), fmt(afterY), fmt(x), fmt(y), fmt(z));
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }
}
