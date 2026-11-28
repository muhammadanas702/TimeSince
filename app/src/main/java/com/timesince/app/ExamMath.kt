package com.timesince.app

/** The numbers of the Exam Countdown ring, kept free of Android so they are easy to check. */
object ExamMath {
    /** The full ring, as a drawable level. */
    const val FULL = 10000

    /**
     * How far the ring is filled (0 to 10000): the share of the days from [start] to [exam] that have passed by
     * [today]. A ring that has no length (the start is on or after the exam) is full.
     */
    fun level(start: Long, exam: Long, today: Long): Int {
        val total = exam - start
        if (total <= 0L) return FULL
        val passed = (today - start).coerceIn(0L, total)
        return (passed * FULL / total).toInt()
    }

    /** The number in the middle of the ring: the days left, or a word when the day has come or gone. */
    fun centerNumber(left: Long): String = when {
        left > 0L -> left.toString()
        left == 0L -> "Today"
        else -> "Over"
    }

    /** The small text under the number. */
    fun centerLabel(left: Long): String = when {
        left > 1L -> "days left"
        left == 1L -> "day left"
        left == 0L -> "good luck!"
        else -> (-left).toString() + (if (left == -1L) " day ago" else " days ago")
    }

    /** The size of the number in sp, so that three or four digits and words still fit inside the ring. */
    fun numberSize(text: String): Float = when {
        text.length <= 2 && text[0].isDigit() -> 30f
        text.length == 3 && text[0].isDigit() -> 24f
        text.length >= 4 && text[0].isDigit() -> 19f
        else -> 18f
    }
}
