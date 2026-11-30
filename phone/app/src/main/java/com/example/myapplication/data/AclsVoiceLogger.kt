package com.example.myapplication.data

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Fail-closed parser for the deliberately small ACLS voice vocabulary.
 *
 * Clinical tokens are emitted only when the normalized *whole utterance* begins
 * with the explicit wake verb "log" or "record" and its remaining payload matches
 * the documented grammar. We intentionally do not search for command substrings
 * inside ambient speech. Negative-rhythm payloads use the same wake requirement.
 */
object AclsVoiceCommandParser {
    private data class MedicationGrammar(
        val token: String,
        val aliases: List<List<String>>,
    )

    private val medicationGrammars = listOf(
        MedicationGrammar("epi", listOf(words("epinephrine"), words("epi"), words("adrenaline"))),
        MedicationGrammar("amio", listOf(words("amiodarone"), words("amio"))),
        MedicationGrammar("lido", listOf(words("lidocaine"), words("lido"))),
        MedicationGrammar("bicarb", listOf(words("bicarbonate"), words("bicarb"))),
        MedicationGrammar("calcium", listOf(words("calcium"))),
        MedicationGrammar("mag", listOf(words("magnesium"), words("mag"))),
    )

    private val negativeRhythmUtterances = setOf(
        words("rhythm is non shockable"),
        words("rhythm non shockable"),
        words("rhythm is nonshockable"),
        words("rhythm nonshockable"),
        words("non shockable rhythm"),
        words("nonshockable rhythm"),
        words("not a shockable rhythm"),
        words("not shockable"),
        words("non shockable"),
        words("nonshockable"),
        words("do not shock"),
        words("no shock"),
        words("asystole"),
        words("p e a"),
        words("pea"),
    )

    private val positiveRhythmUtterances = setOf(
        words("rhythm is shockable"),
        words("rhythm shockable"),
        words("shockable rhythm"),
        words("shockable"),
    )

    private val medicationCompletions = setOf("given", "administered", "pushed")

    private fun words(value: String): List<String> = value.split(' ')

    internal fun normalizedWords(text: String): List<String> = Regex("[a-z0-9]+")
        .findAll(
            text.lowercase(Locale.ROOT)
                .replace("don’t", "do not")
                .replace("don't", "do not"),
        )
        .map { it.value }
        .toList()

    private fun matchesMedication(core: List<String>, grammar: MedicationGrammar): Boolean =
        grammar.aliases.any { alias ->
            core == alias ||
                medicationCompletions.any { completion ->
                    core == alias + completion ||
                        core == alias + listOf("was", completion) ||
                        core == alias + listOf("has", "been", completion)
                }
        }

    private fun matchesShock(core: List<String>): Boolean {
        if (core in setOf(words("shock"), words("defib"), words("defibrillate"))) return true
        return core == words("shock delivered") ||
            core == words("shock was delivered") ||
            core == words("defibrillation delivered") ||
            core == words("defibrillation was delivered")
    }

    fun parse(text: String): String? {
        val utterance = normalizedWords(text)
        if (utterance.firstOrNull() !in setOf("log", "record")) return null
        val awakenedPayload = utterance.drop(1)
        val core = if (awakenedPayload.lastOrNull() == "now") awakenedPayload.dropLast(1) else awakenedPayload
        if (core.isEmpty()) return null

        if (core in negativeRhythmUtterances) return "rhythm-nonshockable"
        if (core in positiveRhythmUtterances) return "rhythm-shockable"

        medicationGrammars.firstOrNull { matchesMedication(core, it) }?.let { return it.token }
        if (matchesShock(core)) return "shock"

        return when (core) {
            words("pulse"), words("pulse check"), words("start pulse check"), words("check pulse") -> "pulse"
            words("new cycle"), words("next cycle"), words("cycle"), words("start new cycle"), words("start cpr cycle") -> "cycle"
            words("intubated"), words("patient intubated"), words("airway"), words("airway placed"),
            words("advanced airway placed"), words("tube"), words("tube placed"), words("supraglottic"),
            words("supraglottic placed"), words("intubation") -> "airway"
            words("iv access obtained"), words("i v access obtained"), words("io access obtained"),
            words("i o access obtained"), words("line placed"), words("iv access"), words("io access") -> "access"
            words("switch compressor"), words("rotate compressor") -> "compressor"
            else -> null
        }
    }
}

/**
 * Clinical dispatch gate for SpeechRecognizer callbacks. Partial hypotheses are
 * observation-only. A final callback considers only the recognizer's top
 * hypothesis and suppresses an identical final repeated in a short time window.
 */
class AclsVoiceCommandGate(private val duplicateWindowMs: Long = 1_500L) {
    private var previousToken: String? = null
    private var previousFinalAtMs: Long = Long.MIN_VALUE

    @Suppress("UNUSED_PARAMETER")
    fun onPartial(hypotheses: List<String>, nowMs: Long): String? = null

    @Synchronized
    fun onFinal(hypotheses: List<String>, nowMs: Long): String? {
        val top = hypotheses.firstOrNull() ?: return null
        val token = AclsVoiceCommandParser.parse(top) ?: return null
        val elapsed = nowMs - previousFinalAtMs
        if (token == previousToken && elapsed in 0..duplicateWindowMs) return null
        previousToken = token
        previousFinalAtMs = nowMs
        return token
    }
}

/**
 * Hands-free voice-command logging for a running code. Wraps the on-device
 * [SpeechRecognizer] in a self-restarting loop so the code leader can call out
 * "log epi", "record shock", "log pulse check" etc. without touching a screen covered in
 * gloves/fluids. Best-effort and fully local (no network) where the device's
 * recognizer supports offline; otherwise it needs connectivity.
 *
 * Emits a canonical token via [onCommand]; the UI maps the token to a log action.
 * Must be created and driven on the main thread (SpeechRecognizer requirement).
 */
class AclsVoiceLogger(
    private val context: Context,
    private val onCommand: (String) -> Unit,
    private val onState: (Boolean) -> Unit = {},
) {
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private val commandGate = AclsVoiceCommandGate()

    fun start() {
        if (active) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return
        active = true
        onState(true)
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(listener)
            }
            listenOnce()
        } catch (_: Exception) { active = false; onState(false) }
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    private fun listenOnce() {
        if (!active) return
        try { recognizer?.startListening(intent()) } catch (_: Exception) {}
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.let { commandGate.onFinal(it, android.os.SystemClock.elapsedRealtime()) }
                ?.let(onCommand)
            listenOnce()  // continuous loop
        }
        override fun onPartialResults(partialResults: Bundle?) {
            // Partial recognition is display-only: clinical actions require a final hypothesis.
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.let { commandGate.onPartial(it, android.os.SystemClock.elapsedRealtime()) }
        }
        override fun onError(error: Int) {
            // Busy/no-match/timeout — just restart the loop while active.
            listenOnce()
        }
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun stop() {
        active = false
        onState(false)
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
    }
}
