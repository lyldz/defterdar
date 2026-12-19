package com.example.defterdar.report

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.SettlementBalance
import com.example.defterdar.ui.formatMoney
import java.io.File
import java.io.FileOutputStream

/**
 * Seçili 15'i–14'ü dönemi için WhatsApp/Mail paylaşılabilir PDF ve Excel uyumlu CSV Dönem Karnesi üretir.
 */
object ReportExporter {

    private fun reportsDir(context: Context): File {
        return File(context.filesDir, "reports").apply {
            mkdirs()
            listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun exportCsvAndShare(context: Context, snapshot: LedgerSnapshot): Result<Unit> = runCatching {
        val cur = snapshot.settings.currency
        val safeCycle = snapshot.cycleStart.ifBlank { "donem" }.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(reportsDir(context), "defterdar-karne-$safeCycle.csv")

        val sb = StringBuilder()
        // Excel Türkçe karakter uyumu için UTF-8 BOM
        sb.append('\uFEFF')
        sb.appendLine("Defterdar Dönem Karnesi;${snapshot.cycleLabel.ifBlank { snapshot.cycleStart }}")
        sb.appendLine("Devreden Bakiye;${formatMoney(snapshot.carryoverBalance, false, cur)}")
        sb.appendLine("Bu Dönem Net;${formatMoney(snapshot.cycleBalance, false, cur)}")
        sb.appendLine("Hesapta Kalan Net Para;${formatMoney(snapshot.walletBalance, false, cur)}")
        sb.appendLine("Hesaba Giren;${formatMoney(snapshot.walletInflow, false, cur)}")
        sb.appendLine("Nakit Çıkan;${formatMoney(snapshot.walletOutflow, false, cur)}")
        sb.appendLine("Kart Yükü;${formatMoney(snapshot.cardCycleSpend, false, cur)}")
        sb.appendLine("Ortak Ev Toplam;${formatMoney(snapshot.cycleOrtak, false, cur)}")
        sb.appendLine("Ortak Hesap Kalanı;${formatMoney(SettlementBalance.amount(snapshot.settlementNet), false, cur)};${SettlementBalance.directionLabel(snapshot)}")
        sb.appendLine("Şahsi Harcama;${formatMoney(snapshot.cycleSahsi, false, cur)}")
        sb.appendLine("Toplam Borç;${formatMoney(snapshot.totalDebtTl, false, cur)}")
        sb.appendLine()
        sb.appendLine("Tarih;İşyeri;Ürün / Açıklama;Kategori;Kapsam;Ödeme Yöntemi;Tutar ($cur)")

        fun esc(s: String) = s.replace(";", ",").replace("\n", " ").trim()
        snapshot.expenses.forEach { e ->
            val scopeLabel = if (e.expenseScope == "sahsi") "Şahsi" else "Ortak Ev"
            sb.appendLine(
                "${esc(e.date)};${esc(e.merchant.ifBlank { e.merchantTag })};${esc(e.itemName)};" +
                    "${esc(e.category)};$scopeLabel;${esc(e.paymentMethod)};${String.format(java.util.Locale.US, "%.2f", e.totalPrice)}"
            )
        }

        file.writeText(sb.toString(), Charsets.UTF_8)
        shareFile(context, file, "text/csv", "Defterdar Dönem Karnesi (CSV)")
    }

    fun exportPdfAndShare(context: Context, snapshot: LedgerSnapshot): Result<Unit> = runCatching {
        val cur = snapshot.settings.currency
        val safeCycle = snapshot.cycleStart.ifBlank { "donem" }.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(reportsDir(context), "defterdar-karne-$safeCycle.pdf")

        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        var pageNum = 1
        var pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
        var page = doc.startPage(pageInfo)
        var canvas = page.canvas

        val titlePaint = Paint().apply {
            color = Color.parseColor("#0F172A")
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val subPaint = Paint().apply {
            color = Color.parseColor("#475569")
            textSize = 11f
            isAntiAlias = true
        }
        val boldPaint = Paint().apply {
            color = Color.parseColor("#0F172A")
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val bodyPaint = Paint().apply {
            color = Color.parseColor("#1E293B")
            textSize = 10f
            isAntiAlias = true
        }
        val linePaint = Paint().apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = 1f
        }
        val cardBg = Paint().apply {
            color = Color.parseColor("#F1F5F9")
            style = Paint.Style.FILL
        }

        var y = 44f
        canvas.drawText("Defterdar — Dönem Karnesi", 36f, y, titlePaint)
        y += 18f
        canvas.drawText("Dönem: ${snapshot.cycleLabel.ifBlank { snapshot.cycleStart }}", 36f, y, subPaint)
        y += 16f

        // Özet kutusu
        canvas.drawRect(36f, y, pageWidth - 36f, y + 112f, cardBg)
        val rows = listOf(
            "Hesapta Kalan Net Para" to formatMoney(snapshot.walletBalance, false, cur),
            "Hesaba Giren / Nakit Çıkan" to "${formatMoney(snapshot.walletInflow, false, cur)}  /  ${formatMoney(snapshot.walletOutflow, false, cur)}",
            "Ortak Ev Toplam  (Hesap Kalanı)" to "${formatMoney(snapshot.cycleOrtak, false, cur)}  (${formatMoney(SettlementBalance.amount(snapshot.settlementNet), false, cur)} • ${SettlementBalance.directionLabel(snapshot)})",
            "Şahsi Harcama  /  Kart Yükü" to "${formatMoney(snapshot.cycleSahsi, false, cur)}  /  ${formatMoney(snapshot.cardCycleSpend, false, cur)}",
            "Toplam Borç  /  Ödenmemiş Aidat" to "${formatMoney(snapshot.totalDebtTl, false, cur)}  /  ${formatMoney(snapshot.aidatUnpaidTl, false, cur)}"
        )
        var cy = y + 20f
        rows.forEach { (k, v) ->
            canvas.drawText(k, 48f, cy, subPaint)
            canvas.drawText(v, 280f, cy, boldPaint)
            cy += 20f
        }
        y += 132f

        canvas.drawText("Dönem Harcamaları (${snapshot.expenses.size} kalem)", 36f, y, boldPaint)
        y += 10f
        canvas.drawLine(36f, y, pageWidth - 36f, y, linePaint)
        y += 16f

        for (e in snapshot.expenses) {
            if (y > pageHeight - 44f) {
                doc.finishPage(page)
                pageNum += 1
                pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                page = doc.startPage(pageInfo)
                canvas = page.canvas
                y = 44f
            }
            val scopeTag = if (e.expenseScope == "sahsi") "Şahsi" else "Ortak"
            val name = "${e.itemName} (${e.merchant.ifBlank { e.merchantTag }})".take(42)
            canvas.drawText(e.date, 36f, y, bodyPaint)
            canvas.drawText(name, 108f, y, bodyPaint)
            canvas.drawText(scopeTag, 415f, y, subPaint)
            canvas.drawText(formatMoney(e.totalPrice, false, cur), 470f, y, boldPaint)
            y += 16f
        }

        doc.finishPage(page)
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()

        shareFile(context, file, "application/pdf", "Defterdar Dönem Karnesi (PDF)")
    }

    private fun shareFile(context: Context, file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
