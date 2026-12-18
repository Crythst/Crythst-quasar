package io.mikaple.crythst.client.render;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderFrameClockTest {
    @AfterEach
    void resetClock() {
        RenderFrameClock.reset();
    }

    @Test
    void allConsumersInOneFrameSeeTheSameTimestamp() {
        final long started = RenderFrameClock.beginFrame(123_456_789L);
        assertEquals(123_456_789L, started);
        assertEquals(123_456_789L, RenderFrameClock.frameNanos());
        assertEquals(123_456_789L, RenderFrameClock.frameNanos(),
                "repeated samples within a frame must not drift");
    }

    @Test
    void nextFrameAdvanceIsVisibleToEveryConsumer() {
        RenderFrameClock.beginFrame(100L);
        RenderFrameClock.beginFrame(250L);
        assertEquals(250L, RenderFrameClock.frameNanos());
    }

    @Test
    void systemClockIsMonotonicWhenFramesBeginNormally() {
        final long first = RenderFrameClock.beginFrame();
        final long second = RenderFrameClock.beginFrame();
        assertTrue(second >= first);
        assertEquals(second, RenderFrameClock.frameNanos());
    }
}
