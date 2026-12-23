package com.sentinelcam.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Strictly opt-in Android Device Data Provider (GPS Location, System Info).
 * Zero access to Contacts, SMS, Call Logs, or Phone Numbers.
 */
object DeviceDataHelper {

    @SuppressLint("MissingPermission")
    fun readBestKnownLocation(context: Context): Pair<JSONObject?, String?> {
        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!fineGranted && !coarseGranted) {
            return Pair(null, "Permission Localisation non accordée sur le smartphone.")
        }

        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = lm.getProviders(true)
            var best: Location? = null

            for (provider in providers) {
                try {
                    val loc = lm.getLastKnownLocation(provider) ?: continue
                    if (best == null || loc.time > best.time || (loc.time == best.time && loc.accuracy < best.accuracy)) {
                        best = loc
                    }
                } catch (_: Throwable) {
                }
            }

            if (best == null) {
                Pair(null, "Aucune position GPS récente disponible (vérifiez que la localisation est activée).")
            } else {
                val json = JSONObject().apply {
                    put("latitude", best.latitude)
                    put("longitude", best.longitude)
                    put("accuracyMeters", best.accuracy.toInt())
                    put("provider", best.provider ?: "GPS")
                    put("timestamp", best.time)
                }
                Pair(json, null)
            }
        } catch (t: Throwable) {
            Pair(null, "Erreur GPS : ${t.message}")
        }
    }

    fun readDeviceInfo(
        deviceName: String,
        batteryLevel: Int,
        isCharging: Boolean,
        networkType: String,
        uptimeSec: Long
    ): JSONObject {
        var freeMb = 0L
        var totalMb = 0L
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            freeMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L)
            totalMb = (stat.blockCountLong * stat.blockSizeLong) / (1024L * 1024L)
        } catch (_: Throwable) {
        }

        return JSONObject().apply {
            put("deviceName", deviceName)
            put("manufacturer", Build.MANUFACTURER ?: "Android")
            put("model", Build.MODEL ?: "Smartphone")
            put("androidVersion", Build.VERSION.RELEASE ?: "?")
            put("sdkInt", Build.VERSION.SDK_INT)
            put("batteryLevel", batteryLevel)
            put("isCharging", isCharging)
            put("networkType", networkType)
            put("storageFreeMb", freeMb)
            put("storageTotalMb", totalMb)
            put("uptimeSec", uptimeSec)
            put("timestamp", System.currentTimeMillis())
        }
    }
}
