package io.mikaple.crythst.client.render;

/**
 * One monotonic timestamp shared by every render-time pose sample in a frame.
 *
 * <p>Portal plane sampling, the batched structure renderer, and portal
 * destination submissions all sample interpolated structure poses. Calling
 * {@link System#nanoTime()} independently in each pass can put the main view and
 * a portal view on different sides of a pose update, which shows up as a
 * one-frame mismatch between a moving carrier and the portal it carries.
 * {@link #beginFrame()} captures the frame timestamp once; every consumer reads
 * the same value for the rest of that frame.</p>
 *
 * <p>The clock is render-thread only. The value is volatile so diagnostics or
 * listeners that run on another thread can read the last frame timestamp
 * without tearing.</p>
 */
public final class RenderFrameClock {
    private static volatile long frameNanos;

    private RenderFrameClock() {
    }

    /**
     * Starts a new render frame and returns its monotonic timestamp in
     * nanoseconds. Nested destination extraction must not call this again.
     */
    public static long beginFrame() {
        final long now = System.nanoTime();
        frameNanos = now;
        return now;
    }

    /**
     * The current frame's timestamp, or {@link System#nanoTime()} before the
     * first frame has begun (for example in a headless test).
     */
    public static long frameNanos() {
        final long current = frameNanos;
        return current == 0L ? System.nanoTime() : current;
    }

    /** Test hook: starts a frame at an explicit timestamp. */
    static long beginFrame(long nanos) {
        frameNanos = nanos;
        return nanos;
    }

    /** Test hook: forgets the current frame timestamp. */
    static void reset() {
        frameNanos = 0L;
    }
}
