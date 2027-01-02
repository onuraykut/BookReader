package com.kryptow.epub.reader.bookreader.ui.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

enum class TtsPlayState { IDLE, PLAYING, PAUSED }

/** Kullanıcıya sunulan ses seçeneği. */
data class TtsVoiceOption(
    val id: String,
    val isHighQuality: Boolean,
    val requiresNetwork: Boolean,
)

/**
 * Android TextToSpeech sarmalayıcısı.
 *
 * - Bölüm HTML içeriğini [TtsText] ile cümlelere böler.
 * - Sonraki cümleleri önceden kuyruğa alır; böylece cümle aralarında kesinti olmaz.
 * - Dil için cihazdaki en kaliteli çevrimdışı sesi seçer (kullanıcı başka ses seçmediyse).
 * - Bölüm bitince [onChapterComplete] çağrılır (ViewModel otomatik ilerleme yapabilir).
 *
 * Tüm public metotlar ana thread'den çağrılmalıdır; motor geri çağrıları da oraya taşınır.
 */
class TtsManager(private val context: Context) {

    private companion object {
        /** Çalan cümlenin ardından kuyrukta hazır bekletilecek cümle sayısı. */
        const val LOOKAHEAD = 3
        const val SILENCE_ID = "silence"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var pendingPlay = false

    private val _playState = MutableStateFlow(TtsPlayState.IDLE)
    val playState: StateFlow<TtsPlayState> = _playState.asStateFlow()

    private val _currentIndex = MutableStateFlow(0)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _totalSentences = MutableStateFlow(0)
    val totalSentences: StateFlow<Int> = _totalSentences.asStateFlow()

    /** Seçili dil için cihazda kullanılabilir sesler. */
    private val _voices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val voices: StateFlow<List<TtsVoiceOption>> = _voices.asStateFlow()

    private var sentences: List<TtsSentence> = emptyList()
    private var speed: Float = 1.0f
    private var locale: Locale = Locale.getDefault()
    private var preferredVoiceId: String? = null
    /** Bir cümle okunamadıysa true: internete çıkabilen seslerden kaçınılır. */
    private var avoidNetwork = false
    private var lastFailedIndex = -1

    /**
     * İstenen dil, tam ses listesiyle uygulanabildi mi? Motor yeni açıldığında liste eksik
     * gelebildiği için false kalır; oynatma sırasında yeniden denenir.
     */
    private var isVoiceApplied = false

    /** Kuyruk her sıfırlandığında artar; eski kuyruğun geç gelen geri çağrıları elenir. */
    private var generation = 0
    private var nextToQueue = 0

    /** Bölüm sona erince ana thread'de çağrılır. */
    var onChapterComplete: (() -> Unit)? = null

    /** Kopan bağlantı için yeniden bağlanma denendi; bir cümle okununca sıfırlanır. */
    private var hasReconnected = false

    init {
        connect()
    }

    private fun connect() {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            handler.post {
                if (status == TextToSpeech.SUCCESS && engine != null && engine === tts) onEngineReady()
            }
        }
        tts = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = dispatch(utteranceId, ::onSentenceStart)
            override fun onDone(utteranceId: String?) = dispatch(utteranceId, ::onSentenceDone)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = dispatch(utteranceId, ::onSentenceError)
            override fun onError(utteranceId: String?, errorCode: Int) =
                dispatch(utteranceId, ::onSentenceError)
        })
    }

    private fun onEngineReady() {
        isReady = true
        tts?.setSpeechRate(speed)
        applyVoice()
        if (pendingPlay) {
            pendingPlay = false
            speakFromCurrent()
        }
    }

    // ─── Motor geri çağrıları ────────────────────────────────────────────────

    /** "nesil:indeks" kimliğini çözer; yalnızca güncel kuyruğa ait olayları ana thread'e iletir. */
    private fun dispatch(utteranceId: String?, action: (Int) -> Unit) {
        val parts = utteranceId?.split(':') ?: return
        val eventGeneration = parts.getOrNull(0)?.toIntOrNull() ?: return
        val index = parts.getOrNull(1)?.toIntOrNull() ?: return
        handler.post {
            if (eventGeneration == generation && _playState.value == TtsPlayState.PLAYING) action(index)
        }
    }

    private fun onSentenceStart(index: Int) {
        _currentIndex.value = index
        hasReconnected = false
        if (!isVoiceApplied) {
            applyVoice()
            if (isVoiceApplied) {
                // Eksik listeyle başlamıştı: aynı cümleyi doğru sesle baştan oku
                speakFromCurrent()
                return
            }
        }
        fillQueue()
    }

    private fun onSentenceDone(index: Int) {
        if (index < sentences.lastIndex) return
        clearQueue()
        _playState.value = TtsPlayState.IDLE
        onChapterComplete?.invoke()
    }

    private fun onSentenceError(index: Int) {
        _currentIndex.value = index
        if (index != lastFailedIndex) {
            // İnternet kesilmiş ya da motor henüz hazır olmayabilir: ses listesini tazele,
            // aynı cümleyi cihazda çalışan bir sesle bir kez daha dene
            lastFailedIndex = index
            avoidNetwork = true
            applyVoice()
            speakFromCurrent()
        } else {
            clearQueue()
            _playState.value = TtsPlayState.IDLE
        }
    }

    // ─── İçerik ──────────────────────────────────────────────────────────────

    /**
     * Bölümü cümlelere ayırıp yükler. Ayıklama [Dispatchers.Default]'ta yapılır; büyük
     * bölümlerde ana thread'i bloklamaz.
     */
    suspend fun setContentAsync(html: String) {
        setSentences(withContext(Dispatchers.Default) { TtsText.extractSentences(html) })
    }

    private fun setSentences(list: List<TtsSentence>) {
        clearQueue()
        pendingPlay = false
        _playState.value = TtsPlayState.IDLE
        lastFailedIndex = -1
        sentences = list
        _totalSentences.value = list.size
        _currentIndex.value = 0
    }

    fun getSentence(index: Int): String = sentences.getOrNull(index)?.text.orEmpty()

    // ─── Oynatma kontrolleri ──────────────────────────────────────────────────

    fun play() {
        if (sentences.isEmpty()) return
        if (!isReady) { pendingPlay = true; return }
        lastFailedIndex = -1
        hasReconnected = false
        speakFromCurrent()
    }

    fun pause() {
        pendingPlay = false
        clearQueue()
        _playState.value = TtsPlayState.PAUSED
    }

    fun resume() {
        if (_playState.value == TtsPlayState.PAUSED) play()
    }

    fun stop() {
        pendingPlay = false
        clearQueue()
        _playState.value = TtsPlayState.IDLE
        _currentIndex.value = 0
    }

    fun next() = moveTo(_currentIndex.value + 1)

    fun prev() = moveTo(_currentIndex.value - 1)

    private fun moveTo(index: Int) {
        _currentIndex.value = index.coerceIn(0, sentences.lastIndex.coerceAtLeast(0))
        restartIfPlaying()
    }

    // ─── Ayarlar ─────────────────────────────────────────────────────────────

    fun setSpeed(newSpeed: Float) {
        speed = newSpeed
        tts?.setSpeechRate(newSpeed)
        restartIfPlaying()
    }

    /** @param voiceId [TtsVoiceOption.id]; `null` ise en iyi ses otomatik seçilir. */
    fun setVoice(newLocale: Locale, voiceId: String?) {
        locale = newLocale
        preferredVoiceId = voiceId
        avoidNetwork = false
        lastFailedIndex = -1
        if (!isReady) return
        applyVoice()
        restartIfPlaying()
    }

    private fun applyVoice() {
        val engine = tts ?: return
        val result = engine.setLanguage(locale)
        if (result == TextToSpeech.LANG_NOT_SUPPORTED || result == TextToSpeech.LANG_MISSING_DATA) {
            engine.setLanguage(Locale.getDefault())
            _voices.value = emptyList()
            isVoiceApplied = false
            return
        }

        // Bazı motorlar voice API'sinde null döner ya da istisna fırlatır
        val engineDefault = runCatching { engine.voice }.getOrNull()
        val available = runCatching { engine.voices }.getOrNull().orEmpty()
            .filterNotNull()
            .filter { it.locale.sameLanguageAs(locale) && !it.isMissingData() }
            .sortedWith(
                compareBy<Voice> { it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
        // "tr-TR-language" gibi takma adlar listedeki seslerden birinin kopyasıdır
        val speakers = available.filterNot { it.isLanguageAlias() }
        isVoiceApplied = speakers.isNotEmpty()
        _voices.value = speakers.map {
            TtsVoiceOption(
                id = it.name,
                isHighQuality = it.quality >= Voice.QUALITY_HIGH,
                requiresNetwork = it.isNetworkConnectionRequired,
            )
        }

        val preferred = available.firstOrNull { it.name == preferredVoiceId }
            ?.takeUnless { avoidNetwork && it.isNetworkConnectionRequired }
        // Takma ad, veri inmemişse sunucuya gidebilir; hata sonrası somut bir ses seç
        val best = (if (avoidNetwork && speakers.isNotEmpty()) speakers else available)
            .filterNot { it.isNetworkConnectionRequired }
            .maxWithOrNull(
                compareBy<Voice> { it.locale.country == engineDefault?.locale?.country }
                    .thenBy { it.quality }
                    // Eşitlikte kullanıcının sistem ayarlarında seçtiği ses kazansın
                    .thenBy { it.name == engineDefault?.name }
            )
        (preferred ?: best)?.let { engine.setVoice(it) }
    }

    private fun Voice.isMissingData(): Boolean =
        features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true

    private fun Voice.isLanguageAlias(): Boolean =
        features?.contains("legacySetLanguageVoice") == true

    /** Motorlar iki ya da üç harfli kod kullanabildiği için ISO3 üzerinden karşılaştırır. */
    private fun Locale.sameLanguageAs(other: Locale): Boolean =
        language == other.language ||
            runCatching { isO3Language == other.isO3Language }.getOrDefault(false)

    // ─── Kuyruk ──────────────────────────────────────────────────────────────

    private fun restartIfPlaying() {
        if (_playState.value == TtsPlayState.PLAYING) speakFromCurrent()
    }

    private fun clearQueue() {
        generation++
        tts?.stop()
    }

    private fun speakFromCurrent() {
        if (_currentIndex.value !in sentences.indices) return
        clearQueue()
        if (!isVoiceApplied) applyVoice()
        nextToQueue = _currentIndex.value
        _playState.value = TtsPlayState.PLAYING
        fillQueue()
    }

    private fun fillQueue() {
        val engine = tts ?: return
        val last = (_currentIndex.value + LOOKAHEAD).coerceAtMost(sentences.lastIndex)
        while (nextToQueue <= last) {
            val index = nextToQueue++
            val sentence = sentences[index]
            val result = engine.speak(sentence.text, TextToSpeech.QUEUE_ADD, null, "$generation:$index")
            if (result == TextToSpeech.ERROR) {
                clearQueue()
                _playState.value = TtsPlayState.IDLE
                reconnectAndPlay()
                return
            }
            if (sentence.pauseAfterMs > 0 && index < sentences.lastIndex) {
                engine.playSilentUtterance(sentence.pauseAfterMs, TextToSpeech.QUEUE_ADD, SILENCE_ID)
            }
        }
    }

    /** Motor güncellenir ya da sistemce kapatılırsa bağlantı ölür; yenisini kurup devam eder. */
    private fun reconnectAndPlay() {
        if (hasReconnected) return
        hasReconnected = true
        isReady = false
        isVoiceApplied = false
        pendingPlay = true
        tts?.shutdown()
        connect()
    }

    fun destroy() {
        clearQueue()
        handler.removeCallbacksAndMessages(null)
        onChapterComplete = null
        runCatching { tts?.shutdown() }
        tts = null
    }
}
