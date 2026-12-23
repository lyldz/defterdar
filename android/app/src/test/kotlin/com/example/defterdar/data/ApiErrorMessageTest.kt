package com.example.defterdar.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class ApiErrorMessageTest {

    /** Sıradaki her isteğe verilen durum ve gövdeyle yanıt veren tek iş parçacıklı sahte sunucu. */
    private fun withServer(vararg replies: Pair<Int, String>, block: suspend () -> Unit) {
        val server = ServerSocket(0)
        val worker = thread {
            for ((code, body) in replies) {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                    val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    repeat(length) { input.read() }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().write(
                        "HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray() + bytes
                    )
                }
            }
        }
        val previous = DefterdarApi.baseUrl
        DefterdarApi.baseUrl = "http://127.0.0.1:${server.localPort}"
        try {
            runBlocking { block() }
        } finally {
            DefterdarApi.baseUrl = previous
            worker.join(5000)
            server.close()
        }
    }

    @Test
    fun failedWriteKeepsServerExplanation() = withServer(403 to """{"detail":"Yalnızca 1. Kullanıcı."}""") {
        assertFalse(DefterdarApi.deleteExpense("x"))
        assertEquals("Yalnızca 1. Kullanıcı.", DefterdarApi.errorOr("Silinemedi."))
    }

    @Test
    fun nextSuccessfulWriteClearsExplanation() =
        withServer(400 to """{"detail":"Eski hata."}""", 200 to "{}") {
            DefterdarApi.deleteExpense("x")
            DefterdarApi.deleteExpense("y")
            assertEquals("Silinemedi.", DefterdarApi.errorOr("Silinemedi."))
        }

    @Test
    fun backgroundQueueSendDoesNotOverwriteExplanation() =
        withServer(400 to """{"detail":"Kullanıcının hatası."}""", 422 to """{"detail":"Kuyruk hatası."}""") {
            DefterdarApi.deleteExpense("x")
            DefterdarApi.addExpenseWithResult(
                date = "2026-12-10", merchant = "m", itemName = "i", category = "c", amount = 1.0,
                scope = "ortak", paymentMethod = "Kredi Kartı", isTasOcagi = false, trackError = false
            )
            assertEquals("Kullanıcının hatası.", DefterdarApi.errorOr("Silinemedi."))
        }
}
