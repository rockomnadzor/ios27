package com.rockomnadzor.semaxvpn

/** User-Agent и заголовки для запроса подписки. [seed] — случайное число этой установки. */
object Agent {
    const val HAPP = "happ"
    const val INCY = "incy"
    const val CUSTOM = "custom"
    const val OWN = "v2rayNG/1.10 SemaxVPN/1.1"

    fun userAgent(kind: String, custom: String, seed: String) = when (kind) {
        HAPP -> "Happ/4.7.1/Android/" + (number(seed) % 1_000_000_000_000_000_000L)
        INCY -> "INCY/3.7.9/android Dalvik/2.1.0"
        // перевод строки в заголовке уронил бы запрос
        CUSTOM -> custom.filter { it.code in 32..126 }.trim().ifEmpty { OWN }
        else -> OWN
    }

    /** ID устройства в том виде, как его шлёт выбранный клиент. Настоящие данные телефона не используются. */
    fun hwid(kind: String, seed: String): String {
        val hex = java.security.MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        if (kind != INCY) return hex.take(16)
        return listOf(0 to 8, 8 to 12, 12 to 16, 16 to 20, 20 to 32)
            .joinToString("-") { hex.substring(it.first, it.second) }.uppercase()
    }

    private fun number(seed: String) = hwid(HAPP, seed).take(15).toLong(16)
}
