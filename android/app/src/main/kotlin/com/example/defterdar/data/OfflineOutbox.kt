package com.example.defterdar.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
    val cardId: String
)

/**
 * Ağ / Tailscale yokken girilen harcamaları cihazda güvenle kuyruklar
 * ve bağlantı sağlandığında otomatik olarak sunucuya gönderir.
 */
object OfflineOutbox {
    private const val FILE_NAME = "defterdar_outbox.json"

    private fun readList(context: Context): MutableList<PendingExpense> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val out = mutableListOf<PendingExpense>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    PendingExpense(
                        id = o.optString("id"),
                        date = o.optString("date"),
                        merchant = o.optString("merchant"),
                        itemName = o.optString("item_name"),
                        category = o.optString("category"),
                        amount = o.optDouble("amount", 0.0),
                        scope = o.optString("scope", "ortak"),
                        paymentMethod = o.optString("payment_method", "Kredi Kartı"),
                        isTasOcagi = o.optBoolean("is_tas_ocagi", false),
                        cardId = o.optString("card_id", "")
                    )
                )
            }
            out
        }.getOrElse { mutableListOf() }
    }

    private fun writeList(context: Context, list: List<PendingExpense>) {
        val file = File(context.filesDir, FILE_NAME)
        if (list.isEmpty()) {
            runCatching { file.delete() }
            return
        }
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
            )
        }
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        readList(context).size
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
        cardId: String
    ): Int = withContext(Dispatchers.IO) {
        val list = readList(context)
        list.add(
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
                cardId = cardId
            )
        )
        writeList(context, list)
        list.size
    }

    /** Kuyruktaki harcamaları sunucuya göndermeyi dener; gönderilen sayıyı döner. */
    suspend fun flush(context: Context): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val list = readList(context)
        if (list.isEmpty()) return@withContext (0 to 0)
        val remaining = mutableListOf<PendingExpense>()
        var sent = 0
        for (item in list) {
            val result = DefterdarApi.addExpenseWithResult(
                date = item.date,
                merchant = item.merchant,
                itemName = item.itemName,
                category = item.category,
                amount = item.amount,
                scope = item.scope,
                paymentMethod = item.paymentMethod,
                isTasOcagi = item.isTasOcagi,
                cardId = item.cardId,
                clientRequestId = item.id
            )
            if (result is ExpenseAddResult.Saved) sent++ else remaining.add(item)
        }
        writeList(context, remaining)
        sent to remaining.size
    }
}
