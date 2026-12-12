package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.ReadOnce
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadOnceTest {
    @Test fun aReadThatCouldNotRunOrFailedIsTriedAgain() = runBlocking {
        val r = ReadOnce("measured")
        var reads = 0
        assertEquals("measured", r.get { reads++; null }) // no shell yet
        assertEquals("measured", r.get { reads++; Result.failure(IllegalStateException("rc 1")) })
        assertEquals("from file", r.get { reads++; Result.success("from file") })
        // Read: no more tries.
        assertEquals("from file", r.get { reads++; Result.success("other") })
        assertEquals(3, reads)
    }

    @Test fun noFileKeepsTheInitialValueAndIsNotReadAgain() = runBlocking {
        val r = ReadOnce("measured")
        var reads = 0
        assertEquals("measured", r.get { reads++; Result.success(null) })
        assertEquals("measured", r.get { reads++; Result.success("late") })
        assertEquals(1, reads)
    }

    @Test fun callersAtTheSameTimeShareOneRead() = runBlocking {
        val r = ReadOnce<String>(null)
        var reads = 0
        val got = List(3) {
            async {
                r.get {
                    reads++
                    delay(50)
                    Result.success("spec")
                }
            }
        }.awaitAll()
        assertEquals(listOf("spec", "spec", "spec"), got)
        assertEquals(1, reads)
    }
}
