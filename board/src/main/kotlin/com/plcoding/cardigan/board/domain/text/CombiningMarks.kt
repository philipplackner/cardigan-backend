package com.plcoding.cardigan.board.domain.text

import com.ibm.icu.lang.UCharacter

// Every combining class below U+0300 is 0.
private const val FIRST_COMBINING_MARK = '\u0300'

/**
 * Puts every run of combining marks in the order of their combining class, as NFC does, and keeps
 * the order of marks with the same class. The result is canonically equivalent to [text]. Call it
 * before normalizing text of unlimited length: the JDK's normalizer takes quadratic time to reorder
 * a long run.
 */
fun sortCombiningMarks(text: String): String {
    if (text.all { it < FIRST_COMBINING_MARK }) return text
    val marks = mutableListOf<Int>()
    return buildString(text.length) {
        decomposeClasslessMarks(text).codePoints().forEach { codePoint ->
            if (combiningClass(codePoint) == 0) {
                flushSorted(marks)
                appendCodePoint(codePoint)
            } else {
                marks += codePoint
            }
        }
        flushSorted(marks)
    }
}

// why: ICU4J knows newer Unicode versions than the JDK. The JDK's normalizer never reorders around a
// character it doesn't know, so sorting such a mark would change the normalized text.
private fun combiningClass(codePoint: Int): Int =
    if (Character.isDefined(codePoint)) UCharacter.getCombiningClass(codePoint) else 0

// These three have the combining class 0, but decompose into marks that take part in the reordering.
private fun decomposeClasslessMarks(text: String): String =
    text
        .replace("\u0F73", "\u0F71\u0F72")
        .replace("\u0F75", "\u0F71\u0F74")
        .replace("\u0F81", "\u0F71\u0F80")

// Grouping is stable and linear. Sorting millions of marks by comparison takes seconds.
private fun StringBuilder.flushSorted(marks: MutableList<Int>) {
    if (marks.size < 2) {
        marks.forEach { appendCodePoint(it) }
    } else {
        marks
            .groupBy { combiningClass(it) }
            .toSortedMap()
            .values
            .forEach { sameClass -> sameClass.forEach { appendCodePoint(it) } }
    }
    marks.clear()
}
