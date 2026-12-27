package com.brumeh.pocketnuts.screens

import org.junit.Assume.assumeTrue
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * A case for a defect the app still has: skipped in the normal run so it stays green, run with `-Pdefects`.
 * Once the fix lands the case passes there; then this mark comes off.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Defect(val what: String)

class DefectRule : TestRule {
    override fun apply(base: Statement, d: Description): Statement = object : Statement() {
        override fun evaluate() {
            val mark = d.getAnnotation(Defect::class.java)
            assumeTrue("known defect, run with -Pdefects: ${mark?.what}", mark == null || System.getProperty("defects").orEmpty().isNotBlank())
            base.evaluate()
        }
    }
}

/** A defect only some windows have: skipped there in the normal run, as [Defect] is. */
fun knownDefect(what: String, here: Boolean) =
    assumeTrue("known defect, run with -Pdefects: $what", !here || System.getProperty("defects").orEmpty().isNotBlank())
