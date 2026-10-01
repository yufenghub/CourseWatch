package com.fengyu.coursewatch;

/** Timing rules shared by normal scheduling and reminders imported during the lead window. */
final class AlarmTiming {
    private AlarmTiming() {}

    static long triggerAt(long now, long classStart, int reminderMinutes, boolean catchUp) {
        long trigger = classStart - reminderMinutes * 60_000L;
        if (trigger > now) return trigger;
        if (catchUp && classStart > now) return Math.min(now + 1000L, classStart);
        return -1L;
    }
}
