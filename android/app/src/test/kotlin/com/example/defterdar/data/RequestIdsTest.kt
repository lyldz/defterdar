package com.example.defterdar.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RequestIdsTest {
    private var clock = 0L
    private val ids = RequestIds { clock }

    @Test
    fun retryWithoutAnswerKeepsTheSameId() {
        val first = ids.idFor("POST /api/incomes {a}")
        assertEquals(first, ids.idFor("POST /api/incomes {a}"))
        assertNotEquals(first, ids.idFor("POST /api/incomes {b}"))
    }

    @Test
    fun answeredOrExpiredRequestGetsANewId() {
        val first = ids.idFor("x")
        ids.answered("x")
        val second = ids.idFor("x")
        assertNotEquals(first, second)
        clock += 11 * 60 * 1000L
        assertNotEquals(second, ids.idFor("x"))
    }
}
