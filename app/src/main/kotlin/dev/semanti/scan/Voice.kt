package dev.semanti.scan

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * 말하기와 듣기. 손에 기름이 묻었거나 차 밑에 있을 때 쓰라고 만들었어요. 기기에 든 음성 기능만 써요.
 * 듣기는 되면 기기 안에서만 알아듣는 것을 먼저 쓰고, 안 되면 말소리가 밖으로 나가도 되는지 처음에 한 번 물어봐요. 녹음한 소리는 앱이 저장하지 않아요.
 */
object Voice {
    data class State(val listening: Boolean = false, /** 지금까지 알아들은 말 */ val partial: String = "", /** 소리 크기 0~1 */ val level: Float = 0f, val error: String? = null, val speaking: Boolean = false, /** 말소리를 기기 밖의 음성 서비스로 보내도 되는지 물어봐야 해요 */ val askOut: Boolean = false)
    val state = MutableStateFlow(State())
    private val main = Handler(Looper.getMainLooper())

    // ── 말하기 ──
    private var tts: TextToSpeech? = null; @Volatile private var ready: Boolean? = null; private var waiting: String? = null; private var soft = false
    /** 글을 소리로. 기기에 한국어 목소리가 없으면 화면에 알려 줘요 */
    fun say(text: String, flush: Boolean = true) { main.post { make(); when (ready) { true -> speak(text, flush); false -> none(); null -> { waiting = text; soft = false } } } }
    /** 재는 동안의 짧은 안내. 한국어 목소리가 없는 기기에서는 신호음을 내서 화면을 보게 해요 */
    fun tell(text: String) { main.post { make(); when (ready) { true -> speak(text, true); false -> beep(); null -> { waiting = text; soft = true } } } }
    /** 말할 준비를 미리 해요. 처음에는 1~2초 걸려서, 그때 가서 하면 첫 안내가 늦게 나와요 */
    fun warm() { main.post { make() } }
    private fun make() { if (tts != null) return
        tts = runCatching { TextToSpeech(AppGraph.app) { s -> main.post {
            val ok = s == TextToSpeech.SUCCESS && (runCatching { tts?.setLanguage(Locale.KOREAN) }.getOrNull() ?: -2) >= TextToSpeech.LANG_AVAILABLE; ready = ok
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) { state.update { it.copy(speaking = true) } }
                override fun onDone(id: String?) { state.update { it.copy(speaking = false) } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { state.update { it.copy(speaking = false) } } })
            waiting?.let { w -> waiting = null; if (ok) speak(w, true) else if (soft) beep() else none() } } } }.getOrNull(); if (tts == null) ready = false }
    val noKorean: Boolean get() = ready == false
    /** 말로 알려 주기로 했는데 안 들리는 까닭. 들리면 null */
    fun muted(): String? = when {
        ready == false -> "한국어 목소리가 없어서 신호음만 내요"
        runCatching { AppGraph.app.getSystemService(android.media.AudioManager::class.java)?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) }.getOrNull() == 0 -> "음량이 0이라 말이 안 들려요"
        else -> null
    }
    private fun none() = state.update { it.copy(error = "이 기기에 한국어 목소리가 없어요. 설정의 '글자 읽어주기'에서 받을 수 있어요") }
    private fun beep() { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 80).let { t -> t.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 200); main.postDelayed({ t.release() }, 600) } } }
    private fun speak(text: String, flush: Boolean) { val t = clean(text)
        // 길면 문장마다 나눠 넣어요. 한 번에 넣을 수 있는 길이가 정해져 있어요
        var ok = true; t.split(Regex("(?<=[.!?。])\\s+")).filter { it.isNotBlank() }.forEachIndexed { i, s -> if (tts?.speak(s.take(3500), if (flush && i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "s$i") != TextToSpeech.SUCCESS) ok = false }
        // 말하는 앱이 업데이트되거나 메모리가 모자라 꺼지면 그 뒤로 조용해져요. 다시 켜서 한 번 더 말해요
        if (!ok && System.currentTimeMillis() - revived > 10_000) { revived = System.currentTimeMillis(); runCatching { tts?.shutdown() }; tts = null; ready = null; waiting = text; soft = true; make() } }
    private var revived = 0L
    fun hush() { main.post { tts?.stop(); waiting = null; state.update { it.copy(speaking = false) } } }
    /** 소리 내어 읽기 좋게: 기호를 말로, 코드는 한 글자씩 */
    fun clean(s: String): String = s.replace("**", "").replace(Regex("\\b([PCBU])([0-3])([0-9A-F])([0-9A-F])([0-9A-F])\\b")) { it.value.toList().joinToString(" ") }
        .replace("±", "플러스마이너스 ").replace("~", "에서 ").replace("℃", "도").replace("°C", "도").replace("%", " 퍼센트").replace("rpm", " 알피엠").replace("km/h", " 킬로미터").replace("kPa", " 킬로파스칼").replace("MPa", " 메가파스칼").replace("→", ", ").replace("·", ", ").replace("—", ", ")

    // ── 듣기 ──
    private var ear: SpeechRecognizer? = null; private var onText: ((String) -> Unit)? = null
    fun canListen(): Boolean = SpeechRecognizer.isRecognitionAvailable(AppGraph.app) || Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(AppGraph.app)
    fun listen(done: (String) -> Unit) { main.post {
        if (!canListen()) { state.value = State(error = "이 기기에는 말을 알아듣는 기능이 없어요. 글로 물어봐 주세요"); return@post }
        hush(); onText = done; val inside = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(AppGraph.app)
        if (inside) { state.value = State(listening = true); start(true) } else outside()
    } }
    /** 기기 안에서 못 알아들을 때: 허락을 받은 적이 있으면 보통 인식으로, 없으면 먼저 물어봐요 */
    private fun outside() { ear?.destroy(); ear = null; if (AppGraph.settings.voiceOut == "1") { state.value = State(listening = true); start(false) } else state.value = State(askOut = true) }
    fun allowOut() { main.post { AppGraph.settings.voiceOut = "1"; if (state.value.askOut) outside() } }
    private fun start(inside: Boolean) {
        ear?.destroy(); val r = if (inside && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(AppGraph.app) else SpeechRecognizer.createSpeechRecognizer(AppGraph.app); ear = r
        r.setRecognitionListener(object : RecognitionListener {
            fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            override fun onPartialResults(b: Bundle?) { best(b).takeIf { it.isNotBlank() }?.let { t -> state.update { it.copy(partial = t) } } }
            override fun onResults(b: Bundle?) { val t = best(b).ifBlank { state.value.partial }; val f = onText; close(); if (t.isBlank()) state.value = State(error = "못 들었어요. 다시 말해 주세요") else f?.invoke(t) }
            override fun onRmsChanged(v: Float) { state.update { it.copy(level = ((v + 2) / 12).coerceIn(0f, 1f)) } }
            override fun onError(e: Int) {
                // 기기 안 인식에 한국어가 아직 없으면 보통 인식으로 한 번 더 해 봐요
                if (inside && state.value.listening && (e == 12 || e == 13 || e == SpeechRecognizer.ERROR_CLIENT) && SpeechRecognizer.isRecognitionAvailable(AppGraph.app)) { outside(); return }
                val had = state.value.partial; val f = onText; close()
                if (had.isNotBlank()) { f?.invoke(had); return }
                state.value = State(error = when (e) { SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "못 들었어요. 다시 말해 주세요"; SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해요"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷이 없어서 말을 알아듣지 못했어요. 글로 물어봐 주세요"; SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "다른 앱이 마이크를 쓰고 있어요"; else -> "말을 알아듣지 못했어요($e). 글로 물어봐 주세요" })
            }
            override fun onReadyForSpeech(b: Bundle?) {} ; override fun onBeginningOfSpeech() {} ; override fun onEndOfSpeech() {} ; override fun onBufferReceived(b: ByteArray?) {} ; override fun onEvent(t: Int, b: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, AppGraph.app.packageName))
    }
    /** 말을 마쳤다고 알려요(지금까지 들은 것으로 답해요) */
    fun enough() { main.post { ear?.stopListening() } }
    fun cancel() { main.post { onText = null; close() } }
    private fun close() { ear?.destroy(); ear = null; onText = null; state.value = State() }
    fun clearError() { state.update { it.copy(error = null) } }
}
