package com.smc.overlay

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import java.util.Locale

/** เสียงพูดของเลขา และท่าที่กำลังเล่น */
object Voice {
    const val IDLE = 0; const val TALK = 1; const val SCAN = 2; const val CHEER = 3
    var act = IDLE; private set
    var text = ""; private set
    var start = 0L; private set
    var until = 0L; private set
    @Volatile var listening = false
    /** กำลังพูดหรือฟังอยู่ (ระหว่างนี้หยุดอ่านจอ กันตัวน้องถูกอ่านเป็นแท่งเทียน) */
    fun busy() = listening || SystemClock.uptimeMillis() < until
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private val main = Handler(Looper.getMainLooper())

    fun enabled(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("voice_on", true)

    fun toggle(ctx: Context): Boolean {
        val on = !enabled(ctx)
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean("voice_on", on).apply()
        if (!on) tts?.stop()
        return on
    }

    private val watch = object : Runnable {
        override fun run() {
            if (tts?.isSpeaking == true) {
                until = maxOf(until, SystemClock.uptimeMillis() + 800)
                main.postDelayed(this, 200)
            }
        }
    }

    fun say(ctx: Context, msg: String, pose: Int = TALK) {
        val app = ctx.applicationContext
        main.post {
            act = pose; text = msg
            start = SystemClock.uptimeMillis()
            until = start + maxOf(3200L, msg.length * 90L)
            if (!enabled(app)) return@post
            main.removeCallbacks(watch)
            main.postDelayed(watch, 600)
            val t = tts
            if (t != null && ready) {
                t.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "mt5z")
            } else {
                pending = msg
                if (t == null) tts = TextToSpeech(app) { status ->
                    if (status == TextToSpeech.SUCCESS) main.post {
                        tts?.language = Locale("th", "TH")
                        tts?.setPitch(1.4f)
                        tts?.setSpeechRate(1.05f)
                        ready = true
                        pending?.let { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "mt5z") }
                        pending = null
                    } else {
                        tts = null
                    }
                }
            }
        }
    }
}

class Reply(val text: String, val cmd: String = "", val pose: Int = Voice.TALK)

/** สมองของเลขา ตอบเฉพาะเรื่องการใช้แอป */
object Brain {
    private fun has(q: String, vararg words: String) = words.any { q.contains(it, ignoreCase = true) }

    fun reply(q: String): Reply = when {
        has(q, "โค้ด", "พัฒนา", "ซอร์ส", "เซิร์ฟเวอร์", "ฐานข้อมูล", "supabase", "github", "รหัสแอดมิน", "แก้แอป", "ใครสร้าง") ->
            Reply("เรื่องเบื้องหลังการพัฒนา หนูบอกไม่ได้นะคะ ถามเรื่องการใช้งานได้เลยค่ะ", "secret")
        has(q, "ข่าว") -> Reply(News.spoken())
        has(q, "วางแผน") -> Reply("กำลังวางแผนให้นะคะ", "plan")
        has(q, "ซ่อนเส้น", "ปิดเส้น") -> Reply("ซ่อนเส้นให้แล้วค่ะ", "hide")
        has(q, "แสดงเส้น", "เปิดเส้น") -> Reply("แสดงเส้นให้แล้วค่ะ", "show")
        has(q, "ซ่อนโซน", "ปิดโซน") -> Reply("ซ่อนโซนให้แล้วค่ะ", "zones_off")
        has(q, "แสดงโซน", "เปิดโซน") -> Reply("แสดงโซนให้แล้วค่ะ", "zones_on")
        has(q, "หยุด", "ปิดสแกน") -> Reply("หยุดสแกนให้แล้วค่ะ", "stop")
        has(q, "ใช้ยังไง", "เริ่มใช้", "สอน", "ตั้งค่าครั้งแรก") ->
            Reply("แคปหน้าจอ MT5 เต็มจอ เลือกภาพในแอป ดูเครื่องหมายถูกในแท็บตั้งค่า แล้วกดเริ่มสแกนค่ะ")
        has(q, "มีสัญญาณ", "มีซิก", "แผน") -> signal()
        has(q, "เริ่มสแกน", "สแกน") -> Reply("รับทราบค่ะ กำลังเริ่มสแกนให้นะคะ", "start", Voice.SCAN)
        has(q, "สัญญาณ") -> Reply("เปิดแท็บสัญญาณให้แล้วค่ะ", "signal")
        has(q, "สมุด", "บันทึก") -> Reply("เปิดสมุดเทรดให้แล้วค่ะ", "journal")
        has(q, "ตั้งค่า", "สี") -> Reply("เปิดหน้าตั้งค่าให้แล้วค่ะ", "settings")
        has(q, "idm", "กวาด") -> Reply("ถ้าแผนขึ้นว่ารอกวาด ให้รอก่อน อย่าไล่ราคานะคะ")
        has(q, "อัปเดต", "อัพเดต") -> Reply("ถ้ามีรุ่นใหม่ แอปจะแจ้งให้เองค่ะ")
        has(q, "สวัสดี", "หวัดดี") -> Reply("สวัสดีค่ะ วันนี้ให้หนูช่วยอะไรดีคะ")
        else -> Reply("", "ai")
    }

    private fun signal(): Reply {
        if (!CaptureService.active) return Reply("ตอนนี้ยังไม่ได้สแกนค่ะ พูดว่าเริ่มสแกนได้เลยนะคะ")
        val p = Live.plan ?: return Reply("ยังไม่มีจุดเข้าค่ะ รอก่อนนะคะ")
        val side = if (p.dir > 0) "บาย" else "เซล"
        return Reply("มีแผน " + side + " ที่ราคา " + p.entry + " เกรด " + p.grade + " อย่าลืมตั้งสต็อปลอสนะคะ", "", Voice.CHEER)
    }
}

/** ตัวละครเลขาเต็มตัว พร้อมเอฟเฟกต์ */
class AssistantView(ctx: Context) : View(ctx) {
    var online = false
    var title = ""
    var sub = ""

    companion object {
        private var cache: List<Bitmap>? = null
    }
    private val sheets = cache ?: intArrayOf(R.drawable.ai_sit, R.drawable.ai_sit_talk, R.drawable.ai_scan, R.drawable.ai_cheer,
        R.drawable.ai_idle, R.drawable.ai_talk).map {
        BitmapFactory.decodeResource(resources, it, BitmapFactory.Options().apply { inScaled = false })
    }.also { cache = it }
    private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 30f; typeface = Fonts.bold(ctx) }
    private val src = Rect()
    private val dst = RectF(78f, 72f, 562f, 820f)
    private val oval = RectF()
    private val dashes = DashPathEffect(floatArrayOf(40f, 18f), 0f)
    private var bubble: StaticLayout? = null
    private var bubbleText = ""

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val t = now / 1000f
        val talking = now < Voice.until
        val pose = if (talking) Voice.act else if (online) Voice.SCAN else Voice.IDLE
        val col = when (pose) { Voice.CHEER -> 0xFFFFD84A.toInt(); Voice.SCAN -> 0xFF00E5FF.toInt(); else -> 0xFF3DFFA0.toInt() }

        val s = height / 840f
        c.save()
        c.translate((width - 640f * s) / 2f, 0f)
        c.scale(s, s)

        fill.shader = RadialGradient(320f, 460f, 320f, (col and 0x00FFFFFF) or 0x40000000, col and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 640f, 840f, fill)
        fill.shader = null

        // วงพลังใต้เท้า
        line.color = col
        line.pathEffect = dashes
        line.setShadowLayer(20f, 0f, 0f, col)
        oval.set(110f, 748f, 530f, 832f)
        c.save(); c.drawArc(oval, (t * 40f) % 360f, 300f, false, line); c.restore()
        line.color = 0xFF7C5CFF.toInt()
        oval.set(160f, 758f, 480f, 822f)
        c.drawArc(oval, -(t * 60f) % 360f, 300f, false, line)
        line.pathEffect = null
        line.clearShadowLayer()

        // อนุภาคลอยขึ้น
        val boost = if (pose == Voice.IDLE) 1f else 2.5f
        fill.color = col
        for (i in 0 until 36) {
            val x = 120f + (i * 97 % 400)
            val y = 820f - ((i * 173 % 800 + t * (30 + i * 29 % 60) * boost) % 820f)
            fill.alpha = (y / 900f * 255).toInt().coerceIn(0, 255)
            val w = 2f + i % 4
            c.drawRect(x, y, x + w, y + w * 3, fill)
        }
        fill.alpha = 255

        // ตัวละคร
        val fps = if (pose == Voice.SCAN) 10 else 6
        val n = ((if (talking) now - Voice.start else now) * fps / 1000).toInt()
        val f = if (pose == Voice.CHEER) minOf(n, 15) else n % 16
        src.set(f * 220, 0, f * 220 + 220, 340)
        // สลับนั่งกับยืนทุก 20 วินาที
        val stand = now / 20_000L % 2L == 1L
        val sheet = if (stand && pose == Voice.IDLE) 4 else if (stand && pose == Voice.TALK) 5 else pose
        c.drawBitmap(sheets[sheet], src, dst, bmp)

        if (pose == Voice.SCAN) {
            panel(c, 8f, 260f, t, 0)
            panel(c, 502f, 210f, t, 1)
            val y = 80f + (t * 420f) % 700f
            fill.color = 0x6600E5FF
            c.drawRect(100f, y, 540f, y + 4f, fill)
        }
        if (pose == Voice.CHEER) for (i in 0 until 24) {
            val a = i / 24.0 * 6.283
            val r = 120f + ((t * 300f + i * 47) % 220f)
            val x = 320f + (Math.cos(a) * r).toFloat()
            val y = 360f + (Math.sin(a) * r).toFloat()
            fill.color = if (i % 2 == 0) 0xFF3DFFA0.toInt() else 0xFFFFD84A.toInt()
            c.drawRect(x, y, x + 8f, y + 8f, fill)
        }

        // กล่องคำพูด
        if (talking && Voice.text.isNotEmpty()) {
            if (bubbleText != Voice.text) {
                bubbleText = Voice.text
                bubble = StaticLayout.Builder.obtain(bubbleText, 0, bubbleText.length, txt, 560)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            }
            val b = bubble
            if (b != null) {
                val top = 834f - b.height - 16f
                fill.color = 0xE602100C.toInt()
                c.drawRoundRect(28f, top - 8f, 612f, 836f, 24f, 24f, fill)
                c.save(); c.translate(40f, top); b.draw(c); c.restore()
            }
        }
        c.restore()
        postInvalidateDelayed(33L)
    }

    private fun panel(c: Canvas, x: Float, y0: Float, t: Float, i: Int) {
        val y = y0 + Math.sin(t * 2.0 + i).toFloat() * 8f
        fill.color = 0x2200E5FF
        c.drawRect(x, y, x + 130f, y + 96f, fill)
        line.color = 0xFF00E5FF.toInt()
        c.drawRect(x, y, x + 130f, y + 96f, line)
        fill.color = 0xFF3DFFA0.toInt()
        for (k in 0 until 5) c.drawRect(x + 10f, y + 12f + k * 16f, x + 40f + ((t * 90f + k * 37 + i * 50) % 80f), y + 17f + k * 16f, fill)
    }
}
