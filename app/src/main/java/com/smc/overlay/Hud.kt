package com.smc.overlay

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Path
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** วงแหวนแฮกเกอร์ 12 ชั้น พื้นใส มีโค้ดลอยเฉพาะในวง */
class HudView(ctx: Context) : View(ctx) {
    var online = false
    var title = "STANDBY"
    var sub = ""

    private var last = SystemClock.uptimeMillis()
    private var t = 0f          // เวลาของแอนิเมชัน เดินเร็วขึ้นตอนสแกน
    private var clock = 0f
    private fun d(v: Float) = v * resources.displayMetrics.density

    private val G = 0xFF3DFFA0.toInt()
    private val C = 0xFF00E5FF.toInt()
    private val V = 0xFF7C5CFF.toInt()

    /** k = รัศมีในแบบ (72..149), sec = วินาทีต่อรอบ (ติดลบ = หมุนกลับ), dash หน่วยเดียวกับ k */
    private class Ring(val k: Float, val w: Float, val color: Int, val sec: Float, val dash: FloatArray)
    private val rings = listOf(
        Ring(149f, 1f, V, -25f, floatArrayOf(200f, 30f, 4f, 30f)),
        Ring(145f, 7f, G, 40f, floatArrayOf(1f, 8f)),
        Ring(138f, 4f, V, 11f, floatArrayOf(60f, 229f)),
        Ring(132f, 2f, C, -14f, floatArrayOf(120f, 40f, 12f, 40f, 60f, 60f)),
        Ring(119f, 9f, G, 9f, floatArrayOf(3f, 3f, 3f, 3f, 3f, 60f)),
        Ring(111f, 5f, C, -18f, floatArrayOf(2f, 10f)),
        Ring(104f, 3f, G, -6f, floatArrayOf(180f, 147f)),
        Ring(96f, 2f, V, 7f, floatArrayOf(40f, 20f, 8f, 20f)),
        Ring(78f, 3f, C, -5f, floatArrayOf(90f, 73f)),
        Ring(72f, 4f, G, 3f, floatArrayOf(2f, 5f))
    )
    private var paints = emptyList<Paint>()
    private var radii = FloatArray(0)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val code = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER }
    private val clip = Path()
    private val hex = Path()
    private var cx = 0f
    private var cy = 0f
    private var r = 0f
    private var bg: RadialGradient? = null
    private val words = arrayOf("0x7F3A", "1011", "SCAN()", "BOS", "FVG", "CHoCH", "0110", ">_ OK", "LQ++", "if(MSS)", "4E:A9", "SMC.run")
    private val colSec = floatArrayOf(9f, 13f, 11f, 14f, 10f, 12f)

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, w + d(56f).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cx = w / 2f
        cy = h / 2f
        r = Math.min(w.toFloat(), h - d(56f)) / 2f - d(6f)
        // วงในสุดต้องอยู่นอกปุ่มกลาง (รัศมีปุ่ม 82dp)
        val inner = d(90f)
        radii = FloatArray(rings.size) { inner + (rings[it].k - 72f) / 77f * (r - inner) }
        paints = rings.mapIndexed { i, g ->
            val scale = radii[i] / g.k
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = g.color
                strokeWidth = g.w * r / 150f
                pathEffect = DashPathEffect(FloatArray(g.dash.size) { g.dash[it] * scale }, 0f)
                setShadowLayer(d(8f), 0f, 0f, g.color)
            }
        }
        clip.reset(); clip.addCircle(cx, cy, r, Path.Direction.CW)
        hex.reset()
        val hr = inner + (88f - 72f) / 77f * (r - inner)
        for (i in 0 until 6) {
            val a = Math.toRadians(i * 60.0 - 90.0)
            val x = cx + hr * Math.cos(a).toFloat(); val y = cy + hr * Math.sin(a).toFloat()
            if (i == 0) hex.moveTo(x, y) else hex.lineTo(x, y)
        }
        hex.close()
        bg = RadialGradient(cx, cy, Math.max(1f, r), 0x660B3A2A, 0x3302100C, Shader.TileMode.CLAMP)
    }

    private fun spin(c: Canvas, sec: Float, draw: () -> Unit) {
        c.save()
        c.rotate((t / sec * 360f) % 360f, cx, cy)
        draw()
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = Math.min(0.05f, (now - last) / 1000f)
        last = now
        clock += dt
        t += dt * (if (online) 4.5f else 1f)

        // พื้นจางในวง + โค้ดลอยขึ้น (ตัดขอบให้อยู่ในวงเท่านั้น)
        fill.shader = bg
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        c.save()
        c.clipPath(clip)
        code.textSize = d(11f)
        code.color = (G and 0x00FFFFFF) or 0x55000000
        val lh = d(28f)
        val span = r * 2f + lh * 9f
        for (i in colSec.indices) {
            val x = cx - r + r * 2f * (i + 0.5f) / colSec.size
            val top = cy + r - ((clock / colSec[i] + i * 0.37f) % 1f) * span
            for (k in 0 until 9) c.drawText(words[(i * 5 + k * 7) % words.size], x, top + k * lh, code)
        }
        c.restore()

        // แสงเรืองรอบปุ่มกลาง
        val pulse = (Math.sin(clock * 2.5) * 0.5 + 0.5).toFloat()
        val edge = if (online) 0xFFFF3D6E.toInt() else G
        line.strokeWidth = d(3f)
        line.color = edge
        line.setShadowLayer(d(14f) + d(10f) * pulse, 0f, 0f, edge)
        c.drawCircle(cx, cy, d(83f), line)
        c.drawCircle(cx, cy, d(83f), line)
        line.clearShadowLayer()

        // เส้นประจำแต่ละชั้น
        line.strokeWidth = d(0.7f)
        line.color = 0x597FFFD4
        for (rr in radii) c.drawCircle(cx, cy, rr, line)

        for (i in rings.indices) spin(c, rings[i].sec) { c.drawCircle(cx, cy, radii[i], paints[i]) }

        // หกเหลี่ยม + ลำแสงกวาด
        line.strokeWidth = d(1f); line.color = (C and 0x00FFFFFF) or 0x99000000.toInt()
        spin(c, 20f) { c.drawPath(hex, line) }
        val sr = radii[6]
        fill.color = 0x333DFFA0
        spin(c, 4f) { c.drawArc(cx - sr, cy - sr, cx + sr, cy + sr, -90f, 45f, true, fill) }

        code.textSize = d(12f); code.color = G
        code.alpha = 150 + (105 * Math.abs(Math.sin(clock * 2.0))).toInt()
        code.setShadowLayer(d(8f), 0f, 0f, G)
        c.drawText(if (online) "> SCANNING CHART..._" else "> SYSTEM READY_", cx, d(16f), code)
        code.clearShadowLayer()

        postInvalidateOnAnimation()
    }
}

/**
 * ป๊อปอัปสแกนสไตล์ iOS + เทอร์มินัลแฮกเกอร์ (เป็นเอฟเฟกต์ภาพ)
 * แสดงบรรทัดที่ส่งเข้ามา พิมพ์ทีละตัว จบแล้วเรียก onDone()
 */
class ScanDialog(
    private val ctx: Context,
    private val script: List<String>,
    private val onDone: () -> Unit,
    private val onCancel: () -> Unit
) {
    private val h = Handler(Looper.getMainLooper())
    private var dlg: Dialog? = null
    private var cancelled = false
    private var li = 0
    private var ci = 0
    private var doneChars = 0
    private var totalChars = 1
    private val done = ArrayList<String>()
    private var term: TextView? = null
    private var fillBar: View? = null
    private var title: TextView? = null
    private var barW = 0
    private val GREEN = 0xFF4ADE80.toInt()
    private val TEAL = 0xFF00E5FF.toInt()
    private val GRAY = 0xFFB6C2D0.toInt()

    private fun d(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    private fun mono(t: String, size: Float, color: Int, bold: Boolean): TextView = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color)
        typeface = if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
    }

    fun show() {
        totalChars = Math.max(1, script.sumOf { it.length })
        val dialog = Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(false)

        val screenW = ctx.resources.displayMetrics.widthPixels
        val cardW = (screenW * 0.88f).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xF51C2028.toInt()); cornerRadius = d(22).toFloat(); setStroke(d(1), 0x22FFFFFF)
            }
            clipToOutline = true
        }
        title = TextView(ctx).apply {
            text = "กำลังเริ่มสแกน"; textSize = 17f; setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(d(16), d(18), d(16), d(12))
        }
        root.addView(title, LinearLayout.LayoutParams(-1, -2))

        term = mono("", 12f, GRAY, false).apply {
            setPadding(d(12), d(10), d(12), d(10))
            minHeight = d(214)
            setLineSpacing(0f, 1.15f)
            background = GradientDrawable().apply { setColor(0xFF020C08.toInt()); cornerRadius = d(12).toFloat() }
        }
        root.addView(term, LinearLayout.LayoutParams(-1, -2).apply { setMargins(d(14), 0, d(14), 0) })

        barW = cardW - d(28)
        val track = FrameLayout(ctx).apply { setBackgroundColor(0x22FFFFFF) }
        fillBar = View(ctx).apply { setBackgroundColor(0xFF3DFFA0.toInt()) }
        track.addView(fillBar, FrameLayout.LayoutParams(0, -1))
        root.addView(track, LinearLayout.LayoutParams(-1, d(4)).apply { setMargins(d(14), d(14), d(14), d(14)) })

        root.addView(View(ctx).apply { setBackgroundColor(0x22FFFFFF) }, LinearLayout.LayoutParams(-1, d(1)))
        val cancel = TextView(ctx).apply {
            text = "ยกเลิก"; textSize = 17f; setTextColor(0xFFFF6B8A.toInt()); gravity = Gravity.CENTER
            setPadding(0, d(13), 0, d(13))
            setOnClickListener { cancelNow() }
        }
        root.addView(cancel, LinearLayout.LayoutParams(-1, -2))

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.72f)
            setLayout(cardW, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        dlg = dialog
        dialog.show()

        root.scaleX = 0.88f; root.scaleY = 0.88f; root.alpha = 0f
        root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260)
            .setInterpolator(OvershootInterpolator(1.1f)).start()
        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)

        render(null)
        h.postDelayed(step, 260)
    }

    private val step = object : Runnable {
        override fun run() {
            if (cancelled) return
            if (li >= script.size) { finish(); return }
            val line = script[li]
            ci = Math.min(line.length, ci + 2)
            if (ci >= line.length) {
                done.add(line); doneChars += line.length; li++; ci = 0
                render(null)
                h.postDelayed(this, 110)
            } else {
                render(line.substring(0, ci))
                h.postDelayed(this, 14)
            }
        }
    }

    private fun colorFor(s: String): Int = when {
        s.startsWith("[ OK ]") -> GREEN
        s.startsWith("\$") -> TEAL
        else -> GRAY
    }

    private fun append(sb: SpannableStringBuilder, s: String, color: Int) {
        val st = sb.length
        sb.append(s)
        sb.setSpan(ForegroundColorSpan(color), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun render(partial: String?) {
        val sb = SpannableStringBuilder()
        for (s in done) append(sb, s + "\n", colorFor(s))
        if (partial != null) append(sb, partial, colorFor(partial))
        append(sb, if ((SystemClock.uptimeMillis() / 300L) % 2L == 0L) "█" else " ", TEAL)
        term?.text = sb
        val frac = (doneChars + (partial?.length ?: 0)).toFloat() / totalChars
        setProgress(frac)
    }

    private fun setProgress(frac: Float) {
        val f = frac.coerceIn(0f, 1f)
        val fb = fillBar
        if (fb != null) {
            val lp = fb.layoutParams
            lp.width = (barW * f).toInt()
            fb.layoutParams = lp
        }
    }

    private fun finish() {
        setProgress(1f)
        title?.text = "ACCESS GRANTED"
        title?.setTextColor(GREEN)
        term?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        h.postDelayed({
            if (!cancelled) {
                try { dlg?.dismiss() } catch (e: Throwable) { }
                onDone()
            }
        }, 520)
    }

    private fun cancelNow() {
        cancelled = true
        h.removeCallbacksAndMessages(null)
        try { dlg?.dismiss() } catch (e: Throwable) { }
        onCancel()
    }

    /** เรียกตอน Activity ถูกทำลาย เพื่อไม่ให้หน้าต่างค้าง */
    fun cancelQuiet() {
        cancelled = true
        h.removeCallbacksAndMessages(null)
        try { dlg?.dismiss() } catch (e: Throwable) { }
    }
}
