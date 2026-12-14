package com.example.defterdar.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

class OfflineOutboxTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleExpense(
        id: String,
        amount: Double = 100.0,
        paidBy: String = "user_1"
    ) = PendingExpense(
        id = id,
        date = "2026-12-10",
        merchant = "Ornek Market",
        itemName = "Alisveris",
        category = "Market",
        amount = amount,
        scope = "ortak",
        paymentMethod = "Nakit / Banka Hesabı",
        isTasOcagi = false,
        cardId = "",
        paidBy = paidBy
    )

    @Test
    fun concurrentFlushAndEnqueue_doesNotLoseEnqueuedItem() = runBlocking {
        withTimeout(5000) {
            val dir = tempFolder.newFolder("outbox_concurrent_enqueue")
            val sentIds = Collections.synchronizedList(mutableListOf<String>())
            val firstStarted = CompletableDeferred<Unit>()
            val allowFirstFinish = CompletableDeferred<Unit>()

            val store = OutboxStore(
                dir = dir,
                sender = { item ->
                    sentIds.add(item.id)
                    if (item.id == "req-1") {
                        firstStarted.complete(Unit)
                        allowFirstFinish.await()
                    }
                    ExpenseAddResult.Saved
                }
            )

            store.enqueue(sampleExpense("req-1", amount = 150.0))

            val flushJob = async(Dispatchers.Default) { store.flush() }
            firstStarted.await()

            val enqueueJob = async(Dispatchers.Default) {
                store.enqueue(sampleExpense("req-2", amount = 250.0, paidBy = "user_2"))
            }

            allowFirstFinish.complete(Unit)
            val (sent1, rem1) = flushJob.await()
            val countAfterEnqueue = enqueueJob.await()

            assertEquals(1, sent1)
            assertEquals(0, rem1)
            assertEquals(1, countAfterEnqueue)
            assertEquals(1, store.count())

            val (sent2, rem2) = store.flush()
            assertEquals(1, sent2)
            assertEquals(0, rem2)
            assertEquals(listOf("req-1", "req-2"), sentIds)
            assertEquals(0, store.count())
        }
    }

    @Test
    fun concurrentFlushes_doNotSendSameItemTwice() = runBlocking {
        withTimeout(5000) {
            val dir = tempFolder.newFolder("outbox_double_flush")
            val sentIds = Collections.synchronizedList(mutableListOf<String>())
            val firstStarted = CompletableDeferred<Unit>()
            val allowFinish = CompletableDeferred<Unit>()

            val store = OutboxStore(
                dir = dir,
                sender = { item ->
                    sentIds.add(item.id)
                    firstStarted.complete(Unit)
                    allowFinish.await()
                    ExpenseAddResult.Saved
                }
            )

            store.enqueue(sampleExpense("req-only-once", amount = 75.0))

            val flush1 = async(Dispatchers.Default) { store.flush() }
            firstStarted.await()
            val flush2 = async(Dispatchers.Default) { store.flush() }

            allowFinish.complete(Unit)
            val res1 = flush1.await()
            val res2 = flush2.await()

            assertEquals(listOf("req-only-once"), sentIds)
            assertEquals(1, res1.first + res2.first)
            assertEquals(0, res1.second)
            assertEquals(0, res2.second)
            assertEquals(0, store.count())
        }
    }

    @Test
    fun corruptQueueFile_isQuarantinedPreservedAndReported() = runBlocking {
        val dir = tempFolder.newFolder("outbox_corrupt")
        val corruptContent = "{bozuk json icerigi!!!"
        File(dir, OutboxStore.FILE_NAME).writeText(corruptContent, Charsets.UTF_8)

        val store = OutboxStore(
            dir = dir,
            sender = { ExpenseAddResult.Saved },
            clock = { 1700000000000L }
        )

        assertEquals(0, store.count())

        val warning = store.consumeCorruptWarning()
        assertNotNull(warning)
        assertTrue(warning!!.contains("defterdar_outbox.corrupt.1700000000000.json"))
        assertNull(store.consumeCorruptWarning())

        val quarantined = File(dir, "defterdar_outbox.corrupt.1700000000000.json")
        assertTrue(quarantined.exists())
        assertEquals(corruptContent, quarantined.readText(Charsets.UTF_8))

        // Yeni kayıt eklenince yedeklenen bozuk dosya üzerine yazılmamalı
        assertEquals(1, store.enqueue(sampleExpense("req-new", amount = 42.0)))
        assertEquals(corruptContent, quarantined.readText(Charsets.UTF_8))
    }

    @Test
    fun paidBy_isPersistedAndPreservedWhenFlushed() = runBlocking {
        val dir = tempFolder.newFolder("outbox_paid_by")
        val sentItems = mutableListOf<PendingExpense>()

        val store = OutboxStore(
            dir = dir,
            sender = { item ->
                sentItems.add(item)
                ExpenseAddResult.Saved
            }
        )

        store.enqueue(sampleExpense("req-u2", amount = 320.0, paidBy = "user_2"))
        val rawJson = File(dir, OutboxStore.FILE_NAME).readText(Charsets.UTF_8)
        assertTrue(rawJson.contains("\"paid_by\":\"user_2\""))

        val (sent, rem) = store.flush()
        assertEquals(1, sent)
        assertEquals(0, rem)
        assertEquals(1, sentItems.size)
        assertEquals("user_2", sentItems[0].paidBy)
    }

    @Test
    fun legacyQueueRecordWithoutPaidBy_isReadableAndFlushed() = runBlocking {
        val dir = tempFolder.newFolder("outbox_legacy")
        val legacyJson = """
            [
              {
                "id": "legacy-1",
                "date": "2026-12-01",
                "merchant": "Eski Market",
                "item_name": "Ekmek",
                "category": "Market",
                "amount": 25.5,
                "scope": "ortak",
                "payment_method": "Kredi Kartı",
                "is_tas_ocagi": false,
                "card_id": "cc_1"
              }
            ]
        """.trimIndent()
        File(dir, OutboxStore.FILE_NAME).writeText(legacyJson, Charsets.UTF_8)

        val sentItems = mutableListOf<PendingExpense>()
        val store = OutboxStore(
            dir = dir,
            sender = { item ->
                sentItems.add(item)
                ExpenseAddResult.Saved
            }
        )

        assertEquals(1, store.count())
        assertNull(store.consumeCorruptWarning())

        val (sent, rem) = store.flush()
        assertEquals(1, sent)
        assertEquals(0, rem)
        assertEquals(1, sentItems.size)
        assertEquals("legacy-1", sentItems[0].id)
        assertEquals("Eski Market", sentItems[0].merchant)
        assertEquals(25.5, sentItems[0].amount, 0.001)
        assertEquals("", sentItems[0].paidBy)
    }

    @Test
    fun partialFlush_keepsFailedItemsAtomicallyWithNoTempFilesLeft() = runBlocking {
        val dir = tempFolder.newFolder("outbox_partial")
        var failSecond = true
        val sentIds = mutableListOf<String>()

        val store = OutboxStore(
            dir = dir,
            sender = { item ->
                if (item.id == "req-2" && failSecond) {
                    ExpenseAddResult.Retryable("Geçici hata")
                } else {
                    sentIds.add(item.id)
                    ExpenseAddResult.Saved
                }
            }
        )

        store.enqueue(sampleExpense("req-1", amount = 10.0, paidBy = "user_1"))
        store.enqueue(sampleExpense("req-2", amount = 20.0, paidBy = "user_2"))

        val (sent1, rem1) = store.flush()
        assertEquals(1, sent1)
        assertEquals(1, rem1)
        assertEquals(listOf("req-1"), sentIds)

        val leftoverTmp = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue(leftoverTmp.isEmpty())

        failSecond = false
        val (sent2, rem2) = store.flush()
        assertEquals(1, sent2)
        assertEquals(0, rem2)
        assertEquals(listOf("req-1", "req-2"), sentIds)
        assertEquals(0, store.count())
    }
}
