package com.fengyu.coursewatch;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class AlarmTimingTest {
    @Test public void futureReminderInsideTwentySecondsIsNotSkipped() {
        assertEquals(15_000L, AlarmTiming.triggerAt(10_000L, 195_000L, 3, true));
    }
    @Test public void importDuringLeadWindowCatchesUpOnce() {
        assertEquals(101_000L, AlarmTiming.triggerAt(100_000L, 150_000L, 1, true));
        assertEquals(-1L, AlarmTiming.triggerAt(100_000L, 150_000L, 1, false));
    }
    @Test public void catchUpDoesNotOvershootClassStart() {
        assertEquals(100_500L, AlarmTiming.triggerAt(100_000L, 100_500L, 1, true));
    }
    @Test public void zeroLeadAndExpiredClasses() {
        assertEquals(150_000L, AlarmTiming.triggerAt(100_000L, 150_000L, 0, true));
        assertEquals(-1L, AlarmTiming.triggerAt(150_000L, 150_000L, 3, true));
    }
}
