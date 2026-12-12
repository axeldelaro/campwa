package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.service.CameraForegroundService
import org.json.JSONArray

/**
 * #3 Anti-Sedentary Guard ("Bouge pour débloquer" - v43):
 * Monitors real active screen time vs hardware step counter.
 * If the user stays glued to the screen for >= `sedentaryScreenMin` (default 60m) with fewer than 30 steps,
 * locks distraction apps until they physically walk `sedentaryRequiredSteps` (default 150 steps).
 * 100% local, privacy-preserving, safely revocable via Emergency PIN.
 */
object CoachSedentaryGuard {

    /** Evaluated on every 60s heartbeat inside CoachEventEngine when screen is ON. */
    fun evaluateHeartbeat(context: Context, store: CoachStore, todayScreenMin: Int) {
        if (!store.coachEnabled || !store.sedentaryGuardEnabled) return
        val stepsNow = store.getStepsToday()

        // First run of the day: establish clean baseline so we don't fire immediately at 0 min!
        if (store.sedentaryAnchorScreenMin == 0 && store.sedentaryAnchorSteps == 0 && todayScreenMin > 0) {
            store.sedentaryAnchorScreenMin = todayScreenMin
            store.sedentaryAnchorSteps = stepsNow
            return
        }

        if (store.sedentaryLockActive) {
            checkAndUnlockIfStepsMet(context, store, stepsNow, todayScreenMin)
            return
        }

        val screenDelta = (todayScreenMin - store.sedentaryAnchorScreenMin).coerceAtLeast(0)
        val stepsDelta = (stepsNow - store.sedentaryAnchorSteps).coerceAtLeast(0)

        // If user naturally walked >= 50 steps, refresh anchor cleanly!
        if (stepsDelta >= 50) {
            store.sedentaryAnchorScreenMin = todayScreenMin
            store.sedentaryAnchorSteps = stepsNow
            return
        }

        if (screenDelta >= store.sedentaryScreenMin && stepsDelta < 30) {
            triggerSedentaryLock(
                context = context,
                store = store,
                requiredSteps = store.sedentaryRequiredSteps,
                reason = "$screenDelta min d’écran avec seulement $stepsDelta pas."
            )
        }
    }

    /** Can also be triggered on demand by the AI Council or manual button. */
    fun triggerSedentaryLock(
        context: Context,
        store: CoachStore,
        requiredSteps: Int = store.sedentaryRequiredSteps,
        reason: String = "Pause mouvement imposée."
    ) {
        val req = requiredSteps.coerceIn(30, 600)
        store.sedentaryRequiredSteps = req
        store.sedentaryBaselineSteps = store.getStepsToday()
        store.sedentaryLockActive = true

        // Apply subtle dim_gray nudge if tint not already set
        if (store.screenTintMode == "off") {
            CoachScreenTintOverlay.syncMode(context, "dim_gray")
        }
        CameraForegroundService.syncAccessChannels(context)
        CoachControlExecutor.vibratePattern(context, "strict_double")

        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val speaker = CoachCouncilEngine.getActiveMembers(store).firstOrNull()
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = "Stop$u. $reason Je verrouille tes distractions jusqu’à ce que tu te lèves et fasses $req pas réels.",
            notify = true,
            actionsJson = JSONArray().put("🚶 Anti-sédentarité ($req pas requis)").toString(),
            speakerId = speaker?.id,
            speakerName = speaker?.name
        )
    }

    /** Called live from CoachStepCounterHelper whenever hardware pedometer advances. */
    fun checkAndUnlockIfStepsMet(
        context: Context,
        store: CoachStore,
        stepsNow: Int = store.getStepsToday(),
        currentScreenMin: Int = store.sedentaryAnchorScreenMin
    ): Boolean {
        if (!store.sedentaryLockActive) return false
        val done = (stepsNow - store.sedentaryBaselineSteps).coerceAtLeast(0)
        val req = store.sedentaryRequiredSteps
        if (done < req) return false

        store.clearSedentaryLock(currentScreenMin)
        if (store.screenTintMode == "off") {
            CoachScreenTintOverlay.syncMode(context, "off")
        }
        store.addDisciplineXp(25)
        store.adjustMood(-5, "A marché $done pas pour lever l’anti-sédentarité")
        val tx = store.credit(15, "bonus", "Pause mouvement réussie", "$done pas effectués.", isChallenge = true)
        CameraForegroundService.syncAccessChannels(context)

        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val gained = tx?.amount ?: 0
        val bonusTxt = if (gained > 0) " (+$gained ${store.currencyLabel}, +25 XP)" else " (+25 XP)"
        CoachEventEngine.postProactiveCoachMessage(
            context = context,
            store = store,
            body = "Bien joué$u : $done pas validés$bonusTxt. Tes distractions sont rouvertes — pense à te lever régulièrement.",
            notify = true,
            actionsJson = JSONArray().put("🚶 $done/$req pas validés ✓").toString()
        )
        return true
    }
}
