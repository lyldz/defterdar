package com.example.defterdar.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class PendingExpense(
    val id: String,
    val date: String,
    val merchant: String,
    val itemName: String,
    val category: String,
    val amount: Double,
    val scope: String,
    val paymentMethod: String,
    val isTasOcagi: Boolean,
    val cardId: String,
    val paidBy: String = "",
    val rejected: Boolean = false,
    val rejectionMessage: String = ""
)

data class OutboxFlushResult(
    val sent: Int,
    val retryableCount: Int,
    val rejectedCount: Int,
    val rejectionMessage: String? = null
)

internal class OutboxStore(
    private val dir: File,
    private val sender: suspend (PendingExpense) -> ExpenseAddResult,
    private val clock: () -> Long = System::currentTimeMillis,
    private val currentUser: () -> String = { "" }
) {
    /** Kuyruk cihazda ortaktır; başka kullanıcının kaydı bu oturumla gönderilmez, sayılmaz, silinmez. */
    private fun isMine(item: PendingExpense): Boolean {
        val user = currentUser()
        return user.isBlank() || item.paidBy.isBlank() || item.paidBy == user
    }

    private val mutex = Mutex()

    @Volatile
    private var corruptWarning: String? = null

    private fun outboxFile(): File = File(dir, FILE_NAME)

    private fun quarantineCorruptFileLocked(file: File): String {
        val ts = clock()
        var backup = File(dir, "$CORRUPT_PREFIX$ts.json")
        var suffix = 1
        while (backup.exists()) {
            backup = File(dir, "$CORRUPT_PREFIX${ts}_$suffix.json")
            suffix++
        }
        val moved = file.renameTo(backup)
        if (!moved) {
            val bytes = runCatching { file.readBytes() }.getOrDefault(ByteArray(0))
            FileOutputStream(backup).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            file.delete()
        }
        corruptWarning = "Bozuk çevrimdışı kuyruk dosyası yedeklendi (${backup.name})."
        return backup.name
    }

    private fun readListLocked(): MutableList<PendingExpense> {
        val file = outboxFile()
        if (!file.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val out = mutableListOf<PendingExpense>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val amt = o.getDouble("amount")
                if (amt.isNaN() || amt.isInfinite()) {
                    throw IOException("Geçersiz tutar değeri")
                }
                out.add(
                    PendingExpense(
                        id = o.optString("id"),
                        date = o.optString("date"),
                        merchant = o.optString("merchant"),
                        itemName = o.optString("item_name"),
                        category = o.optString("category"),
                        amount = amt,
                        scope = o.optString("scope", "ortak"),
                        paymentMethod = o.optString("payment_method", "Kredi Kartı"),
                        isTasOcagi = o.optBoolean("is_tas_ocagi", false),
                        cardId = o.optString("card_id", ""),
                        paidBy = o.optString("paid_by", ""),
                        rejected = o.optBoolean("rejected", false),
                        rejectionMessage = o.optString("rejection_message", "")
                    )
                )
            }
            out
        } catch (_: Exception) {
            quarantineCorruptFileLocked(file)
            mutableListOf()
        }
    }

    private fun writeListAtomicLocked(list: List<PendingExpense>) {
        val file = outboxFile()
        if (list.isEmpty()) {
            if (file.exists()) {
                file.delete()
            }
            return
        }
        dir.mkdirs()
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("date", p.date)
                    .put("merchant", p.merchant)
                    .put("item_name", p.itemName)
                    .put("category", p.category)
                    .put("amount", p.amount)
                    .put("scope", p.scope)
                    .put("payment_method", p.paymentMethod)
                    .put("is_tas_ocagi", p.isTasOcagi)
                    .put("card_id", p.cardId)
                    .put("paid_by", p.paidBy)
                    .put("rejected", p.rejected)
                    .put("rejection_message", p.rejectionMessage)
            )
        }
        val payloadBytes = arr.toString().toByteArray(Charsets.UTF_8)
        val tmp = File.createTempFile("defterdar_outbox_", ".tmp", dir)
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(payloadBytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(file)) {
                throw IOException("Kuyruk dosyası atomik olarak güncellenemedi: ${file.name}")
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    suspend fun count(): Int = mutex.withLock {
        readListLocked().count { !it.rejected && isMine(it) }
    }

    suspend fun rejectedCount(): Int = mutex.withLock {
        readListLocked().count { it.rejected && isMine(it) }
    }

    suspend fun rejectedMessage(): String? = mutex.withLock {
        readListLocked().lastOrNull { it.rejected && isMine(it) && it.rejectionMessage.isNotBlank() }?.rejectionMessage
    }

    suspend fun pendingItems(): List<PendingExpense> = mutex.withLock {
        readListLocked().filter { !it.rejected && isMine(it) }
    }

    suspend fun rejectedItems(): List<PendingExpense> = mutex.withLock {
        readListLocked().filter { it.rejected }
    }

    suspend fun enqueue(item: PendingExpense): Int = mutex.withLock {
        val list = readListLocked()
        if (item.id.isBlank() || list.none { it.id == item.id }) {
            list.add(item)
        }
        writeListAtomicLocked(list)
        list.count { !it.rejected && isMine(it) }
    }

    suspend fun flush(): OutboxFlushResult = mutex.withLock {
        val list = readListLocked()
        if (list.isEmpty()) return@withLock OutboxFlushResult(0, 0, 0)
        if (list.none { !it.rejected && isMine(it) }) {
            return@withLock OutboxFlushResult(
                sent = 0,
                retryableCount = 0,
                rejectedCount = list.count { it.rejected && isMine(it) },
                rejectionMessage = null
            )
        }
        val remaining = mutableListOf<PendingExpense>()
        var sent = 0
        var rejectionMessage: String? = null
        for (i in list.indices) {
            val item = list[i]
            if (item.rejected || !isMine(item)) {
                remaining.add(item)
                continue
            }
            val result = try {
                sender(item)
            } catch (e: CancellationException) {
                val unsent = mutableListOf<PendingExpense>()
                unsent.addAll(remaining)
                for (j in i until list.size) {
                    unsent.add(list[j])
                }
                runCatching { writeListAtomicLocked(unsent) }
                throw e
            }
            when (result) {
                ExpenseAddResult.Saved -> sent++
                is ExpenseAddResult.Retryable -> remaining.add(item)
                is ExpenseAddResult.Rejected -> {
                    val message = result.message.ifBlank { "Sunucu harcamayı kalıcı olarak reddetti." }
                    remaining.add(item.copy(rejected = true, rejectionMessage = message))
                    rejectionMessage = message
                }
            }
        }
        writeListAtomicLocked(remaining)
        OutboxFlushResult(
            sent = sent,
            retryableCount = remaining.count { !it.rejected && isMine(it) },
            rejectedCount = remaining.count { it.rejected && isMine(it) },
            rejectionMessage = rejectionMessage
        )
    }

    fun consumeCorruptWarning(): String? {
        val w = corruptWarning
        corruptWarning = null
        return w
    }

    companion object {
        const val FILE_NAME = "defterdar_outbox.json"
        const val CORRUPT_PREFIX = "defterdar_outbox.corrupt."
    }
}

/**
 * Ağ / Tailscale yokken girilen harcamaları cihazda güvenle kuyruklar
 * ve bağlantı sağlandığında otomatik olarak sunucuya gönderir.
 */
object OfflineOutbox {
    private val stores = ConcurrentHashMap<String, OutboxStore>()

    private fun storeFor(context: Context): OutboxStore {
        val dir = context.filesDir
        val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
        return stores.computeIfAbsent(key) {
            OutboxStore(
                dir = dir,
                currentUser = { DefterdarApi.currentUserId },
                sender = { item ->
                    DefterdarApi.addExpenseWithResult(
                        date = item.date,
                        merchant = item.merchant,
                        itemName = item.itemName,
                        category = item.category,
                        amount = item.amount,
                        scope = item.scope,
                        paymentMethod = item.paymentMethod,
                        isTasOcagi = item.isTasOcagi,
                        cardId = item.cardId,
                        clientRequestId = item.id,
                        paidBy = item.paidBy.ifBlank { null },
                        trackError = false
                    )
                }
            )
        }
    }

    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        storeFor(context).count()
    }

    suspend fun pending(context: Context): List<PendingExpense> = withContext(Dispatchers.IO) {
        storeFor(context).pendingItems()
    }

    suspend fun rejectedCount(context: Context): Int = withContext(Dispatchers.IO) {
        storeFor(context).rejectedCount()
    }

    suspend fun rejectedMessage(context: Context): String? = withContext(Dispatchers.IO) {
        storeFor(context).rejectedMessage()
    }

    suspend fun enqueue(
        context: Context,
        requestId: String,
        date: String,
        merchant: String,
        itemName: String,
        category: String,
        amount: Double,
        scope: String,
        paymentMethod: String,
        isTasOcagi: Boolean,
        cardId: String,
        paidBy: String = ""
    ): Int = withContext(Dispatchers.IO) {
        storeFor(context).enqueue(
            PendingExpense(
                id = requestId,
                date = date,
                merchant = merchant,
                itemName = itemName,
                category = category,
                amount = amount,
                scope = scope,
                paymentMethod = paymentMethod,
                isTasOcagi = isTasOcagi,
                cardId = cardId,
                paidBy = paidBy
            )
        )
    }

    /** Kuyruktaki harcamaları dener; kalıcı hatalı kayıtları tekrar denemeden saklar. */
    suspend fun flush(context: Context): OutboxFlushResult = withContext(Dispatchers.IO) {
        storeFor(context).flush()
    }

    fun consumeCorruptWarning(context: Context): String? =
        storeFor(context).consumeCorruptWarning()
}
