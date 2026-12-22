package com.ghadd.feature.shield

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DropWhenClosedExecutorTest {
    @Test
    fun `a screenshot answered after the shield closed is dropped, not a crash`() {
        val thread = Executors.newSingleThreadExecutor()
        val screenshots = DropWhenClosedExecutor(thread)
        val ran = AtomicInteger()
        screenshots.execute { ran.incrementAndGet() }
        thread.shutdown()
        screenshots.execute { ran.incrementAndGet() }
        thread.awaitTermination(5, TimeUnit.SECONDS)
        assertEquals(1, ran.get())
    }
}
