package com.sentinelcam.app.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.sentinelcam.app.control.SentinelAccessibilityService
import org.json.JSONArray

/**
 * OEM-Proof Background-Safe Mindful Friction Gate Overlay (v47):
 * - Runs as `TYPE_ACCESSIBILITY_OVERLAY` (or `TYPE_APPLICATION_OVERLAY`) so it reliably intercepts
 *   distraction apps on Xiaomi HyperOS, Samsung One UI & Android 15 even when BAL blocks Activities!
 */
object CoachFrictionOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWm: WindowManager? = null
    private var rootView: View? = null
    private var avatarBmp: Bitmap? = null
    private var tickRunnable: Runnable? = null

    @Volatile
    var isShowing: Boolean = false
        private set

    fun canShow(context: Context): Boolean {
        val a11yOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 &&
            SentinelAccessibilityService.getServiceContext() != null &&
            SentinelAccessibilityService.getOverlayWindowManager() != null
        return a11yOk || Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    fun show(context: Context, pkg: String, appName: String, seconds: Int): Boolean {
        val appCtx = context.applicationContext
        if (!canShow(appCtx)) return false
        if (isShowing) return true

        mainHandler.post {
            try {
                dismissImmediateLocked()

                val a11yCtx = SentinelAccessibilityService.getServiceContext()
                val a11yWm = SentinelAccessibilityService.getOverlayWindowManager()
                val useA11y = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && a11yCtx != null && a11yWm != null
                val uiCtx = if (useA11y) a11yCtx!! else appCtx
                val wm = if (useA11y) a11yWm!! else appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val density = uiCtx.resources.displayMetrics.density
                val dp: (Int) -> Int = { v -> (v * density).toInt() }

                val store = CoachStore(appCtx)
                val profile = store.db.getAppProfile(pkg)
                val climate = CoachRestrictionGovernor.climate(store)
                val graceMs = CoachRestrictionGovernor.frictionGraceMs(store)
                val graceMin = (graceMs / 60_000L).toInt().coerceAtLeast(10)
                val needReason = store.frictionGateRequireReason && climate.leniency < 58
                val member = CoachCouncilEngine.getActiveMembers(store).randomOrNull()
                val spkId = member?.id ?: "lead"
                val spkName = member?.name ?: store.coachName
                val safeSec = seconds.coerceIn(5, 18)
                var secLeft = safeSec
                var chosenReason = ""
                val customPrompt = profile?.frictionPrompt?.trim().orEmpty()
                val opensToday = profile?.opensToday ?: 0
                val promptQuestion = customPrompt.ifEmpty {
                    if (opensToday >= 4) {
                        "Déjà la ${opensToday}e fois sur $appName aujourd’hui… Tu sais ce que tu viens chercher ou c’est un réflexe ?"
                    } else {
                        "Petite pause avant d’ouvrir $appName. Prends ${safeSec}s pour décider si c’est vraiment le bon moment."
                    }
                }

                val root = LinearLayout(uiCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.argb(245, 9, 12, 24))
                    setPadding(dp(24), dp(48), dp(24), dp(36))
                    isClickable = true
                    isFocusable = false
                    setOnTouchListener { _, _ -> true }
                }

                val avSize = dp(86)
                val rawBytes = if (spkId != "lead") store.getCouncilAvatarBytes(spkId) ?: store.getAvatarBytes() else store.getAvatarBytes()
                val circ = rawBytes?.let { buildCircleBitmap(it, avSize) }
                if (circ != null) {
                    avatarBmp = circ
                    val iv = ImageView(uiCtx).apply {
                        setImageBitmap(circ)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    root.addView(iv, LinearLayout.LayoutParams(avSize, avSize))
                }

                val badge = TextView(uiCtx).apply {
                    text = "👁️ PAUSE CONSCIENTE · $spkName"
                    setTextColor(Color.parseColor("#FDA4AF"))
                    textSize = 11.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    setPadding(0, dp(14), 0, dp(6))
                }
                root.addView(badge)

                val titleTv = TextView(uiCtx).apply {
                    text = promptQuestion
                    setTextColor(Color.WHITE)
                    textSize = 19f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(6), 0, dp(6), dp(12))
                }
                root.addView(titleTv)

                val timerTv = TextView(uiCtx).apply {
                    text = "${secLeft}s"
                    setTextColor(Color.parseColor("#FB7185"))
                    textSize = 42f
                    setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
                root.addView(timerTv)

                val reasons = listOf("Message / info précise", "Courte pause consciente", "Juste par réflexe")
                val reasonViews = ArrayList<Pair<String, TextView>>()
                val openBtn = TextView(uiCtx)

                val refreshOpenState: () -> Unit = {
                    val ready = secLeft <= 0 && (!needReason || chosenReason.isNotEmpty())
                    openBtn.alpha = if (ready) 1f else 0.45f
                    openBtn.text = when {
                        secLeft > 0 -> "Patiente (${secLeft}s)…"
                        needReason && chosenReason.isEmpty() -> "Choisis ta raison ci-dessus"
                        else -> "Ouvrir $appName ($graceMin min)"
                    }
                }

                if (needReason) {
                    val chipBox = LinearLayout(uiCtx).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(12), 0, dp(16))
                    }
                    for (r in reasons) {
                        val tv = TextView(uiCtx).apply {
                            text = r
                            setTextColor(Color.WHITE)
                            textSize = 13.5f
                            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                            gravity = Gravity.CENTER
                            setPadding(dp(14), dp(11), dp(14), dp(11))
                            background = GradientDrawable().apply {
                                setColor(Color.parseColor("#1E293B"))
                                cornerRadius = dp(12).toFloat()
                                setStroke(dp(1), Color.parseColor("#334155"))
                            }
                            setOnClickListener {
                                chosenReason = r
                                for ((label, view) in reasonViews) {
                                    view.background = GradientDrawable().apply {
                                        setColor(if (label == chosenReason) Color.parseColor("#881337") else Color.parseColor("#1E293B"))
                                        cornerRadius = dp(12).toFloat()
                                        setStroke(dp(1), if (label == chosenReason) Color.parseColor("#F43F5E") else Color.parseColor("#334155"))
                                    }
                                }
                                refreshOpenState()
                            }
                        }
                        reasonViews.add(Pair(r, tv))
                        chipBox.addView(
                            tv,
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(8)
                            }
                        )
                    }
                    root.addView(chipBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                }

                val resistBtn = TextView(uiCtx).apply {
                    text = "✓ Je laisse tomber $appName (+15 XP)"
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#10B981"))
                        cornerRadius = dp(14).toFloat()
                    }
                    setOnClickListener {
                        dismissImmediateLocked()
                        Thread {
                            try {
                                val resisted = store.incrementFrictionResistedToday()
                                store.addDisciplineXp(15)
                                store.adjustMood(-4, "A renoncé à $appName au sas")
                                store.adjustTrust(+3)
                                CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = true)
                                CoachAppLearningEngine.markAppCutOrLeft(pkg, appName)
                                CoachEventEngine.postProactiveCoachMessage(
                                    context = appCtx,
                                    store = store,
                                    body = "Tiens… tu as refermé $appName sans insister ($resisted× aujourd’hui). Pas mal. Je note que tu sais te retenir quand je te regarde.",
                                    notify = false,
                                    actionsJson = JSONArray().put("✓ Renoncement $appName (+15 XP)").toString(),
                                    speakerId = spkId,
                                    speakerName = spkName
                                )
                            } catch (_: Throwable) {}
                        }.start()
                        SentinelAccessibilityService.requestPressHome()
                    }
                }
                root.addView(
                    resistBtn,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    }
                )

                openBtn.apply {
                    setTextColor(Color.WHITE)
                    textSize = 13.5f
                    setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(13), dp(16), dp(13))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E293B"))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.parseColor("#475569"))
                    }
                    setOnClickListener {
                        if (secLeft > 0) return@setOnClickListener
                        if (needReason && chosenReason.isEmpty()) return@setOnClickListener
                        CoachFrictionGateActivity.grantGrace(pkg, System.currentTimeMillis() + graceMs)
                        if (chosenReason.contains("réflexe", ignoreCase = true)) {
                            CoachAppLearningEngine.recordCompliance(store, pkg, obeyed = false)
                        }
                        if (chosenReason.isNotEmpty()) {
                            store.db.insertMemory("Ouverture $appName justifiée par : « $chosenReason ».", weight = 2)
                            if (chosenReason.contains("réflexe", ignoreCase = true)) {
                                store.db.upsertLongMemory("excuse", "A avoué ouvrir $appName « juste par réflexe ».", importance = 4)
                            }
                        }
                        dismissImmediateLocked()
                    }
                }
                root.addView(openBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                refreshOpenState()

                val winType = when {
                    useA11y -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.TRANSLUCENT
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }

                wm.addView(root, lp)
                attachedWm = wm
                rootView = root
                isShowing = true

                val tick = object : Runnable {
                    override fun run() {
                        if (!isShowing) return
                        if (secLeft > 0) {
                            secLeft--
                            timerTv.text = if (secLeft > 0) "${secLeft}s" else "Prêt"
                            refreshOpenState()
                            mainHandler.postDelayed(this, 1_000L)
                        }
                    }
                }
                tickRunnable = tick
                mainHandler.postDelayed(tick, 1_000L)
            } catch (_: Throwable) {
                dismissImmediateLocked()
            }
        }
        return true
    }

    fun dismissNow() {
        mainHandler.post { dismissImmediateLocked() }
    }

    private fun dismissImmediateLocked() {
        tickRunnable?.let { mainHandler.removeCallbacks(it) }
        tickRunnable = null
        val v = rootView
        val wm = attachedWm
        rootView = null
        attachedWm = null
        isShowing = false
        if (v != null && wm != null) {
            try { wm.removeViewImmediate(v) } catch (_: Throwable) {
                try { wm.removeView(v) } catch (_: Throwable) {}
            }
        }
        val b = avatarBmp
        avatarBmp = null
        if (b != null) {
            try { if (!b.isRecycled) b.recycle() } catch (_: Throwable) {}
        }
    }

    private fun buildCircleBitmap(bytes: ByteArray, sizePx: Int): Bitmap? {
        return try {
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(src.width, src.height).coerceAtLeast(1)
            val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            if (crop !== src) src.recycle()
            val scaled = Bitmap.createScaledBitmap(crop, sizePx, sizePx, true)
            if (scaled !== crop) crop.recycle()
            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val r = sizePx / 2f
            canvas.drawCircle(r, r, r, paint)
            scaled.recycle()
            out
        } catch (_: Throwable) {
            null
        }
    }
}
