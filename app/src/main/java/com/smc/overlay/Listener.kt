package com.smc.overlay

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** ฟังคำสั่งแบบไม่มีหน้าต่างไมค์ เรียกจากเธรดหลักเท่านั้น */
object Listener {
    private val main = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null

    fun start(s: Service) {
        if (rec != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(s)) { Voice.say(s, "เครื่องนี้ไม่มีระบบฟังเสียงค่ะ"); return }
        Voice.listening = true
        Voice.say(s, "คะ")
        val r = SpeechRecognizer.createSpeechRecognizer(s)
        rec = r
        val timeout = Runnable { if (rec === r) { close() } }
        var retried = false
        var ask: Intent? = null
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) {
                if (rec !== r) return
                main.removeCallbacks(timeout)
                val q = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                close()
                if (q != null) Chat.handle(s.applicationContext, q) { a -> main.post { act(s, a) } }
            }
            override fun onError(error: Int) {
                if (rec !== r) return
                main.removeCallbacks(timeout)
                val i = ask
                if (!retried && i != null && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    retried = true
                    main.postDelayed({ if (rec === r) { r.startListening(i); main.postDelayed(timeout, 12000) } }, 300)
                } else close()
            }
            override fun onReadyForSpeech(p: Bundle?) {}
            // เริ่มพูดแล้ว ไม่ตัดกลางประโยค (กันค้างไว้ที่ 30 วินาที)
            override fun onBeginningOfSpeech() { main.removeCallbacks(timeout); main.postDelayed(timeout, 30000) }
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        // รอให้น้องพูด "คะ" จบก่อน จะได้ไม่ได้ยินเสียงตัวเอง
        main.postDelayed({
            if (rec === r) {
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                    // เงียบ 2 วินาทีจึงถือว่าพูดจบ (บางเครื่องอาจไม่ทำตาม)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                ask = i
                r.startListening(i)
                main.postDelayed(timeout, 12000)
            }
        }, 900)
    }

    fun close() {
        rec?.destroy()
        rec = null
        Voice.listening = false
    }

    private fun act(s: Service, a: Reply) {
        Voice.say(s, a.text, a.pose)
        val tab = when (a.cmd) { "signal" -> 1; "journal" -> 2; "settings" -> 3; else -> -1 }
        if (tab >= 0) s.startActivity(Intent(s, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("tab", tab))
        else if (a.cmd == "stop") { s.stopService(Intent(s, CaptureService::class.java)); Live.clear() }
        else if (a.cmd == "start" && !CaptureService.active) {
            Voice.say(s, "กดสแกนให้แล้วค่ะ ช่วยกดอนุญาตบนจอด้วยนะคะ")
            s.startActivity(Intent(s, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("scan", true))
        }
        else CaptureService.voice(a.cmd)
    }
}
