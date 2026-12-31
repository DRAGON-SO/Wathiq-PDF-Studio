package com.wathiq.pdfstudio.feature.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Saved voice language. For speech *recognition* this is only the
 * locale requested from the device engine (ar-EG included): the
 * platform gives no proof the engine actually recognised Egyptian
 * dialect, and the UI must never claim it did. For *synthesis* the
 * exact country voice is verified (see [AssistantSpeechOutput]).
 */
internal enum class AssistantVoiceLanguage(val tag: String) {
    FUSHA("ar-SA"),
    EGYPTIAN("ar-EG"),
    ENGLISH("en-US");

    companion object {
        fun fromName(name: String?): AssistantVoiceLanguage =
            entries.firstOrNull { it.name == name } ?: FUSHA
    }
}

internal class AssistantVoicePrefs(context: Context) {
    private val prefs = context.getSharedPreferences(
        "wathiq_assistant_voice", Context.MODE_PRIVATE
    )

    var language: AssistantVoiceLanguage
        get() = AssistantVoiceLanguage.fromName(prefs.getString(KEY_LANG, null))
        set(value) = prefs.edit().putString(KEY_LANG, value.name).apply()

    var speechRate: Float
        get() = prefs.getFloat(KEY_RATE, 1.0f).coerceIn(0.6f, 1.6f)
        set(value) = prefs.edit()
            .putFloat(KEY_RATE, value.coerceIn(0.6f, 1.6f)).apply()

    var autoRead: Boolean
        get() = prefs.getBoolean(KEY_AUTO, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO, value).apply()

    private companion object {
        const val KEY_LANG = "language"
        const val KEY_RATE = "rate"
        const val KEY_AUTO = "auto_read"
    }
}

/**
 * Speech recognition via the device engine. The transcript is handed
 * back as editable text; nothing is sent automatically. Availability
 * and dialect accuracy depend on the device engine — callers must say
 * so plainly instead of promising recognition quality.
 *
 * Race safety: every session carries a generation; callbacks from a
 * superseded/cancelled recognizer are ignored, so a stale result can
 * never overwrite a newer draft or flip the listening state.
 * [finish] is graceful (stopListening: the final result is still
 * delivered); [stop] is a hard cancel for send/dispose.
 */
internal class AssistantSpeechInput(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onNote: (String) -> Unit = {}
) {
    private var retriedGenericArabic = false
    private var recognizer: SpeechRecognizer? = null
    private var generation = 0
    private var finishingGeneration = -1
    private val handler = android.os.Handler(
        android.os.Looper.getMainLooper()
    )

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(language: AssistantVoiceLanguage, arabicUi: Boolean) {
        retriedGenericArabic = false
        startInternal(language, arabicUi)
    }

    private fun isCurrent(gen: Int, speech: SpeechRecognizer): Boolean =
        gen == generation && recognizer === speech

    private fun destroyRecognizer(speech: SpeechRecognizer?) {
        try {
            speech?.destroy()
        } catch (e: Exception) {
            // Already gone.
        }
        if (recognizer === speech) recognizer = null
    }

    private fun startInternal(
        language: AssistantVoiceLanguage,
        arabicUi: Boolean
    ) {
        if (!isAvailable) {
            onError(
                if (arabicUi) {
                    "محرك التعرف على الكلام غير متاح على هذا الجهاز."
                } else {
                    "Speech recognition is not available on this device."
                }
            )
            return
        }
        // Supersede any previous session: its callbacks go stale.
        generation++
        finishingGeneration = -1
        val previous = recognizer
        recognizer = null
        try {
            previous?.cancel()
        } catch (e: Exception) {
            // Already gone.
        }
        destroyRecognizer(previous)
        val gen = generation
        val speech = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = speech
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (isCurrent(gen, speech)) onListeningChanged(true)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            // Speech ended but the final result is still coming:
            // stay "listening" until results/error, so the UI does
            // not invite a new session that races this result.
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (!isCurrent(gen, speech)) return
                // Language retry starts a fresh generation; every
                // other error ends this session.
                val retry = (error ==
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error ==
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) &&
                    language == AssistantVoiceLanguage.EGYPTIAN &&
                    !retriedGenericArabic &&
                    finishingGeneration != gen
                if (retry) {
                    retriedGenericArabic = true
                    onNote(
                        if (arabicUi) {
                            "تنبيه: رفض محرك جهازك طلب ar-EG، فأعيد الاستماع بالعربية العامة. التعرف لا يثبت اللهجة أصلاً."
                        } else {
                            "Note: your device engine rejected the ar-EG request; listening again in general Arabic. Recognition never proves the dialect."
                        }
                    )
                    startInternal(AssistantVoiceLanguage.FUSHA, arabicUi)
                    return
                }
                destroyRecognizer(speech)
                onListeningChanged(false)
                onError(
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            if (arabicUi) {
                                "يلزم إذن الميكروفون للتعرف على الكلام."
                            } else {
                                "Microphone permission is required."
                            }
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                        SpeechRecognizer.ERROR_CLIENT ->
                            if (arabicUi) {
                                "لم أفهم الكلام. قرّب الميكروفون وأعد المحاولة، أو اكتب السؤال."
                            } else {
                                "I could not understand that. Try again closer to the microphone, or type."
                            }
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            if (arabicUi) {
                                "هذه اللغة/اللهجة غير متاحة في محرك جهازك. جرّب الفصحى أو نزّل حزمة اللغة من إعدادات التعرف على الكلام."
                            } else {
                                "This language/dialect is unavailable in your device engine. Try fusha or download the language pack."
                            }
                        else ->
                            if (arabicUi) {
                                "تعذّر التعرف على الكلام على هذا الجهاز. يمكنك الكتابة بدلاً من ذلك."
                            } else {
                                "Speech recognition failed on this device. You can type instead."
                            }
                    }
                )
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent(gen, speech)) return
                destroyRecognizer(speech)
                onListeningChanged(false)
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) onFinal(text) else onError(
                    if (arabicUi) "لم يصل نص مفهوم. أعد المحاولة."
                    else "No understandable text was recognised. Try again."
                )
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent(gen, speech) ||
                    finishingGeneration == gen
                ) {
                    return
                }
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) onPartial(text)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.tag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // Prefer on-device when the engine offers it; if it does
            // not, the system engine may process audio per its own
            // policy, which the UI discloses before first use.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            speech.startListening(intent)
            onListeningChanged(true)
        } catch (e: Exception) {
            if (isCurrent(gen, speech)) {
                destroyRecognizer(speech)
                onListeningChanged(false)
                onError(
                    if (arabicUi) "تعذّر بدء التعرف على الكلام."
                    else "Could not start speech recognition."
                )
            }
        }
    }

    /**
     * Graceful finish: stop capturing but still deliver the final
     * result. If the engine never answers, a watchdog ends the
     * session instead of leaving the UI listening forever.
     */
    fun finish(arabicUi: Boolean) {
        val speech = recognizer ?: return
        val gen = generation
        if (finishingGeneration == gen) return
        finishingGeneration = gen
        try {
            speech.stopListening()
        } catch (e: Exception) {
            stop()
            return
        }
        handler.postDelayed({
            if (gen == generation && recognizer === speech) {
                generation++
                finishingGeneration = -1
                destroyRecognizer(speech)
                onListeningChanged(false)
                onError(
                    if (arabicUi) {
                        "تأخر محرك التعرف في إنهاء الاستماع، فأوقفته. أعد المحاولة أو اكتب السؤال."
                    } else {
                        "The recognition engine did not finish in time, so I stopped it. Try again or type."
                    }
                )
            }
        }, FINISH_TIMEOUT_MS)
    }

    /** Hard cancel: no result is delivered after this. */
    fun stop() {
        generation++
        finishingGeneration = -1
        val speech = recognizer
        recognizer = null
        try {
            speech?.cancel()
        } catch (e: Exception) {
            // Already gone.
        }
        destroyRecognizer(speech)
        onListeningChanged(false)
    }

    private companion object {
        const val FINISH_TIMEOUT_MS = 6_000L
    }
}

/**
 * Text-to-speech with locale fallback reporting. A country voice
 * (ar-EG Egyptian, ar-SA fusha, en-US) counts as present ONLY when
 * setLanguage returns LANG_COUNTRY_AVAILABLE or better
 * (LANG_COUNTRY_VAR_AVAILABLE): LANG_AVAILABLE means the language
 * exists in some other country variant, which must never be sold as
 * Egyptian — plain Arabic is used instead and [localeFallback]
 * tells the UI to announce that. Pause stops at the current
 * sentence and resume continues from there. Every speak/pause/
 * resume/stop bumps a generation embedded in the utterance id, so
 * a late onDone/onError from a stopped utterance can never advance
 * or kill the resumed one.
 */
internal class AssistantSpeechOutput(
    context: Context,
    private val onStateChanged: () -> Unit
) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var sentences: List<String> = emptyList()
    private var nextIndex = 0
    private var language: AssistantVoiceLanguage = AssistantVoiceLanguage.FUSHA
    private var rate: Float = 1.0f

    var isSpeaking: Boolean = false
        private set
    var isPaused: Boolean = false
        private set
    var localeFallback: Boolean = false
        private set
    var unavailable: Boolean = false
        private set
    private var generation = 0

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            unavailable = !ready
            onStateChanged()
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                if (!isCurrentUtterance(utteranceId)) return
                nextIndex++
                speakNext()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) =
                handleUtteranceError(utteranceId)

            override fun onError(utteranceId: String?, errorCode: Int) =
                handleUtteranceError(utteranceId)
        })
    }

    private fun currentUtteranceId(): String =
        "wathiq-$generation-$nextIndex"

    /** Only the live utterance of the live generation counts. */
    private fun isCurrentUtterance(utteranceId: String?): Boolean =
        isSpeaking && !isPaused &&
            utteranceId == currentUtteranceId()

    private fun handleUtteranceError(utteranceId: String?) {
        // A stale error (paused/stopped/superseded utterance) must
        // not kill the current playback.
        if (!isCurrentUtterance(utteranceId)) return
        generation++
        isSpeaking = false
        isPaused = false
        unavailable = true
        onStateChanged()
    }

    fun speak(
        text: String,
        language: AssistantVoiceLanguage,
        rate: Float
    ): Boolean {
        val engine = tts ?: return false
        if (!ready) {
            unavailable = true
            onStateChanged()
            return false
        }
        this.language = language
        this.rate = rate
        generation++
        isSpeaking = false
        isPaused = false
        engine.stop()
        when (applyLocale(engine, language)) {
            LocaleResult.EXACT -> localeFallback = false
            LocaleResult.GENERIC -> localeFallback = true
            LocaleResult.UNAVAILABLE -> {
                unavailable = true
                onStateChanged()
                return false
            }
        }
        unavailable = false
        engine.setSpeechRate(rate)
        sentences = splitForSpeech(text)
        nextIndex = 0
        isPaused = false
        if (sentences.isEmpty()) return false
        speakNext()
        return true
    }

    private enum class LocaleResult { EXACT, GENERIC, UNAVAILABLE }

    private fun applyLocale(
        engine: TextToSpeech,
        language: AssistantVoiceLanguage
    ): LocaleResult {
        val wanted = Locale.forLanguageTag(language.tag)
        if (isExactCountryVoice(engine.setLanguage(wanted))) {
            return LocaleResult.EXACT
        }
        val fallback = Locale(wanted.language)
        return if (engine.setLanguage(fallback) >=
            TextToSpeech.LANG_AVAILABLE
        ) {
            LocaleResult.GENERIC
        } else {
            LocaleResult.UNAVAILABLE
        }
    }

    private fun speakNext() {
        val engine = tts ?: return
        if (nextIndex >= sentences.size) {
            isSpeaking = false
            isPaused = false
            onStateChanged()
            return
        }
        isSpeaking = true
        isPaused = false
        onStateChanged()
        val result = engine.speak(
            sentences[nextIndex],
            TextToSpeech.QUEUE_FLUSH,
            null,
            currentUtteranceId()
        )
        if (result == TextToSpeech.ERROR) {
            generation++
            isSpeaking = false
            isPaused = false
            unavailable = true
            onStateChanged()
        }
    }

    fun pause() {
        if (!isSpeaking) return
        // Invalidate the in-flight utterance first: its late
        // onDone/onError (from stop()) is then stale by id.
        generation++
        isPaused = true
        isSpeaking = false
        tts?.stop()
        onStateChanged()
    }

    fun resume() {
        if (!isPaused) return
        val engine = tts ?: return
        // Fresh generation/id for the resumed sentence, distinct
        // from the paused utterance's id.
        generation++
        when (applyLocale(engine, language)) {
            LocaleResult.EXACT -> localeFallback = false
            LocaleResult.GENERIC -> localeFallback = true
            LocaleResult.UNAVAILABLE -> {
                isPaused = false
                isSpeaking = false
                unavailable = true
                onStateChanged()
                return
            }
        }
        unavailable = false
        engine.setSpeechRate(rate)
        speakNext()
    }

    fun stop() {
        generation++
        isSpeaking = false
        isPaused = false
        nextIndex = sentences.size
        tts?.stop()
        onStateChanged()
    }

    fun shutdown() {
        generation++
        isSpeaking = false
        isPaused = false
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}

/**
 * True only for an exact country voice. LANG_AVAILABLE (0) is a
 * different country variant of the language — not Egyptian ar-EG.
 */
internal fun isExactCountryVoice(setLanguageResult: Int): Boolean =
    setLanguageResult >= TextToSpeech.LANG_COUNTRY_AVAILABLE

/** Strip citation markers/Markdown and chunk into speakable sentences. */
internal fun splitForSpeech(text: String): List<String> {
    val cleaned = cleanModelMarkdown(text)
        .replace(
            Regex("\\[(صفحة|p\\.)\\s*[0-9٠-٩۰-۹]+]"), " "
        )
        .replace("•", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    if (cleaned.isEmpty()) return emptyList()
    return cleaned.split(Regex("(?<=[.!؟?؛])\\s+"))
        .map { it.trim() }
        .filter { it.length >= 2 }
        .flatMap { sentence ->
            if (sentence.length <= 350) {
                listOf(sentence)
            } else {
                sentence.chunked(350)
            }
        }
}
