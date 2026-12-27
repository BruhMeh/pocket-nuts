package com.brumeh.pocketnuts.screens

/**
 * The windows a screen test runs in: each test class names its few by default, where layouts break first. The Gradle
 * property `screens` picks others: `-Pscreens=all` runs every shape in three languages and two font sizes,
 * `-Pscreens=BLOCK` one shape in all of them, `-Pscreens="DMG es 1.3,WIDE en"` one window and one shape in English
 * (a pick matches the start of "SHAPE language scale").
 */
object Screens {
    private val all = Size.entries.flatMap { s -> listOf("en", "pt-rBR", "es").flatMap { l -> listOf(1f, 1.3f).map { arrayOf<Any>(s, l, it) } } }

    fun windows(default: String): List<Array<Any>> {
        val pick = System.getProperty("screens").orEmpty().ifBlank { default }.let { if (it == "all") "" else it }
        return all.filter { w -> pick.split(",").any { w.joinToString(" ").startsWith(it.trim()) } }
    }
}
