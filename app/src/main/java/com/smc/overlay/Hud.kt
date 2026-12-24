package com.smc.overlay

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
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
import android.widget.ProgressBar
import android.widget.TextView
import android.content.res.ColorStateList

/** เรดาร์ HUD หมุนได้ ใช้เป็นหน้าตาหลักของหน้าแรก */
class HudView(ctx: Context) : View(ctx) {
    var online = false
    var title = "STANDBY"
    var sub = ""

    private val t0 = SystemClock.uptimeMillis()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private fun d(v: Float) = v * resources.displayMetrics.density

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, (w * 0.95f).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = Math.min(w, h) / 2f - d(8f)
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val main = if (online) 0xFF00E5FF.toInt() else 0xFF7C5CFF.toInt()
        val glow = if (online) 0x3322D3B6 else 0x223B82F6
        val spd = if (online) 1f else 0.35f

        // แสงกลาง
        fill.shader = RadialGradient(cx, cy, r, glow, 0x00000000, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null

        // วงแหวน
        ring.strokeWidth = d(1f)
        ring.color = (main and 0x00FFFFFF) or 0x55000000
        c.drawCircle(cx, cy, r, ring)
        c.drawCircle(cx, cy, r * 0.80f, ring)
        c.drawCircle(cx, cy, r * 0.58f, ring)

        // เส้นกากบาทจาง
        ring.strokeWidth = d(0.8f)
        ring.color = 0x2222D3B6
        c.drawLine(cx - r, cy, cx + r, cy, ring)
        c.drawLine(cx, cy - r, cx, cy + r, ring)

        // ขีดสเกลหมุน
        ring.color = main
        ring.strokeWidth = d(1.2f)
        val rot = t * 22f * spd
        for (i in 0 until 90) {
            val a = Math.toRadians((i * 4f + rot).toDouble())
            val len = if (i % 5 == 0) d(11f) else d(5f)
            val ca = Math.cos(a).toFloat(); val sa = Math.sin(a).toFloat()
            c.drawLine(cx + (r - len) * ca, cy + (r - len) * sa, cx + r * ca, cy + r * sa, ring)
        }

        // ส่วนโค้งหมุน
        ring.strokeWidth = d(3f)
        val r2 = r * 0.80f
        val rc2 = RectF(cx - r2, cy - r2, cx + r2, cy + r2)
        c.drawArc(rc2, (t * 90f * spd) % 360f, 75f, false, ring)
        c.drawArc(rc2, (t * 90f * spd + 180f) % 360f, 28f, false, ring)
        val r3 = r * 0.58f
        val rc3 = RectF(cx - r3, cy - r3, cx + r3, cy + r3)
        ring.color = if (online) 0xFF7C5CFF.toInt() else 0xFF00E5FF.toInt()
        c.drawArc(rc3, (-t * 140f * spd) % 360f, 100f, false, ring)

        // ลำแสงกวาด (เฉพาะตอนทำงาน)
        if (online) {
            fill.color = 0x2622D3B6
            c.drawArc(rc2, (t * 120f) % 360f, 40f, true, fill)
        }

        postInvalidateOnAnimation()
    }
}

/** ตัวอักษรไหลลงแบบ Matrix เป็นพื้นหลัง */
class MatrixRainView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val glyphs = "01{}[]<>/\\#\$%&=+*ABCDEF".toCharArray()
    private var cols = 0
    private var ys = FloatArray(0)
    private var spd = FloatArray(0)
    private val rnd = java.util.Random(7)
    private var last = SystemClock.uptimeMillis()
    private var tick = 0
    private fun d(v: Float) = v * resources.displayMetrics.density

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val cw = d(13f)
        cols = Math.max(1, (w / cw).toInt())
        ys = FloatArray(cols) { rnd.nextFloat() * h }
        spd = FloatArray(cols) { d(40f) + rnd.nextFloat() * d(90f) }
    }

    override fun onDraw(c: Canvas) {
        if (cols == 0) return
        val now = SystemClock.uptimeMillis()
        val dt = Math.min(0.05f, (now - last) / 1000f)
        last = now
        tick++
        val cw = d(13f); val ch = d(14f)
        val h = height.toFloat()
        p.textSize = d(12f)
        for (i in 0 until cols) {
            ys[i] += spd[i] * dt
            if (ys[i] - ch * 10f > h) { ys[i] = 0f; spd[i] = d(40f) + rnd.nextFloat() * d(90f) }
            for (k in 0 until 10) {
                val y = ys[i] - k * ch
                if (y < 0f || y > h) continue
                val idx = (i * 31 + (y / ch).toInt() * 17 + tick / 7 + k) % glyphs.size
                p.color = if (k == 0) 0xFFB8FFF1.toInt()
                else ((255 - k * 24).coerceAtLeast(0) shl 24) or 0x0022D3B6
                c.drawText(glyphs, idx, 1, i * cw, y, p)
            }
        }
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
    private var pct: TextView? = null
    private var title: TextView? = null
    private var barW = 0
    private var ringView: ScanRing? = null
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
        barW = cardW - d(40)

        val root = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                setColor(0xF2030F0C.toInt()); cornerRadius = d(10).toFloat(); setStroke(d(1), 0xAA27FF9A.toInt())
            }
            clipToOutline = true
        }
        root.addView(MatrixRainView(ctx).apply { alpha = 0.22f }, FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(d(20), d(18), d(20), 0) }

        // วงเป้าเล็ง + เปอร์เซ็นต์
        ringView = ScanRing(ctx)
        col.addView(ringView, LinearLayout.LayoutParams(-1, d(190)))
        title = mono("SCANNING", 15f, GREEN, true).apply { letterSpacing = 0.35f; gravity = Gravity.CENTER }
        col.addView(title, LinearLayout.LayoutParams(-1, -2))
        col.addView(mono("MT5Z // SMC ENGINE", 11f, 0xFF6F8F88.toInt(), false).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, d(12)) })

        // เทอร์มินัล
        term = mono("", 12f, GRAY, false).apply {
            setPadding(d(12), d(10), d(12), d(10))
            minHeight = d(214)
            setLineSpacing(0f, 1.15f)
            background = GradientDrawable().apply {
                setColor(0xCC000000.toInt()); cornerRadius = d(4).toFloat(); setStroke(d(1), 0x6627FF9A)
            }
        }
        col.addView(term, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, d(14)) })

        // ปุ่มยกเลิกแบบ iOS
        val divider = View(ctx).apply { setBackgroundColor(0x33FFFFFF) }
        col.addView(divider, LinearLayout.LayoutParams(-1, d(1)).apply { setMargins(-d(20), 0, -d(20), 0) })
        val cancel = TextView(ctx).apply {
            text = "ยกเลิก"; textSize = 16f; setTextColor(0xFF7C5CFF.toInt()); gravity = Gravity.CENTER
            setPadding(0, d(13), 0, d(13))
            setOnClickListener { cancelNow() }
        }
        col.addView(cancel, LinearLayout.LayoutParams(-1, -2))

        root.addView(col, FrameLayout.LayoutParams(-1, -2))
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
        pct?.text = (f * 100).toInt().toString() + "%"
        ringView?.let { it.progress = f; it.invalidate() }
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

/** วงแหวนสแกนสไตล์แฮกเกอร์ หมุนตลอด แสดงความคืบหน้าและเปอร์เซ็นต์ */
class ScanRing(ctx: Context) : View(ctx) {
    var progress = 0f
    private val green = 0xFF27FF9A.toInt()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = SystemClock.uptimeMillis()

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = Math.min(width, height) / 2f * 0.94f
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        fun arc(k: Float, start: Float, sweep: Float, w: Float, color: Int) {
            p.style = Paint.Style.STROKE; p.strokeWidth = r * w; p.color = color
            c.drawArc(RectF(cx - r * k, cy - r * k, cx + r * k, cy + r * k), start, sweep, false, p)
        }
        for (i in 0 until 60) arc(1f, i * 6f + t * 20f, 1.5f, 0.06f, 0x8827FF9A.toInt())
        arc(0.84f, 0f, 360f, 0.09f, 0xFF123F34.toInt())
        arc(0.84f, -90f, 360f * progress, 0.09f, green)
        arc(0.68f, -t * 140f, 110f, 0.02f, 0xFF00E5FF.toInt())
        arc(0.68f, -t * 140f + 180f, 40f, 0.02f, 0xFF00E5FF.toInt())
        arc(0.54f, t * 90f, 60f, 0.015f, green)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); p.textSize = r * 0.34f
        c.drawText((progress * 100).toInt().toString() + "%", cx, cy + r * 0.12f, p)
        postInvalidateOnAnimation()
    }
}
