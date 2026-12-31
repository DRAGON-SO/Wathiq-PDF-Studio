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

/** Saved voice language: fusha, Egyptian dialect, or English. */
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

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(language: AssistantVoiceLanguage, arabicUi: Boolean) {
        retriedGenericArabic = false
        startInternal(language, arabicUi)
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
        stop()
        val speech = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = speech
        speech.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) =
                onListeningChanged(true)

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = onListeningChanged(false)

            override fun onError(error: Int) {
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
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            if (arabicUi) {
                                "لم أفهم الكلام. قرّب الميكروفون وأعد المحاولة، أو اكتب السؤال."
                            } else {
                                "I could not understand that. Try again closer to the microphone, or type."
                            }
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                            if (language == AssistantVoiceLanguage.EGYPTIAN &&
                                !retriedGenericArabic
                            ) {
                                retriedGenericArabic = true
                                onNote(
                                    if (arabicUi) {
                                        "تنبيه: المصرية ar-EG غير متاحة في محرك جهازك، فأعيد الاستماع بالعربية العامة."
                                    } else {
                                        "Note: Egyptian ar-EG is unavailable in your device engine; listening again in general Arabic."
                                    }
                                )
                                startInternal(
                                    AssistantVoiceLanguage.FUSHA, arabicUi
                                )
                                return
                            }
                            if (arabicUi) {
                                "هذه اللغة/اللهجة غير متاحة في محرك جهازك. جرّب الفصحى أو نزّل حزمة اللغة من إعدادات التعرف على الكلام."
                            } else {
                                "This language/dialect is unavailable in your device engine. Try fusha or download the language pack."
                            }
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
        } catch (e: Exception) {
            onListeningChanged(false)
            onError(
                if (arabicUi) "تعذّر بدء التعرف على الكلام."
                else "Could not start speech recognition."
            )
        }
    }

    fun stop() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (e: Exception) {
            // Already gone.
        }
        recognizer = null
        onListeningChanged(false)
    }
}

/**
 * Text-to-speech with locale fallback reporting: ar-EG is requested
 * for Egyptian; if the engine lacks it, plain Arabic is used and
 * [localeFallback] tells the UI to disclose that. Pause stops at the
 * current sentence and resume continues from there.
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
                if (isPaused || !isSpeaking) return
                if (utteranceId != "wathiq-$generation-$nextIndex") return
                nextIndex++
                speakNext()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (isPaused) return
                isSpeaking = false
                isPaused = false
                onStateChanged()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (isPaused) return
                isSpeaking = false
                isPaused = false
                onStateChanged()
            }
        })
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
        if (engine.setLanguage(wanted) >= TextToSpeech.LANG_AVAILABLE) {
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
        engine.speak(
            sentences[nextIndex],
            TextToSpeech.QUEUE_FLUSH,
            null,
            "wathiq-$generation-$nextIndex"
        )
    }

    fun pause() {
        if (!isSpeaking) return
        isPaused = true
        isSpeaking = false
        tts?.stop()
        onStateChanged()
    }

    fun resume() {
        if (!isPaused) return
        val engine = tts ?: return
        applyLocale(engine, language)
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
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}

/** Strip citation markers/bullets and chunk into speakable sentences. */
internal fun splitForSpeech(text: String): List<String> {
    val cleaned = text
        .replace(Regex("\\[(صفحة|p\\.)\\s*\\d+]"), " ")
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
