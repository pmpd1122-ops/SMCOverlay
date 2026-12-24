package com.smc.overlay

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.provider.MediaStore

data class PlanData(val symbol: String, val tf: String, val bars: List<Bar>, val zones: List<Zone>,
                    val sigs: List<Signal>, val liqs: List<Liq>, val trend: Int, val dl: Double, val dec: Int,
                    val at: Long = System.currentTimeMillis())

/** วาดภาพ "แผนตัวอย่าง" จากแท่งที่อ่านได้ ถ้าเงื่อนไขไม่ครบจะบอกให้รอ ไม่ฝืนวาดแผน */
object PlanImage {
    private const val W = 1080
    private const val H = 1350
    private const val FOOT = 300   // พื้นที่ QR เข้ากลุ่ม
    private const val SHOW = 60

    private class Plan(val bull: Boolean, val zone: Zone, val entry: Double, val sl: Double, val tp: Double, val rr: Double, val idm: Idm?)

    /** สวิงที่มี n แท่งสองข้างสูง/ต่ำกว่า */
    private fun pivots(b: List<Bar>, n: Int, high: Boolean): List<Int> = (n until b.size - n).filter { i ->
        (1..n).all { k -> if (high) b[i].h > b[i - k].h && b[i].h >= b[i + k].h else b[i].l < b[i - k].l && b[i].l <= b[i + k].l }
    }

    private class Idm(val at: Int, val level: Double, val swept: Boolean)

    /** IDM: จุดพักย่อยสุดท้ายก่อนจุดสูง/ต่ำสุดหลังเกิดโซน ซึ่งยังอยู่นอกโซน */
    private fun idm(d: PlanData, z: Zone, bull: Boolean, entry: Double): Idm? {
        val b = d.bars
        val from = maxOf(0, z.from)
        if (from >= b.size - 2) return null
        val range = from until b.size
        val peak = (if (bull) range.maxByOrNull { b[it].h } else range.minByOrNull { b[it].l }) ?: return null
        val i = pivots(b, 1, !bull).lastOrNull { it > from && it < peak && (if (bull) b[it].l > entry else b[it].h < entry) }
            ?: return null
        val level = if (bull) b[i].l else b[i].h
        val swept = (peak + 1 until b.size).any { if (bull) b[it].l < level else b[it].h > level }
        return Idm(i, level, swept)
    }

    private fun plan(d: PlanData): Pair<Plan?, String> {
        if (d.trend == 0) return null to "โครงสร้างยังไม่เลือกทิศ"
        val bull = d.trend > 0
        val price = d.bars.last().c
        val z = d.zones.filter { it.bull == bull && it.kind != "FVG" && (if (bull) it.top < price else it.bottom > price) }
            .minByOrNull { Math.abs(price - if (bull) it.top else it.bottom) }
            ?: return null to (if (bull) "ยังไม่มีโซนรับใต้ราคา" else "ยังไม่มีโซนต้านเหนือราคา")
        val atr = d.bars.takeLast(14).map { it.h - it.l }.average()
        val entry = if (bull) z.top else z.bottom
        val sl = if (bull) z.bottom - atr * 0.2 else z.top + atr * 0.2
        val recent = d.bars.takeLast(SHOW)
        val tp = if (bull) recent.maxOf { it.h } else recent.minOf { it.l }
        val risk = Math.abs(entry - sl)
        val rr = if (risk > 0) (if (bull) tp - entry else entry - tp) / risk else 0.0
        if (rr < 1.5) return null to "ระยะกำไรไม่คุ้มความเสี่ยง (RR ต่ำกว่า 1.5)"
        return Plan(bull, z, entry, sl, tp, rr, idm(d, z, bull, entry)) to ""
    }

    fun draw(d: PlanData, qr: Bitmap? = null): Bitmap {
        val bmp = Bitmap.createBitmap(W, H + FOOT, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF0B0F14.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun text(s: String, x: Float, y: Float, size: Float, color: Int) {
            p.style = Paint.Style.FILL; p.pathEffect = null; p.color = color; p.textSize = size
            c.drawText(s, x, y, p)
        }
        val (pl, why) = plan(d)
        val bars = d.bars.takeLast(SHOW)
        val off = d.bars.size - bars.size
        var hi = bars.maxOf { it.h }; var lo = bars.minOf { it.l }
        if (pl != null) { hi = maxOf(hi, pl.sl, pl.tp); lo = minOf(lo, pl.sl, pl.tp) }
        val pad = maxOf((hi - lo) * 0.06, 0.0001)
        hi += pad; lo -= pad
        val top = 190f; val bottom = 1180f; val left = 30f; val split = 720f; val right = 1050f
        fun y(v: Double) = (top + (hi - v) / (hi - lo) * (bottom - top)).toFloat()
        val step = (split - left) / bars.size
        fun x(i: Int) = left + (i - off + 0.5f) * step
        fun num(v: Double) = String.format(java.util.Locale.US, "%." + d.dec + "f", v + d.dl)
        fun line(x1: Float, x2: Float, v: Double, color: Int, label: String, dash: Boolean = false) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.color = color
            p.pathEffect = if (dash) DashPathEffect(floatArrayOf(12f, 8f), 0f) else null
            c.drawLine(x1, y(v), x2, y(v), p)
            text(label, x1 + 6f, y(v) - 7f, 24f, color)
        }
        fun box(x1: Float, x2: Float, a: Double, b: Double, color: Int) {
            p.style = Paint.Style.FILL; p.pathEffect = null; p.color = color
            c.drawRect(x1, y(maxOf(a, b)), x2, y(minOf(a, b)), p)
        }

        text(d.symbol.ifEmpty { "กราฟ" } + " · " + d.tf, 30f, 62f, 46f, Color.WHITE)
        text("สแกนเมื่อ " + java.text.SimpleDateFormat("d/M/yyyy HH:mm", java.util.Locale.US).format(java.util.Date(d.at)),
            30f, 104f, 28f, 0xFF9CA3AF.toInt())
        if (pl == null) text("รอก่อน: $why", 30f, 154f, 36f, 0xFFF59E0B.toInt())
        else text((if (pl.bull) "แผน BUY" else "แผน SELL") + (if (pl.idm?.swept == false) " · รอกวาด IDM ก่อน · RR 1:" else " เมื่อราคาย่อถึงโซน · RR 1:") +
                String.format(java.util.Locale.US, "%.1f", pl.rr), 30f, 154f, 36f, 0xFF22D3EE.toInt())

        if (pl != null) {
            val z = pl.zone
            box(x(maxOf(z.from, off)), right, z.top, z.bottom, 0x40F59E0B)
            text(z.kind, x(maxOf(z.from, off)) + 6f, y(z.bottom) - 8f, 24f, 0xFFF59E0B.toInt())
            box(split, right, pl.entry, pl.tp, 0x3014B8A6)
            box(split, right, pl.entry, pl.sl, 0x40EF4444)
        }
        bars.forEachIndexed { k, b ->
            val cx = x(off + k)
            p.pathEffect = null; p.color = if (b.c >= b.o) 0xFF14B8A6.toInt() else 0xFFEF4444.toInt()
            p.style = Paint.Style.FILL
            c.drawRect(cx - 1f, y(b.h), cx + 1f, y(b.l), p)
            c.drawRect(cx - step * 0.33f, y(maxOf(b.o, b.c)), cx + step * 0.33f, maxOf(y(minOf(b.o, b.c)), y(maxOf(b.o, b.c)) + 2f), p)
        }
        d.sigs.filter { it.type != "CISD" && it.to >= off && it.level in lo..hi }.takeLast(3).forEach {
            line(x(maxOf(it.from, off)), x(it.to), it.level, 0xFFCBD5E1.toInt(), it.type)
        }
        for (high in listOf(true, false)) {
            val pv = pivots(d.bars, 3, high).filter { it >= off }.takeLast(2)
            if (pv.size < 2) continue
            val (i, j) = pv
            val vi = if (high) d.bars[i].h else d.bars[i].l
            val vj = if (high) d.bars[j].h else d.bars[j].l
            val last = d.bars.size - 1
            val end = vj + (vj - vi) / (j - i) * (last - j)
            c.save(); c.clipRect(left, top, split, bottom)
            p.style = Paint.Style.STROKE; p.pathEffect = null; p.strokeWidth = 3f; p.color = 0xFF3B82F6.toInt()
            c.drawLine(x(i), y(vi), x(last), y(end), p)
            c.restore()
        }
        val lq = d.liqs.filter { it.level in lo..hi }
        (lq.filter { !it.swept }.takeLast(2) + lq.filter { it.swept && it.sweepAt >= off }.takeLast(1)).forEach {
            line(x(maxOf(it.from, off)), split, it.level, 0xFFFACC15.toInt(), if (it.swept) "LQ กวาดแล้ว" else "LQ ยังไม่กวาด", true)
        }
        val m = pl?.idm
        if (m != null && m.level in lo..hi)
            line(x(maxOf(m.at, off)), split, m.level, 0xFFE879F9.toInt(), if (m.swept) "IDM กวาดแล้ว" else "IDM ยังไม่กวาด", true)
        if (pl != null) {
            line(split, right, pl.tp, 0xFF2DD4BF.toInt(), "TP " + num(pl.tp))
            line(split, right, pl.entry, Color.WHITE, "Entry " + num(pl.entry))
            line(split, right, pl.sl, 0xFFF87171.toInt(), "SL " + num(pl.sl))
            val path = Path().apply {
                moveTo(x(d.bars.size - 1), y(bars.last().c))
                lineTo(split + 230f, y(pl.entry))
                lineTo(right - 40f, y(pl.tp))
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = Color.WHITE
            p.pathEffect = DashPathEffect(floatArrayOf(16f, 10f), 0f)
            c.drawPath(path, p)
            text("แผนเสียถ้าแท่งปิด" + (if (pl.bull) "ต่ำกว่า " else "สูงกว่า ") + num(pl.sl), 30f, 1235f, 30f, 0xFFF87171.toInt())
        }
        text("แผนตัวอย่างจากการอ่านหน้าจอ ไม่ใช่การทำนายราคา", 30f, 1285f, 30f, 0xFF9CA3AF.toInt())
        text("ตรวจกราฟจริงและคุมความเสี่ยงก่อนเข้าออเดอร์ · MT5Z", 30f, 1325f, 26f, 0xFF9CA3AF.toInt())
        // ลายน้ำเครดิตกลางรูป จางพอให้ยังอ่านกราฟได้
        p.style = Paint.Style.FILL; p.pathEffect = null; p.color = 0x2EFFFFFF
        p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
        c.save(); c.rotate(-25f, W / 2f, H / 2f)
        p.textSize = 170f; c.drawText("MT5Z", W / 2f, H / 2f, p)
        p.textSize = 48f; c.drawText("แผนจากแอป MT5Z", W / 2f, H / 2f + 80f, p)
        c.restore()
        if (qr != null) {
            p.typeface = Typeface.DEFAULT; p.textAlign = Paint.Align.LEFT
            c.drawBitmap(qr, null, RectF(780f, H + 10f, 1050f, H + 280f), Paint(Paint.FILTER_BITMAP_FLAG))
            text("สแกนเข้ากลุ่ม MT5Z", 30f, H + 120f, 52f, Color.WHITE)
            text("LINE OpenChat", 30f, H + 180f, 34f, 0xFF22C55E.toInt())
        }
        return bmp
    }

    /** บันทึกลงแกลเลอรี (Pictures/MT5Z) แล้วเปิดดู แชร์ต่อได้จากแอปรูปภาพ */
    fun saveAndOpen(ctx: Context, bmp: Bitmap) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "MT5Z_plan_" + System.currentTimeMillis() + ".png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MT5Z")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("insert")
        ctx.contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: Throwable) { }
    }
}
