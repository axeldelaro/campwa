package com.sentinelcam.app.coach

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import com.sentinelcam.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Rich Native SMS-Style Notifications for the Autonomous AI Coach:
 * - Renders the user-selected custom avatar photo as a crisp circular portrait in Android MessagingStyle.
 * - Includes inline Direct Reply (`RemoteInput`) so you can text her straight from the notification shade!
 */
object CoachNotificationHelper {

    const val CHANNEL_ID = "coach_sms_messages_v37"
    const val NOTIF_ID = 3701
    const val KEY_TEXT_REPLY = "key_coach_direct_reply"
    const val ACTION_DIRECT_REPLY = "com.sentinelcam.app.coach.DIRECT_REPLY"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Messages Coach",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Messages et rappels en temps réel"
                enableVibration(true)
                setShowBadge(true)
            }
            nm.createNotificationChannel(ch)
        } catch (_: Throwable) {
        }
    }

    fun showCoachMessageNotification(
        context: Context,
        messageText: String,
        timestampMs: Long = System.currentTimeMillis(),
        speakerId: String? = null,
        speakerName: String? = null
    ) {
        try {
            val appCtx = context.applicationContext
            ensureChannel(appCtx)
            val store = CoachStore(appCtx)
            val coachName = speakerName?.trim().orEmpty().ifEmpty { store.coachName }
            val avatarRaw = if (!speakerId.isNullOrBlank() && speakerId != "lead") {
                val bytes = store.getCouncilAvatarBytes(speakerId)
                if (bytes != null) android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else store.loadAvatarBitmap(192)
            } else {
                store.loadAvatarBitmap(192)
            }
            val circular = avatarRaw?.let { toCircularBitmap(it) }
            if (avatarRaw != null && circular !== avatarRaw) {
                try { avatarRaw.recycle() } catch (_: Throwable) {}
            }

            val personBuilder = Person.Builder().setName(coachName)
            if (circular != null) {
                personBuilder.setIcon(IconCompat.createWithBitmap(circular))
            }
            val coachPerson = personBuilder.build()

            val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra("open_coach_chat", true)
            }
            val openPi = PendingIntent.getActivity(
                appCtx,
                3710,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Direct Reply inline input from notification bar!
            val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
                .setLabel("Répondre à $coachName...")
                .build()
            val replyIntent = Intent(appCtx, CoachReplyReceiver::class.java).apply {
                action = ACTION_DIRECT_REPLY
            }
            val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val replyPi = PendingIntent.getBroadcast(appCtx, 3711, replyIntent, replyFlags)
            val replyAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Répondre",
                replyPi
            ).addRemoteInput(remoteInput).setAllowGeneratedReplies(true).build()

            val style = NotificationCompat.MessagingStyle(Person.Builder().setName("Moi").build())
            val recent = store.db.queryRecentMessages(3)
            if (recent.isNotEmpty()) {
                for (m in recent) {
                    if (m.sender == "user") {
                        style.addMessage(m.body, m.timestamp, Person.Builder().setName("Moi").build())
                    } else {
                        style.addMessage(m.body, m.timestamp, coachPerson)
                    }
                }
            } else {
                style.addMessage(messageText, timestampMs, coachPerson)
            }

            val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(coachName)
                .setContentText(messageText)
                .setStyle(style)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .addAction(replyAction)
            if (circular != null) {
                builder.setLargeIcon(circular)
            }

            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, builder.build())
        } catch (_: Throwable) {
        }
    }

    fun toCircularBitmap(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height).coerceAtLeast(1)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        canvas.drawCircle(r, r, r, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val left = (src.width - size) / 2
        val top = (src.height - size) / 2
        canvas.drawBitmap(src, Rect(left, top, left + size, top + size), Rect(0, 0, size, size), paint)
        return out
    }
}

/** Handles inline Direct Reply straight from Android's notification shade! */
class CoachReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != CoachNotificationHelper.ACTION_DIRECT_REPLY) return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val replyText = results.getCharSequence(CoachNotificationHelper.KEY_TEXT_REPLY)?.toString()?.trim().orEmpty()
        if (replyText.isEmpty()) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val res = CoachEventEngine.handleUserMessage(context.applicationContext, replyText, notifyReply = true)
                if (res.replyBody.isNotEmpty()) {
                    CoachNotificationHelper.showCoachMessageNotification(context.applicationContext, res.replyBody)
                }
            } catch (_: Throwable) {
            } finally {
                try { pending.finish() } catch (_: Throwable) {}
            }
        }
    }
}
