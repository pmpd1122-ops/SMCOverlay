package com.smc.overlay

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** หน้าโปร่งใสสำหรับกดไมค์คุยกับน้องจากหน้า MT5 */
class VoiceActivity : ComponentActivity() {
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        Voice.listening = false
        val q = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (q != null) handle(q)
        finish()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        News.refresh(getSharedPreferences("cfg", Context.MODE_PRIVATE))
        if (s != null) return
        try {
            Voice.listening = true
            speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "พูดได้เลยค่ะ"))
        } catch (e: Throwable) {
            Voice.listening = false
            Toast.makeText(this, "เครื่องนี้ไม่มีระบบฟังเสียง", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onDestroy() {
        if (isFinishing) Voice.listening = false
        super.onDestroy()
    }

    private fun handle(q: String) {
        val app = applicationContext
        Chat.handle(app, q) { a -> doReply(a) }
    }

    private fun doReply(a: Reply) {
        Voice.say(this, a.text, a.pose)
        val tab = when (a.cmd) { "signal" -> 1; "journal" -> 2; "settings" -> 3; else -> -1 }
        if (tab >= 0) startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("tab", tab))
        else if (a.cmd == "stop") {
            stopService(Intent(this, CaptureService::class.java))
            Live.clear()
        } else CaptureService.voice(a.cmd)
    }
}
