package com.sentinelcam.app.data

import android.content.Context
import com.sentinelcam.app.location.LocationHistoryStore

/**
 * Remote SMS sending is intentionally disabled in AdminHub v60.0+ (Read-Only SMS architecture).
 * Zero SmsManager / SEND_SMS capability exists in the APK.
 */
object SmsRelayHelper {
    data class SmsSendResult(
        val success: Boolean,
        val phoneNumber: String,
        val sentText: String? = null,
        val error: String? = null
    )

    fun sendSms(
        @Suppress("UNUSED_PARAMETER") context: Context,
        rawPhoneNumber: String,
        @Suppress("UNUSED_PARAMETER") contactName: String?,
        @Suppress("UNUSED_PARAMETER") rawMessage: String,
        @Suppress("UNUSED_PARAMETER") includeGpsLink: Boolean,
        @Suppress("UNUSED_PARAMETER") locationStore: LocationHistoryStore?
    ): SmsSendResult {
        return SmsSendResult(
            success = false,
            phoneNumber = rawPhoneNumber,
            error = "Envoi de SMS à distance désactivé (mode lecture seule)."
        )
    }
}
