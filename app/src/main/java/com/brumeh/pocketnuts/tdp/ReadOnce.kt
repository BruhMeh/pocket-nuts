package com.brumeh.pocketnuts.tdp

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A value read once, starting from [initial]: callers at the same time wait for the one read; a read
 * that could not run (null: no shell yet) or failed is tried again on the next call. A successful
 * read of nothing keeps [initial].
 */
class ReadOnce<T : Any>(initial: T?) {
    private val lock = Mutex()
    @Volatile var value: T? = initial
        private set
    private var done = false

    suspend fun get(read: suspend () -> Result<T?>?): T? = lock.withLock {
        if (!done) {
            read()?.onSuccess { v ->
                done = true
                if (v != null) value = v
            }
        }
        value
    }
}
