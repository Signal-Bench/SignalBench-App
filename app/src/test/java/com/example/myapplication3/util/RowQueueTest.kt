package com.example.myapplication3.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RowQueueTest {
    @Test
    fun `drain returns newest first and survives the clear`() {
        val q = RowQueue<Int>(200)
        (1..5).forEach { q.add(it) }
        val batch = q.drainNewestFirst()
        assertEquals(0, q.size)
        assertEquals(listOf(5, 4, 3, 2, 1), batch)
        // Prepending to the table, as the ViewModel does.
        assertEquals(listOf(5, 4, 3, 2, 1, 0), (batch + listOf(0)).take(200))
    }

    @Test
    fun `keeps only the newest items`() {
        val q = RowQueue<Int>(3)
        (1..10).forEach { q.add(it) }
        assertEquals(listOf(10, 9, 8), q.drainNewestFirst())
        assertTrue(q.drainNewestFirst().isEmpty())
    }

    @Test
    fun `clear drops queued items`() {
        val q = RowQueue<String>(10)
        q.add("a"); q.clear()
        assertTrue(q.drainNewestFirst().isEmpty())
    }
}
