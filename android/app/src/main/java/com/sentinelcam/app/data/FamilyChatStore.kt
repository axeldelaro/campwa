package com.sentinelcam.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * #28: Direct E2EE Family Chat & Priority SOS Store (works over Wi-Fi/Data even without SIM card).
 */
object FamilyChatStore {
    private val lock = Any()
    private const val MAX_MESSAGES = 100

    private fun getFile(context: Context): File {
        return File(context.applicationContext.filesDir, "family_chat_v59.json")
    }

    fun listMessages(context: Context): JSONArray {
        synchronized(lock) {
            return try {
                val f = getFile(context)
                if (!f.exists()) JSONArray() else JSONArray(f.readText())
            } catch (_: Throwable) {
                JSONArray()
            }
        }
    }

    fun appendMessage(
        context: Context,
        sender: String, // "parent" | "child"
        text: String,
        isSos: Boolean = false,
        latitude: Double? = null,
        longitude: Double? = null,
        batteryLevel: Int? = null
    ): JSONObject {
        val cleanText = text.trim().take(600).ifEmpty {
            if (isSos) "URGENCE SOS — Besoin d’aide immédiate !" else "..."
        }
        val msg = JSONObject().apply {
            put("id", "fc_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}")
            put("sender", sender)
            put("text", cleanText)
            put("isSos", isSos)
            if (latitude != null && !latitude.isNaN()) put("latitude", latitude)
            if (longitude != null && !longitude.isNaN()) put("longitude", longitude)
            if (batteryLevel != null && batteryLevel >= 0) put("batteryLevel", batteryLevel)
            put("timestamp", System.currentTimeMillis())
        }

        synchronized(lock) {
            val current = listMessages(context)
            val next = JSONArray()
            val startIdx = (current.length() - (MAX_MESSAGES - 1)).coerceAtLeast(0)
            for (i in startIdx until current.length()) {
                current.optJSONObject(i)?.let { next.put(it) }
            }
            next.put(msg)
            try {
                getFile(context).writeText(next.toString())
            } catch (_: Throwable) {
            }
        }
        return msg
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            try {
                getFile(context).delete()
            } catch (_: Throwable) {
            }
        }
    }
}
