package com.smc.overlay

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable

/** ฟอนต์เทคโน รองรับภาษาไทย (Chakra Petch) */
object Fonts {
    fun regular(c: Context): Typeface = c.resources.getFont(R.font.chakra_regular)
    fun bold(c: Context): Typeface = c.resources.getFont(R.font.chakra_bold)
}

/** กรอบตัดมุมเฉียง (บนซ้าย + ล่างขวา) */
class CutDrawable(private val fill: Int, private val cut: Float, private val stroke: Int, private val width: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private fun shape(r: Rect) {
        val i = width / 2
        val l = r.left + i; val t = r.top + i; val rt = r.right - i; val b = r.bottom - i
        val c = minOf(cut, (b - t) / 2, (rt - l) / 2)
        path.reset()
        path.moveTo(l + c, t); path.lineTo(rt, t); path.lineTo(rt, b - c)
        path.lineTo(rt - c, b); path.lineTo(l, b); path.lineTo(l, t + c); path.close()
    }

    override fun onBoundsChange(r: Rect) = shape(r)
    override fun draw(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = fill; c.drawPath(path, p)
        if (stroke != 0) { p.style = Paint.Style.STROKE; p.strokeWidth = width; p.color = stroke; c.drawPath(path, p) }
    }
    override fun getOutline(o: android.graphics.Outline) { o.setRect(bounds) }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** พื้นหลังไฮเทค: ไล่สีน้ำเงินลึก แสงเรือง และตารางเส้นบาง */
class CyberBg(private val density: Float) : Drawable() {
    private val base = Paint()
    private val glowA = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowB = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint().apply { color = 0x1400E5FF; strokeWidth = 1f }

    override fun onBoundsChange(r: Rect) {
        if (r.isEmpty) return
        val w = r.width().toFloat(); val h = r.height().toFloat()
        base.shader = LinearGradient(0f, 0f, 0f, h, 0xFF071024.toInt(), 0xFF03040A.toInt(), Shader.TileMode.CLAMP)
        glowA.shader = RadialGradient(w, 0f, w * 0.95f, 0x4D00E5FF, 0, Shader.TileMode.CLAMP)
        glowB.shader = RadialGradient(0f, h * 0.75f, w * 1.1f, 0x407C5CFF, 0, Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        c.drawRect(bounds, base); c.drawRect(bounds, glowA); c.drawRect(bounds, glowB)
        val step = 32f * density
        var x = 0f
        while (x < w) { c.drawLine(x, 0f, x, h, grid); x += step }
        var y = 0f
        while (y < h) { c.drawLine(0f, y, w, y, grid); y += step }
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
