package com.appwork.mandisamiti.support

/**
 * The one support number. Call and WhatsApp both use it.
 * Do not copy the digits into screens or string resources.
 */
object MandiSupport {
    const val PHONE_E164 = "+919368299074"

    val whatsAppDigits: String = PHONE_E164.removePrefix("+")

    fun callUri(): String = "tel:$PHONE_E164"

    fun whatsAppUri(): String = "https://wa.me/$whatsAppDigits"
}
