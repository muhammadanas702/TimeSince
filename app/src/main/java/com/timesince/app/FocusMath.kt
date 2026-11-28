package com.timesince.app

import java.util.Locale

/**
 * The rules of the Focus Timer (Pomodoro), kept free of Android so they are easy to check.
 *
 * A session of focus is followed by a short break; after every fourth session of the day the break is the long
 * one. The break starts by itself when a session ends, and the next focus session waits for a tap.
 */
object FocusMath {
    const val IDLE = 0
    const val RUNNING = 1
    const val PAUSED = 2

    /** After this many sessions in a day, the break is the long one. */
    const val SETS = 4
    const val LONG_BREAK_MIN = 15

    val FOCUS_CHOICES = intArrayOf(15, 20, 25, 30, 45, 50, 60)
    val BREAK_CHOICES = intArrayOf(3, 5, 10, 15)

    /** A session that ended up to this long ago (phone asleep, alarm late) still starts the break by itself. */
    const val GRACE_MS = 2L * 60L * 1000L

    /** A session that ended longer ago than this is not announced any more: the news is stale. */
    const val ANNOUNCE_LIMIT_MS = 15L * 60L * 1000L

    /** How long the current part (focus, short break or long break) lasts in total. */
    fun phaseMs(cfg: FocusCfg, s: FocusState): Long = when {
        !s.onBreak -> cfg.focusMin * 60_000L
        s.longBreak -> LONG_BREAK_MIN * 60_000L
        else -> cfg.breakMin * 60_000L
    }

    /** Minutes of the current part, for texts. */
    fun phaseMinutes(cfg: FocusCfg, s: FocusState): Int = (phaseMs(cfg, s) / 60_000L).toInt()

    /** Focus sessions finished today. The count starts again on a new day. */
    fun doneToday(s: FocusState, today: Long): Int = if (s.doneDay == today) s.done else 0

    /** What is left of the current part: the full length when idle, what was left when paused. Never negative. */
    fun remaining(cfg: FocusCfg, s: FocusState, now: Long): Long = when (s.phase) {
        RUNNING -> maxOf(0L, s.endMs - now)
        PAUSED -> maxOf(0L, s.leftMs)
        else -> phaseMs(cfg, s)
    }

    /**
     * "25:00", "04:07" or "1:00:00": the same way the live countdown writes it. Whole seconds, rounded up, so the
     * clock reads 00:00 only when the time is really up.
     */
    fun clock(ms: Long): String {
        val total = (maxOf(0L, ms) + 999L) / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0) {
            String.format(Locale.ENGLISH, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.ENGLISH, "%02d:%02d", m, s)
        }
    }

    /** The play/pause button: idle starts, running pauses, paused carries on. */
    fun toggle(cfg: FocusCfg, s: FocusState, now: Long): FocusState = when (s.phase) {
        RUNNING -> s.copy(phase = PAUSED, leftMs = maxOf(1000L, s.endMs - now), endMs = 0L)
        PAUSED -> s.copy(phase = RUNNING, endMs = now + maxOf(1000L, s.leftMs), leftMs = 0L)
        else -> s.copy(phase = RUNNING, endMs = now + phaseMs(cfg, s), leftMs = 0L)
    }

    /** The reset button: the current part goes back to its full length and waits. */
    fun reset(s: FocusState): FocusState = s.copy(phase = IDLE, endMs = 0L, leftMs = 0L)

    /** The skip button: on to the next part (focus to a short break, a break to focus), without counting a session. */
    fun skip(s: FocusState): FocusState =
        s.copy(onBreak = !s.onBreak, longBreak = false, phase = IDLE, endMs = 0L, leftMs = 0L)

    /**
     * What comes after the running part ran out at [s].endMs, noticed at [now]. A finished focus session is
     * counted, and the break starts by itself (unless the phone was away for more than [GRACE_MS]). A finished
     * break leaves the timer ready for the next focus session.
     */
    fun finish(cfg: FocusCfg, s: FocusState, now: Long, today: Long): FocusState {
        if (s.onBreak) {
            return s.copy(onBreak = false, longBreak = false, phase = IDLE, endMs = 0L, leftMs = 0L)
        }
        val count = doneToday(s, today) + 1
        val next = s.copy(
            onBreak = true, longBreak = count % SETS == 0,
            done = count, doneDay = today, endMs = 0L, leftMs = 0L, phase = IDLE
        )
        return if (now - s.endMs <= GRACE_MS) {
            next.copy(phase = RUNNING, endMs = now + phaseMs(cfg, next))
        } else {
            next
        }
    }

    /** True when the running part has run out (or is about to, within the alarm's own delay). */
    fun isDue(s: FocusState, now: Long): Boolean = s.phase == RUNNING && s.endMs - now <= 1500L

    /** "FOCUS", "BREAK" or "LONG BREAK", with " · PAUSED" added when it waits halfway. */
    fun modeLabel(s: FocusState): String {
        val base = when {
            !s.onBreak -> "FOCUS"
            s.longBreak -> "LONG BREAK"
            else -> "BREAK"
        }
        return if (s.phase == PAUSED) "$base · PAUSED" else base
    }

    fun countLabel(n: Int): String = "🍅 " + n + " today"
}
