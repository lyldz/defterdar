package com.example.defterdar.data

import java.util.UUID

/**
 * Yanıtı ağda kaybolan bir kayıt isteği elle yeniden gönderilince aynı kimliği kullanır;
 * sunucu bu kimliği tanır ve ikinci kayıt oluşturmaz. Yanıt gelince kimlik düşer:
 * aynı içerikte ama bilerek yapılan yeni kayıt yeni kimlik alır.
 */
internal class RequestIds(private val now: () -> Long = System::currentTimeMillis) {
    private class Pending(val id: String, val createdAt: Long)

    private val pending = HashMap<String, Pending>()

    @Synchronized
    fun idFor(request: String): String {
        val cutoff = now() - TTL_MS
        pending.values.removeAll { it.createdAt < cutoff }
        return pending.getOrPut(request) { Pending(UUID.randomUUID().toString(), now()) }.id
    }

    @Synchronized
    fun answered(request: String) {
        pending.remove(request)
    }

    private companion object {
        const val TTL_MS = 10 * 60 * 1000L // sunucudaki 15 dakikalık saklama süresinden kısa
    }
}
