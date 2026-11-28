package com.timesince.app

import java.time.DateTimeException
import java.time.LocalDate
import java.util.Locale

/** One assignment: its [title] and the due day as an epoch day. */
class Deadline(val title: String, val day: Long)

/** What was read from the typed text: the deadlines, and the lines that had no date the app could read. */
class DeadlineList(val items: List<Deadline>, val unread: List<String>)

/**
 * Reading and ordering the lines of the Assignment Deadlines widget, kept free of Android so it is easy to check.
 *
 * A line is a title and a date, the date at the end or at the start. The date may be written `5 Dec`, `5 December 2026`,
 * `Dec 5`, `5/12`, `5/12/2026`, `5-12-2026`, `2026-12-05`, `today` or `tomorrow`. Without a year, the date is the next
 * one that is not more than 60 days past.
 */
object DeadlineMath {
    const val MAX_ITEMS = 12
    const val MAX_TITLE = 40
    const val MAX_TEXT = 900

    /** How many days ago a date without a year may be and still count as this year's (so a late assignment stays visible). */
    private const val LATE_DAYS = 60L

    private val MONTHS = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december"
    )

    private const val SEP_BEFORE = "[\\s(,:;|\\-–—]"
    private const val SEP_AFTER = "[)\\s.]*"
    private const val SEP_START = "[\\s,:;|\\-–—]"

    /** The ways to write a date. Each builds the day from the groups of its pattern, or null when they make no date. */
    private class Format(val body: String, val build: (MatchResult, LocalDate) -> LocalDate?)

    private val FORMATS: List<Format> = listOf(
        // 2026-12-05
        Format("(\\d{4})-(\\d{1,2})-(\\d{1,2})") { m, _ ->
            make(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        },
        // 5-12-2026
        Format("(\\d{1,2})-(\\d{1,2})-(\\d{4}|\\d{2})") { m, _ ->
            make(year(m.groupValues[3]), m.groupValues[2].toInt(), m.groupValues[1].toInt())
        },
        // 5/12 and 5/12/2026
        Format("(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?") { m, today ->
            val y = m.groupValues[3]
            if (y.isEmpty()) {
                guess(m.groupValues[2].toInt(), m.groupValues[1].toInt(), today)
            } else {
                make(year(y), m.groupValues[2].toInt(), m.groupValues[1].toInt())
            }
        },
        // 5 Dec, 5th December 2026
        Format("(\\d{1,2})(?:st|nd|rd|th)?\\s+([A-Za-z]{3,9})\\.?(?:,?\\s+(\\d{4}))?") { m, today ->
            val month = month(m.groupValues[2]) ?: return@Format null
            val y = m.groupValues[3]
            if (y.isEmpty()) guess(month, m.groupValues[1].toInt(), today) else make(y.toInt(), month, m.groupValues[1].toInt())
        },
        // Dec 5, December 5th 2026
        Format("([A-Za-z]{3,9})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?") { m, today ->
            val month = month(m.groupValues[1]) ?: return@Format null
            val y = m.groupValues[3]
            if (y.isEmpty()) guess(month, m.groupValues[2].toInt(), today) else make(y.toInt(), month, m.groupValues[2].toInt())
        },
        // today, tomorrow
        Format("(today|tomorrow)") { m, today ->
            if (m.groupValues[1].lowercase(Locale.ENGLISH) == "today") today else today.plusDays(1)
        }
    )

    private val END_PATTERNS: List<Regex> = FORMATS.map {
        Regex("(?:^|$SEP_BEFORE)(?:" + it.body + ")" + SEP_AFTER + "$", RegexOption.IGNORE_CASE)
    }

    private val START_PATTERNS: List<Regex> = FORMATS.map {
        Regex("^(?:" + it.body + ")(?=$SEP_START|$)", RegexOption.IGNORE_CASE)
    }

    private fun month(word: String): Int? {
        val w = word.lowercase(Locale.ENGLISH)
        if (w.length < 3) return null
        if (w == "sept") return 9
        val i = MONTHS.indexOfFirst { it.startsWith(w) }
        return if (i >= 0) i + 1 else null
    }

    private fun year(text: String): Int = if (text.length == 2) 2000 + text.toInt() else text.toInt()

    private fun make(y: Int, m: Int, d: Int): LocalDate? {
        if (y < 2000 || y > 2100) return null
        return try {
            LocalDate.of(y, m, d)
        } catch (e: DateTimeException) {
            null
        }
    }

    /** A date without a year: this year's, unless that is more than [LATE_DAYS] days past, then next year's. */
    private fun guess(m: Int, d: Int, today: LocalDate): LocalDate? {
        val thisYear = make(today.year, m, d)
        if (thisYear != null && !thisYear.isBefore(today.minusDays(LATE_DAYS))) return thisYear
        return make(today.year + 1, m, d)
    }

    /** Reads one line. Null when it has no date the app can read. */
    fun parseLine(line: String, today: LocalDate): Deadline? {
        val text = line.trim()
        if (text.isEmpty()) return null
        for (i in FORMATS.indices) {
            val end = END_PATTERNS[i].find(text) ?: continue
            val date = FORMATS[i].build(end, today) ?: continue
            return Deadline(title(text.removeRange(end.range)), date.toEpochDay())
        }
        for (i in FORMATS.indices) {
            val start = START_PATTERNS[i].find(text) ?: continue
            val date = FORMATS[i].build(start, today) ?: continue
            return Deadline(title(text.removeRange(start.range)), date.toEpochDay())
        }
        return null
    }

    /** What is left of a line without its date: no dangling separators or "due", and not too long. */
    private fun title(rest: String): String {
        var t = rest.trim { it in " ,:;|-–—(" }
        val lower = t.lowercase(Locale.ENGLISH)
        for (word in listOf(" due", " by", " on")) {
            if (lower.endsWith(word)) {
                t = t.substring(0, t.length - word.length).trim { it in " ,:;|-–—(" }
                break
            }
        }
        if (t.isEmpty()) t = "Deadline"
        return if (t.length > MAX_TITLE) t.substring(0, MAX_TITLE).trimEnd() else t
    }

    /** Reads all lines (at most [MAX_ITEMS] deadlines). Lines without a readable date are listed in [DeadlineList.unread]. */
    fun parse(text: String, today: LocalDate): DeadlineList {
        val items = ArrayList<Deadline>()
        val unread = ArrayList<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val d = parseLine(line, today)
            if (d == null) unread.add(line) else if (items.size < MAX_ITEMS) items.add(d)
        }
        return DeadlineList(items, unread)
    }

    /** How a deadline is remembered as done: its title and day, so it survives reordering the lines. */
    fun key(d: Deadline): String =
        d.title.lowercase(Locale.ENGLISH).replace('\n', ' ').replace(';', ' ') + "|" + d.day

    /** The deadlines still to do, soonest first (late ones lead), then the ones that are done. */
    fun order(items: List<Deadline>, done: Set<String>): List<Deadline> {
        val todo = items.filter { key(it) !in done }.sortedWith(compareBy({ it.day }, { it.title.lowercase(Locale.ENGLISH) }))
        val finished = items.filter { key(it) in done }.sortedWith(compareBy({ it.day }, { it.title.lowercase(Locale.ENGLISH) }))
        return todo + finished
    }

    /** "3d late", "Today", "Tomorrow", "5 days". */
    fun whenLabel(day: Long, today: Long): String {
        val diff = day - today
        return when {
            diff < 0 -> (-diff).toString() + "d late"
            diff == 0L -> "Today"
            diff == 1L -> "Tomorrow"
            else -> "$diff days"
        }
    }

    /** One line of the typed text for a deadline, in a form this parser reads back: `Title - 5 Dec 2026`. */
    fun format(d: Deadline): String {
        val date = LocalDate.ofEpochDay(d.day)
        val month = MONTHS[date.monthValue - 1].substring(0, 3).replaceFirstChar { it.uppercase() }
        return d.title + " - " + date.dayOfMonth + " " + month + " " + date.year
    }
}
