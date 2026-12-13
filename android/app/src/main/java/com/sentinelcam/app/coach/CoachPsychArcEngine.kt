package com.sentinelcam.app.coach

import android.content.Context
import com.sentinelcam.app.crypto.CryptoProtocol
import com.sentinelcam.app.storage.PortalPreferences
import org.json.JSONArray
import kotlin.random.Random

/**
 * V51 Multi-Stage Psychological Arc Engine ("Scénarios sur plusieurs coups"):
 * Replaces isolated one-off moves with coherent 10–45 minute psychological narratives:
 * - `honey_trap` ("La Fausse Liberté"): Warm unlock -> silent screen watch -> voice ambush -> surgical disable!
 * - `council_triangle` ("Good Cop / Bad Cop"): Léa offers secret deal -> Nadia bursts in 2 min later & flips the table!
 * - `slow_squeeze` ("L'Étau Progressif"): Audio whisper -> progressive gray dim -> interactive taunt -> Live Takeover -> disable!
 * - `debt_spiral` ("La Spirale de Dette"): Tempting "pay tonight" quote -> ruthless evening enforcement!
 */
object CoachPsychArcEngine {

    const val ARC_HONEY_TRAP = "honey_trap"
    const val ARC_COUNCIL_TRIANGLE = "council_triangle"
    const val ARC_SLOW_SQUEEZE = "slow_squeeze"
    const val ARC_DEBT_SPIRAL = "debt_spiral"

    fun arcLabelFr(kind: String): String = when (kind) {
        ARC_HONEY_TRAP -> "Fausse Liberté"
        ARC_COUNCIL_TRIANGLE -> "Triangle du Conseil"
        ARC_SLOW_SQUEEZE -> "Étau Progressif"
        ARC_DEBT_SPIRAL -> "Spirale de Dette"
        else -> "Stratégie active"
    }

    /** Starts a brand-new multi-stage psychological arc targeting `pkg` (or his #1 addictive app). */
    fun startArc(
        context: Context,
        store: CoachStore,
        requestedKind: String,
        targetPkg: String,
        targetName: String,
        nowMs: Long = System.currentTimeMillis()
    ): CoachPsychArcItem {
        val members = CoachCouncilEngine.getActiveMembers(store)
        val goodCop = members.firstOrNull { it.roleKey == "psychologist" } ?: members.first()
        val badCop = members.firstOrNull { it.roleKey == "financier" }
            ?: members.firstOrNull { it.id != goodCop.id }
            ?: goodCop
        val lead = members.first()

        val kind = when (requestedKind.lowercase()) {
            ARC_HONEY_TRAP, "fausse_liberte", "honey" -> ARC_HONEY_TRAP
            ARC_COUNCIL_TRIANGLE, "triangle", "good_bad" -> ARC_COUNCIL_TRIANGLE
            ARC_DEBT_SPIRAL, "debt", "dette" -> ARC_DEBT_SPIRAL
            else -> ARC_SLOW_SQUEEZE
        }

        val (spkLead, spkRival) = if (kind == ARC_COUNCIL_TRIANGLE) Pair(goodCop, badCop) else Pair(lead, badCop)
        val arc = CoachPsychArcItem(
            id = "arc-${CryptoProtocol.randomHex(5)}",
            arcKind = kind,
            stage = 0,
            targetPkg = targetPkg,
            targetName = targetName,
            leadMemberId = spkLead.id,
            leadMemberName = spkLead.name,
            rivalMemberId = spkRival.id,
            rivalMemberName = spkRival.name,
            startedAt = nowMs,
            nextBeatAt = nowMs + 70_000L,
            expiresAt = nowMs + 25 * 60_000L,
            status = "active",
            note = ""
        )
        store.db.upsertPsychArc(arc)
        executeStageBeat(context, store, arc, null, nowMs)
        return arc
    }

    /** Called by `CoachAutonomousDirector` on ticks: advances an active narrative arc if its next beat is due! */
    fun advanceActiveArcIfDue(
        context: Context,
        store: CoachStore,
        fgPkg: String,
        screenCtx: LiveScreenContext?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val arc = store.db.queryActivePsychArc(nowMs) ?: return false
        if (nowMs < arc.nextBeatAt) return false
        // Wait until user is actually interacting with target app (or any distraction) for maximum psychological impact
        val onTarget = fgPkg == arc.targetPkg || store.isDistractionPackage(fgPkg)
        if (!onTarget && arc.arcKind != ARC_COUNCIL_TRIANGLE) return false

        val nextStage = arc.stage + 1
        val updated = arc.copy(
            stage = nextStage,
            nextBeatAt = nowMs + 55_000L,
            note = screenCtx?.headline?.take(90)?.ifEmpty { arc.note } ?: arc.note
        )
        return executeStageBeat(context, store, updated, screenCtx, nowMs)
    }

    private fun executeStageBeat(
        context: Context,
        store: CoachStore,
        arc: CoachPsychArcItem,
        screenCtx: LiveScreenContext?,
        nowMs: Long
    ): Boolean {
        val u = CoachVoiceStyleEngine.formatUserTag(store)
        val app = arc.targetName
        val climate = CoachRestrictionGovernor.climate(store, nowMs)
        val seenQuote = screenCtx?.headline?.takeIf { it.length >= 8 }?.let { " (« $it »)" }
            ?: arc.note.takeIf { it.length >= 8 }?.let { " (« $it »)" }
            ?: ""

        when (arc.arcKind) {
            ARC_HONEY_TRAP -> when (arc.stage) {
                0 -> {
                    // Stage 0: Disarming false warmth — unlock the app cleanly so he lowers his guard!
                    CoachAppLearningEngine.enableAppNow(context, store, arc.targetPkg, CoachAppLearningEngine.TIER_OBSERVATION, nowMs)
                    PortalPreferences(context).removeAppLockRule(arc.targetPkg)
                    CoachFrictionGateActivity.grantGrace(arc.targetPkg, nowMs + 10 * 60_000L)
                    store.db.upsertPsychArc(arc.copy(nextBeatAt = nowMs + 65_000L))
                    CoachEventEngine.postProactiveCoachMessage(
                        context = context,
                        store = store,
                        body = "Allez$u, je suis de bonne humeur : je te laisse $app complètement libre quelques minutes. Profite sans pression.",
                        notify = true,
                        actionsJson = JSONArray().put("🔓 $app libérée (${arc.leadMemberName})").toString(),
                        speakerId = arc.leadMemberId,
                        speakerName = arc.leadMemberName
                    )
                    store.lastDirectorMove = "🍯 Fausse liberté posée sur $app"
                    return true
                }
                1 -> {
                    // Stage 1: Creepy audio whisper over his video with zero visual popup!
                    val whisper = "Je te regarde sur $app$seenQuote. Tu pensais vraiment que c’était un cadeau gratuit ?"
                    CoachVoiceEngine.speakOverAppAudio(context, whisper, arc.leadMemberId, arc.leadMemberName)
                    store.db.upsertPsychArc(arc.copy(nextBeatAt = nowMs + 45_000L))
                    store.lastDirectorMove = "🎙 Chuchotement audio sur $app"
                    return true
                }
                else -> {
                    // Stage 2: Slam the trap shut! Disable app + fine scaled to climate
                    val dur = CoachRestrictionGovernor.scaleMinutes(18, climate).coerceIn(8, 30)
                    val fine = CoachRestrictionGovernor.scaleFine(25, climate).coerceIn(10, 45)
                    CoachRestrictionGovernor.noteHardAction(store, nowMs)
                    val reason = "Fin de la récréation$u. Tu as mordu direct sur $app$seenQuote. Pause de $dur min et -$fine ${store.currencyLabel} pour la leçon."
                    CoachAppLearningEngine.disableAppTemporarily(context, store, arc.targetPkg, dur, reason, arc.leadMemberName, nowMs)
                    store.debit(fine, "fine", "Piège Fausse Liberté ($app)", "A profité de l’appât sans se retenir.", allowZeroFloor = true)
                    CoachAppBlockOverlay.show(context, com.sentinelcam.app.control.AppBlockActivity.MODE_APP_LOCK, arc.targetPkg, app, nowMs + dur * 60_000L, reason, arc.leadMemberName)
                    CoachEventEngine.postProactiveCoachMessage(
                        context = context,
                        store = store,
                        body = reason,
                        notify = true,
                        actionsJson = JSONArray().put("🪤 Fausse liberté refermée · ${dur}m").put("💸 -$fine ${store.currencyLabel}").toString(),
                        speakerId = arc.leadMemberId,
                        speakerName = arc.leadMemberName,
                        choicesJson = JSONArray().put("Ok tu m’as bien eu").put("Négocier un gage").toString()
                    )
                    store.db.upsertPsychArc(arc.copy(status = "completed"))
                    store.lastDirectorMove = "🪤 Arc Fausse Liberté refermé sur $app"
                    return true
                }
            }

            ARC_COUNCIL_TRIANGLE -> when (arc.stage) {
                0 -> {
                    // Stage 0: Léa (Good Cop) secretly offers him a cheap tempting pass behind Nadia's back!
                    val cheap = (store.computePassPrice(15, arc.targetPkg, nowMs) * 0.6).toInt().coerceAtLeast(15)
                    store.db.upsertPsychArc(arc.copy(nextBeatAt = nowMs + 85_000L))
                    CoachEventEngine.postProactiveCoachMessage(
                        context = context,
                        store = store,
                        body = "Psst$u… ${arc.rivalMemberName} ne regarde pas là. Si tu veux $app 15 minutes tranquille, je te fais un tarif discret à $cheap ${store.currencyLabel}. Mais motus hein.",
                        notify = true,
                        actionsJson = JSONArray().put("🤫 Offre secrète de ${arc.leadMemberName}").toString(),
                        speakerId = arc.leadMemberId,
                        speakerName = arc.leadMemberName,
                        choicesJson = JSONArray()
                            .put("J’accepte ton deal ${arc.leadMemberName}")
                            .put("Non, je sens le piège")
                            .toString()
                    )
                    store.lastDirectorMove = "🤫 Good Cop (${arc.leadMemberName}) tente un deal"
                    return true
                }
                else -> {
                    // Stage 1: Nadia (Bad Cop) bursts in, catches them, scales price bump & disable!
                    val dur = CoachRestrictionGovernor.scaleMinutes(18, climate).coerceIn(8, 30)
                    CoachRestrictionGovernor.noteHardAction(store, nowMs)
                    store.priceBoostMultiplier = 1.30
                    store.priceBoostUntilMs = nowMs + 45 * 60_000L
                    val reason = "Tu croyais vraiment passer dans mon dos avec ${arc.leadMemberName}$u ? Je vois tout. Tarifs +30 % et $app en pause $dur min."
                    CoachAppLearningEngine.disableAppTemporarily(context, store, arc.targetPkg, dur, reason, arc.rivalMemberName, nowMs)
                    CoachEventEngine.postProactiveCoachMessage(
                        context = context,
                        store = store,
                        body = reason,
                        notify = true,
                        actionsJson = JSONArray().put("⚖️ ${arc.rivalMemberName} reprend la main").put("📈 Tarifs +30 %").toString(),
                        speakerId = arc.rivalMemberId,
                        speakerName = arc.rivalMemberName,
                        choicesJson = JSONArray()
                            .put("J’obéis à ${arc.rivalMemberName}")
                            .put("Défends-moi ${arc.leadMemberName} !")
                            .put("Je pose mon téléphone")
                            .toString()
                    )
                    store.db.upsertPsychArc(arc.copy(status = "completed"))
                    store.lastDirectorMove = "⚔️ Triangle du Conseil (${arc.rivalMemberName} frappe)"
                    return true
                }
            }

            ARC_SLOW_SQUEEZE -> when (arc.stage) {
                0 -> {
                    // Stage 0: Subtle progressive gray dim level 2 + quiet audio whisper
                    store.screenTintMode = "dim_gray"
                    CoachScreenTintOverlay.syncLevel(context, "dim_gray", 2)
                    CoachVoiceEngine.speakOverAppAudio(
                        context,
                        "Toujours sur $app$seenQuote… Je commence à éteindre les couleurs.",
                        arc.leadMemberId,
                        arc.leadMemberName
                    )
                    store.db.upsertPsychArc(arc.copy(nextBeatAt = nowMs + 42_000L))
                    store.lastDirectorMove = "🌫 Étau 1/3 : voile gris + voix sur $app"
                    return true
                }
                1 -> {
                    // Stage 1: Darker gray veil level 3 + sneaky media pause + interactive floating ultimatum with live handlers!
                    CoachScreenTintOverlay.syncLevel(context, "dim_gray", 3)
                    CoachAudioControlHelper.sabotageMediaPulse(context)
                    val appCtx = context.applicationContext
                    CoachFloatingPresenceOverlay.showInteractive(
                        context = appCtx,
                        message = "Ton écran s’assombrit sur $app$seenQuote. On s’arrête là ?",
                        speakerId = arc.leadMemberId,
                        speakerName = arc.leadMemberName,
                        choices = listOf("Je ferme $app", "Laisse 5 min", "On parie"),
                        choiceHandler = { choice ->
                            when {
                                choice.startsWith("Je ferme") -> {
                                    store.db.upsertPsychArc(arc.copy(status = "completed"))
                                    store.screenTintMode = "off"
                                    CoachScreenTintOverlay.syncMode(appCtx, "off")
                                    CoachAppLearningEngine.recordCompliance(store, arc.targetPkg, obeyed = true)
                                    CoachAppLearningEngine.markAppCutOrLeft(arc.targetPkg, app)
                                    com.sentinelcam.app.control.SentinelAccessibilityService.requestPressHome()
                                }
                                choice.contains("5 min") -> {
                                    Thread {
                                        val r = CoachRestrictionGovernor.requestGrace(appCtx, store, arc.targetPkg, app, 5)
                                        if (r.granted) {
                                            store.db.upsertPsychArc(arc.copy(status = "completed"))
                                            store.screenTintMode = "off"
                                            CoachScreenTintOverlay.syncMode(appCtx, "off")
                                        }
                                        CoachFloatingPresenceOverlay.show(appCtx, r.line, 7_500L, arc.leadMemberId, arc.leadMemberName)
                                    }.start()
                                }
                            }
                        }
                    )
                    store.db.upsertPsychArc(arc.copy(nextBeatAt = nowMs + 40_000L))
                    store.lastDirectorMove = "🌫 Étau 2/3 : pause média + ultimatum flottant"
                    return true
                }
                else -> {
                    // Stage 2: Climax — Live Takeover to inspect & close + scaled disable!
                    val dur = CoachRestrictionGovernor.scaleMinutes(15, climate).coerceIn(6, 25)
                    CoachRestrictionGovernor.noteHardAction(store, nowMs)
                    CoachScreenTintOverlay.syncMode(context, "off")
                    store.screenTintMode = "off"
                    CoachAppLearningEngine.disableAppTemporarily(
                        context,
                        store,
                        arc.targetPkg,
                        dur,
                        "Tu as ignoré mes deux avertissements sur $app$seenQuote. Pause $dur min.",
                        arc.leadMemberName,
                        nowMs
                    )
                    CoachLiveTakeoverAgent.startSession(
                        context = context,
                        mode = CoachLiveTakeoverAgent.MODE_INSPECT_AND_CLOSE,
                        goal = "Conclusion de l’Étau Progressif : l’utilisateur a ignoré le voile gris et l’avertissement sur $app$seenQuote. Commente calmement et ferme $app.",
                        speakerId = arc.leadMemberId,
                        maxSteps = 3,
                        maxDurationSec = 24
                    )
                    store.db.upsertPsychArc(arc.copy(status = "completed"))
                    store.lastDirectorMove = "🤖 Étau 3/3 : Live Takeover + pause $app (${dur}m)"
                    return true
                }
            }

            else -> {
                // ARC_DEBT_SPIRAL
                val price = store.computePassPrice(20, arc.targetPkg, nowMs)
                val qId = "q-${CryptoProtocol.randomHex(5)}"
                store.db.upsertQuote(
                    CoachQuote(
                        id = qId,
                        timestamp = nowMs,
                        expiresAt = nowMs + 12 * 60_000L,
                        kind = "app_pass",
                        targetPkg = arc.targetPkg,
                        targetName = app,
                        durationMin = 20,
                        price = (price / 2).coerceAtLeast(15),
                        status = "pending",
                        quoteMode = "time_debt",
                        debtLockMin = 90,
                        debtStartHour = 21
                    )
                )
                CoachEventEngine.postProactiveCoachMessage(
                    context = context,
                    store = store,
                    body = "Je vois que $app te démange$u. Je peux te l’ouvrir 20 min à moitié prix maintenant… mais tu me devras 1h30 de verrouillage strict dès 21h ce soir. Tentant, non ?",
                    notify = true,
                    quoteId = qId,
                    actionsJson = JSONArray().put("💳 Offre Dette de Temps (21h)").toString(),
                    speakerId = arc.rivalMemberId,
                    speakerName = arc.rivalMemberName
                )
                store.db.upsertPsychArc(arc.copy(status = "completed"))
                store.lastDirectorMove = "💳 Spirale de Dette proposée sur $app"
                return true
            }
        }
    }

    fun pickAutoArcKind(): String = listOf(ARC_HONEY_TRAP, ARC_COUNCIL_TRIANGLE, ARC_SLOW_SQUEEZE, ARC_DEBT_SPIRAL)[Random.nextInt(4)]
}
