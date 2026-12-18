package com.example.defterdar.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale

/** Telefonun kendi hesapladığı dönem penceresi (sunucudaki get_15_to_14_cycle ile aynı kural). */
data class CycleWindow(val start: String, val end: String, val label: String)

internal fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

private fun daysInMonth(year: Int, month: Int): Int =
    GregorianCalendar(year, month - 1, 1).getActualMaximum(java.util.Calendar.DAY_OF_MONTH)

private fun iso(year: Int, month: Int, day: Int): String =
    String.format(Locale.US, "%04d-%02d-%02d", year, month, day)

private fun displayDate(isoDate: String): String =
    "${isoDate.substring(8, 10)}.${isoDate.substring(5, 7)}.${isoDate.substring(0, 4)}"

/**
 * Bugünün tarihine ([today], yyyy-MM-dd) göre dönemi hesaplar; sunucuya ulaşılamasa da çalışır.
 * Kısa aylarda başlangıç günü ayın son gününe sıkıştırılır, bitiş = sonraki başlangıç - 1 gün.
 */
internal fun currentCycleWindow(today: String, cycleStartDay: Int = 15): CycleWindow? {
    val parts = today.trim().take(10).split("-")
    if (parts.size != 3) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    val d = parts[2].toIntOrNull() ?: return null
    if (m !in 1..12 || d !in 1..31) return null
    val startDay = cycleStartDay.coerceIn(1, 31)

    fun clamped(year: Int, month: Int) = minOf(startDay, daysInMonth(year, month))

    val startY: Int
    val startM: Int
    val nextY: Int
    val nextM: Int
    if (d >= clamped(y, m)) {
        startY = y; startM = m
        if (m == 12) { nextY = y + 1; nextM = 1 } else { nextY = y; nextM = m + 1 }
    } else {
        if (m == 1) { startY = y - 1; startM = 12 } else { startY = y; startM = m - 1 }
        nextY = y; nextM = m
    }
    val start = iso(startY, startM, clamped(startY, startM))
    val cal = GregorianCalendar(nextY, nextM - 1, clamped(nextY, nextM))
    cal.add(java.util.Calendar.DAY_OF_MONTH, -1)
    val end = iso(cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH))
    return CycleWindow(start, end, "${displayDate(start)} – ${displayDate(end)}")
}

/**
 * Ekrandaki veri (otomatik modda) bugünün dönemine ait değilse, bugünün dönem etiketini döndürür.
 * Eski dönem sessizce gösterilmesin diye banner bunu kullanır.
 */
internal fun staleCycleWarning(
    today: String,
    selectedCycleStart: String?,
    snapshotCycleStart: String,
    snapshotCycleEnd: String,
    cycleStartDay: Int
): CycleWindow? {
    if (selectedCycleStart != null) return null
    if (snapshotCycleStart.isBlank() || snapshotCycleEnd.isBlank()) return null
    if (isDateInCycle(today, snapshotCycleStart, snapshotCycleEnd)) return null
    return currentCycleWindow(today, cycleStartDay)
}

/**
 * Elle seçilen eski dönem, seçim yapıldığı dönem bittiğinde (yeni dönem başladığında) bugüne dönmeli.
 */
internal fun shouldResetCycleSelection(
    selectedCycleStart: String?,
    selectionMadeInCycle: String?,
    todayCycleStart: String?
): Boolean =
    selectedCycleStart != null && selectionMadeInCycle != null &&
        todayCycleStart != null && todayCycleStart != selectionMadeInCycle
