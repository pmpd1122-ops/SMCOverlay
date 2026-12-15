package com.smc.overlay

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions


object CrashLog {
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                app.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
                    .putString("crash", android.util.Log.getStackTraceString(e).take(1800)).commit()
            } catch (x: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }
}

data class Bar(val x: Int, val o: Double, val h: Double, val l: Double, val c: Double)
data class Signal(val type: String, val bull: Boolean, val level: Double, val from: Int, val to: Int)
data class Zone(val kind: String, val bull: Boolean, val top: Double, val bottom: Double, val from: Int)
data class Info(val trend: Int, val last: Signal?, val hi: Double, val lo: Double, val price: Double)

data class MBar(val o: Double, val h: Double, val l: Double, val c: Double)

/** เก็บแท่งเทียนที่เคยอ่านได้ในหน่วยราคา จับคู่กับเฟรมใหม่ทุกครั้ง เพื่อให้โซน/สัญญาณคงที่เมื่อเลื่อนกราฟ */
object Memory {
    val bars = ArrayList<MBar>()
    var delta = 0.0

    /** รวมแท่งจากเฟรมใหม่เข้าความจำ คืนค่า index ของแท่งแรกในเฟรม (nw[0]) ในความจำ */
    fun merge(nw: List<MBar>, tol: Double): Int {
        val n = nw.size
        if (bars.isEmpty()) { bars.addAll(nw); delta = 0.0; return 0 }
        val m = bars.size
        var bestK = 0; var bestScore = -1; var bestLen = 1; var bestDelta = 0.0
        for (k in -(n - 8)..(m - 8)) {
            val i0 = maxOf(0, -k)
            val i1 = minOf(n - 2, m - 2 - k)
            val len = i1 - i0 + 1
            if (len < 8) continue
            val d = DoubleArray(len) { t -> nw[i0 + t].c - bars[k + i0 + t].c }
            val med = d.sortedArray()[len / 2]
            var sc = 0
            for (x in d) if (Math.abs(x - med) <= tol) sc++
            if (sc > bestScore) { bestScore = sc; bestK = k; bestLen = len; bestDelta = med }
        }
        if (bestScore < 8 || bestScore < 0.8 * bestLen) {
            bars.clear(); bars.addAll(nw); delta = 0.0; return 0
        }
        delta = bestDelta
        val adj = nw.map { MBar(it.o - bestDelta, it.h - bestDelta, it.l - bestDelta, it.c - bestDelta) }
        var base = bestK
        if (bestK < 0) {
            bars.addAll(0, adj.subList(0, -bestK))
            base = 0
        }
        for (i in 0 until n) {
            val j = base + i
            if (j < bars.size) {
                if (j >= bars.size - 2) bars[j] = adj[i]      // อัปเดตเฉพาะ 2 แท่งล่าสุด แท่งเก่าถูกล็อกไว้
            } else bars.add(adj[i])
        }
        val cut = minOf(maxOf(0, bars.size - 900), base)
        if (cut > 0) { bars.subList(0, cut).clear(); base -= cut }
        return base
    }
}

object Signals {
    /** แท่งสุดท้ายถือว่ายังไม่ปิด ไม่นำมายืนยันสัญญาณ */
    fun detect(bars: List<Bar>, n: Int): List<Signal> {
        val out = ArrayList<Signal>()
        val m = bars.size - 1
        if (m < 2 * n + 3) return out

        var trend = 0
        var hiP = Double.NaN; var hiI = -1
        var loP = Double.NaN; var loI = -1
        for (i in 0 until m) {
            val p = i - n
            if (p >= n) {
                var isH = true; var isL = true
                for (k in 1..n) {
                    if (bars[p].h <= bars[p - k].h || bars[p].h <= bars[p + k].h) isH = false
                    if (bars[p].l >= bars[p - k].l || bars[p].l >= bars[p + k].l) isL = false
                }
                if (isH) { hiP = bars[p].h; hiI = p }
                if (isL) { loP = bars[p].l; loI = p }
            }
            val c = bars[i].c
            if (!hiP.isNaN() && c > hiP) {
                out += Signal(if (trend == -1) "MSS" else "BOS", true, hiP, hiI, i)
                trend = 1; hiP = Double.NaN
            } else if (!loP.isNaN() && c < loP) {
                out += Signal(if (trend == 1) "MSS" else "BOS", false, loP, loI, i)
                trend = -1; loP = Double.NaN
            }
        }

        var bearOpen = Double.NaN; var bearI = -1
        var bullOpen = Double.NaN; var bullI = -1
        for (i in 0 until m) {
            val b = bars[i]
            if (!bearOpen.isNaN() && i - bearI > 30) bearOpen = Double.NaN
            if (!bullOpen.isNaN() && i - bullI > 30) bullOpen = Double.NaN
            if (b.c < b.o) {
                if (!bullOpen.isNaN() && b.c < bullOpen) {
                    out += Signal("CISD", false, bullOpen, bullI, i)
                    bullOpen = Double.NaN
                    bearOpen = b.o; bearI = i
                } else if (bearOpen.isNaN()) { bearOpen = b.o; bearI = i }
            } else if (b.c > b.o) {
                if (!bearOpen.isNaN() && b.c > bearOpen) {
                    out += Signal("CISD", true, bearOpen, bearI, i)
                    bearOpen = Double.NaN
                    bullOpen = b.o; bullI = i
                } else if (bullOpen.isNaN()) { bullOpen = b.o; bullI = i }
            }
        }
        return out.sortedBy { it.to }
    }

    /** FVG / Order Block / Demand (DM) / Supply (SP) ที่ยังไม่ถูกทำลาย */
    fun zones(bars: List<Bar>, n: Int, sigs: List<Signal>): List<Zone> {
        val out = ArrayList<Zone>()
        val m = bars.size - 1
        if (m < 6) return out
        var avg = 0.0
        for (i in 0 until m) avg += bars[i].h - bars[i].l
        avg /= m
        if (avg <= 0.0) return out

        // FVG: ช่องว่างระหว่างแท่ง i-2 กับ i
        for (i in 2 until m) {
            val a = bars[i - 2]; val c = bars[i]
            if (c.l - a.h >= avg * 0.25) {
                var filled = false
                for (k in i + 1..m) if (bars[k].l <= a.h) { filled = true; break }
                if (!filled) out.add(Zone("FVG", true, c.l, a.h, i - 2))
            } else if (a.l - c.h >= avg * 0.25) {
                var filled = false
                for (k in i + 1..m) if (bars[k].h >= a.l) { filled = true; break }
                if (!filled) out.add(Zone("FVG", false, a.l, c.h, i - 2))
            }
        }

        // OB: แท่งสวนทางล่าสุดก่อนเกิด BOS/MSS
        for (s in sigs) {
            if (s.type == "CISD") continue
            var idx = -1
            var k = s.to - 1
            while (k >= s.from && k >= 0) {
                val b = bars[k]
                if ((s.bull && b.c < b.o) || (!s.bull && b.c > b.o)) { idx = k; break }
                k--
            }
            if (idx < 0) continue
            val b = bars[idx]
            var broken = false
            for (q in s.to + 1..m) {
                if ((s.bull && bars[q].c < b.l) || (!s.bull && bars[q].c > b.h)) { broken = true; break }
            }
            if (!broken) out.add(Zone("OB", s.bull, b.h, b.l, idx))
        }

        // DM / SP: swing ที่ราคาพุ่งออกแรง (>= 1.5 เท่าของช่วงเฉลี่ย)
        for (p in n until m - n) {
            var isH = true; var isL = true
            for (k in 1..n) {
                if (bars[p].h <= bars[p - k].h || bars[p].h <= bars[p + k].h) isH = false
                if (bars[p].l >= bars[p - k].l || bars[p].l >= bars[p + k].l) isL = false
            }
            val b = bars[p]
            val end = minOf(p + 3, m)
            if (isL) {
                val bodyTop = maxOf(b.o, b.c)
                var mx = b.h
                for (q in p + 1..end) mx = maxOf(mx, bars[q].h)
                if (mx - bodyTop >= avg * 1.5) {
                    var broken = false
                    for (q in p + 1..m) if (bars[q].c < b.l) { broken = true; break }
                    if (!broken) out.add(Zone("DM", true, bodyTop, b.l, p))
                }
            }
            if (isH) {
                val bodyBot = minOf(b.o, b.c)
                var mn = b.l
                for (q in p + 1..end) mn = minOf(mn, bars[q].l)
                if (bodyBot - mn >= avg * 1.5) {
                    var broken = false
                    for (q in p + 1..m) if (bars[q].c > b.h) { broken = true; break }
                    if (!broken) out.add(Zone("SP", false, b.h, bodyBot, p))
                }
            }
        }

        return out
    }

    fun info(bars: List<Bar>, sigs: List<Signal>): Info {
        val m = bars.size - 1
        var trend = 0
        var last: Signal? = null
        for (s in sigs) if (s.type != "CISD") { trend = if (s.bull) 1 else -1; last = s }
        var hi = Double.NEGATIVE_INFINITY; var lo = Double.POSITIVE_INFINITY
        for (i in maxOf(0, m - 60)..m) { hi = maxOf(hi, bars[i].h); lo = minOf(lo, bars[i].l) }
        return Info(trend, last, hi, lo, bars[m].c)
    }
}

data class Candle(val x: Int, val top: Int, val bottom: Int, val bodyTop: Int, val bodyBottom: Int, val bull: Boolean)
data class Axis(val a: Double, val b: Double, val n: Int = 0, val err: Double = 0.0, val dec: Int = 2) {
    fun price(y: Double) = a * y + b
    fun y(p: Double) = (p - b) / a
}

object Vision {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // ตั้งสีแท่งใน MT5: Bull = เขียวสด (0,255,0)  Bear = แดงสด (255,0,0)
    private fun kind(p: Int): Int {
        val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
        return when {
            g > 150 && r < 110 && b < 110 -> 1
            r > 170 && g < 90 && b < 90 -> -1
            else -> 0
        }
    }

    fun candles(bmp: Bitmap): List<Candle> {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val kd = IntArray(w * h)
        for (i in px.indices) kd[i] = kind(px[i])
        // ลบเส้นแนวนอนยาวเต็มจอ (เช่นเส้น Bid/Ask) ไม่ให้นับเป็นแท่งเทียน
        for (y in 0 until h) {
            var bu = 0; var be = 0
            for (x in 0 until w) { val k = kd[y * w + x]; if (k == 1) bu++ else if (k == -1) be++ }
            if (bu > w * 0.6 || be > w * 0.6) for (x in 0 until w) kd[y * w + x] = 0
        }
        val buMin = IntArray(w) { Int.MAX_VALUE }; val buMax = IntArray(w) { -1 }; val buN = IntArray(w)
        val beMin = IntArray(w) { Int.MAX_VALUE }; val beMax = IntArray(w) { -1 }; val beN = IntArray(w)
        for (x in 0 until w) for (y in 0 until h) {
            when (kd[y * w + x]) {
                1 -> { buN[x]++; if (y < buMin[x]) buMin[x] = y; if (y > buMax[x]) buMax[x] = y }
                -1 -> { beN[x]++; if (y < beMin[x]) beMin[x] = y; if (y > beMax[x]) beMax[x] = y }
            }
        }
        val colKind = IntArray(w) { x -> if (buN[x] == 0 && beN[x] == 0) 0 else if (buN[x] >= beN[x]) 1 else -1 }

        val out = ArrayList<Candle>()
        var x = 0
        while (x < w) {
            val k = colKind[x]
            if (k == 0) { x++; continue }
            var x1 = x
            while (x1 + 1 < w && colKind[x1 + 1] == k) x1++
            val width = x1 - x + 1
            val mn = if (k == 1) buMin else beMin
            val mx = if (k == 1) buMax else beMax
            var top = Int.MAX_VALUE; var bot = -1
            for (cx in x..x1) { top = minOf(top, mn[cx]); bot = maxOf(bot, mx[cx]) }
            if (width <= 80 && bot - top >= 2) {
                var bt = top; var bb = bot
                if (width > 2) {
                    val need = maxOf(2, (width * 0.6).toInt())
                    var first = -1; var last = -1
                    for (y in top..bot) {
                        var c = 0
                        for (cx in x..x1) if (kd[y * w + cx] == k) c++
                        if (c >= need) { if (first < 0) first = y; last = y }
                    }
                    if (first >= 0) { bt = first; bb = last }
                }
                out += Candle((x + x1) / 2, top, bot, bt, bb, k == 1)
            }
            x = x1 + 1
        }
        return out
    }

    /** อ่านแกนราคา: ลองขยาย 2 เท่า/3 เท่า และกลับสี จนกว่าจะอ่านได้ */
    fun axis(strip: Bitmap, yOffset: Int): Axis? {
        val inv = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f)))
        for (invert in listOf(false, true)) for (sc in listOf(2)) {
            var b = Bitmap.createScaledBitmap(strip, strip.width * sc, strip.height * sc, true)
            if (invert) {
                val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
                val p = Paint(); p.colorFilter = inv
                Canvas(o).drawBitmap(b, 0f, 0f, p)
                b = o
            }
            ocr(b, sc, yOffset)?.let { return it }
        }
        return null
    }

    /** ลายนิ้วมือของชาร์ต (ตรวจว่าจอเลื่อนหรือนิ่ง) ข้ามกรอบแดชบอร์ดและเส้นแนวนอนยาว */
    fun signature(bmp: Bitmap, rx0: Int, ry0: Int, rx1: Int, ry1: Int): IntArray {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val rc = IntArray(h)
        var y = 0
        while (y < h) {
            var x = 0; var c = 0
            while (x < w) { if (kind(px[y * w + x]) != 0) c++; x += 2 }
            rc[y] = c; y += 2
        }
        val limit = (w / 2) * 0.6
        val cols = IntArray(w / 4 + 1); val rows = IntArray(h / 4 + 1)
        y = 0
        while (y < h) {
            if (rc[y] <= limit) {
                var x = 0
                while (x < w) {
                    val skip = x >= rx0 && x <= rx1 && y >= ry0 && y <= ry1
                    if (!skip && kind(px[y * w + x]) != 0) { cols[x / 4]++; rows[y / 4]++ }
                    x += 2
                }
            }
            y += 2
        }
        return cols + rows
    }

    private fun fit(ys: List<Double>, ps: List<Double>): Axis? {
        if (ys.size < 2) return null
        val my = ys.average(); val mp = ps.average()
        var sxy = 0.0; var sxx = 0.0
        for (i in ys.indices) { sxy += (ys[i] - my) * (ps[i] - mp); sxx += (ys[i] - my) * (ys[i] - my) }
        if (sxx < 1.0) return null
        val a = sxy / sxx
        if (a >= 0) return null            // ราคาต้องลดลงเมื่อ y เพิ่ม
        return Axis(a, mp - a * my)
    }

    /** อ่านตัวเลขแกนราคาด้วย OCR แล้วทำ linear fit (พิกัด y เป็นพิกัดหน้าจอ) */
    private fun ocr(strip: Bitmap, scale: Int, yOffset: Int): Axis? {
        val res = Tasks.await(recognizer.process(InputImage.fromBitmap(strip, 0)))
        val dRx = Regex("[0-9][0-9,]*\\.[0-9]+")
        val iRx = Regex("[0-9][0-9,]*")
        for (pass in 0..1) {
            val ys = ArrayList<Double>(); val ps = ArrayList<Double>(); val dc = ArrayList<Int>()
            for (blk in res.textBlocks) for (ln in blk.lines) {
                val bx = ln.boundingBox ?: continue
                if (pass == 1 && ln.text.contains(":")) continue
                val mt = (if (pass == 0) dRx else iRx).find(ln.text) ?: continue
                val t = mt.value.replace(",", "")
                val v = t.toDoubleOrNull() ?: continue
                ys.add(bx.centerY().toDouble() / scale + yOffset); ps.add(v)
                dc.add(if (t.contains('.')) t.length - t.indexOf('.') - 1 else 0)
            }
            if (ys.size < 3) continue
            val mode = dc.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
            val fy = ArrayList<Double>(); val fp = ArrayList<Double>()
            for (i in ys.indices) if (dc[i] == mode) { fy.add(ys[i]); fp.add(ps[i]) }
            robustFit(fy, fp, mode)?.let { return it }
        }
        return null
    }

    /** Theil–Sen: ทนต่อตัวเลขที่ OCR อ่านผิด แล้วฟิตกำลังสองน้อยสุดเฉพาะจุดที่ผ่าน */
    private fun robustFit(ys: List<Double>, ps: List<Double>, dec: Int): Axis? {
        val n = ys.size
        if (n < 3) return null
        val slopes = ArrayList<Double>()
        for (i in 0 until n) for (j in i + 1 until n) {
            val dy = ys[j] - ys[i]
            if (Math.abs(dy) > 20) slopes.add((ps[j] - ps[i]) / dy)
        }
        if (slopes.isEmpty()) return null
        slopes.sort()
        val a = slopes[slopes.size / 2]
        if (a >= 0) return null
        val bs = ArrayList<Double>()
        for (i in 0 until n) bs.add(ps[i] - a * ys[i])
        bs.sort()
        val b0 = bs[bs.size / 2]
        val iy = ArrayList<Double>(); val ip = ArrayList<Double>()
        for (i in 0 until n) if (Math.abs(ps[i] - (a * ys[i] + b0)) / Math.abs(a) < 12) { iy.add(ys[i]); ip.add(ps[i]) }
        if (iy.size < 3) return null
        val my = iy.average(); val mp = ip.average()
        var sxy = 0.0; var sxx = 0.0
        for (i in iy.indices) { sxy += (iy[i] - my) * (ip[i] - mp); sxx += (iy[i] - my) * (iy[i] - my) }
        if (sxx < 1.0) return null
        val a2 = sxy / sxx
        if (a2 >= 0) return null
        val b2 = mp - a2 * my
        var e = 0.0
        for (i in iy.indices) e += Math.abs(ip[i] - (a2 * iy[i] + b2)) / Math.abs(a2)
        e /= iy.size
        if (e > 6) return null
        return Axis(a2, b2, iy.size, e, dec)
    }
}

data class Item(val x1: Float, val x2: Float, val y: Float, val label: String, val color: Int)
data class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val label: String, val color: Int)
data class Dash(val x: Float, val y: Float, val w: Float, val lines: List<Pair<String, Int>>)

class OverlayView(ctx: Context) : View(ctx) {
    private var items: List<Item> = emptyList()
    private var boxes: List<Box> = emptyList()
    private var dash: Dash? = null
    private var clip: RectF? = null
    private var status = "SMC: เริ่มทำงาน…"
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 3f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; typeface = Typeface.DEFAULT_BOLD }
    private val bg = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; typeface = Typeface.DEFAULT_BOLD }
    private val dtxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; typeface = Typeface.DEFAULT_BOLD }
    private val dbg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(205, 8, 12, 18) }
    private val dedge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val dacc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dsep = Paint().apply { color = Color.argb(70, 255, 255, 255); strokeWidth = 1.5f }

    fun set(list: List<Item>, bx: List<Box>, d: Dash?, cl: RectF?, s: String) {
        items = list; boxes = bx; dash = d; clip = cl; status = s; invalidate()
    }

    override fun onDraw(c: Canvas) {
        try { draw2(c) } catch (e: Throwable) { }
    }

    private fun draw2(c: Canvas) {
        val cl = clip
        if (cl != null) { c.save(); c.clipRect(cl) }
        for (b in boxes) {
            fill.color = (b.color and 0x00FFFFFF) or 0x24000000
            edge.color = b.color; small.color = b.color
            val t = minOf(b.y1, b.y2); val bt = maxOf(b.y1, b.y2)
            c.drawRect(b.x1, t, b.x2, bt, fill)
            c.drawRect(b.x1, t, b.x2, bt, edge)
            c.drawText(b.label, b.x1 + 6, t + 22, small)
        }
        for (it in items) {
            line.color = it.color; txt.color = it.color
            c.drawLine(it.x1, it.y, it.x2, it.y, line)
            val tw = txt.measureText(it.label)
            c.drawText(it.label, (it.x1 + it.x2) / 2 - tw / 2, it.y - 12, txt)
        }
        if (cl != null) c.restore()
        val d = dash
        if (d != null) {
            val h = d.lines.size * 38f + 16f
            c.drawRoundRect(d.x, d.y, d.x + d.w, d.y + h, 18f, 18f, dbg)
            val acc = d.lines.firstOrNull()?.second ?: Color.WHITE
            dedge.color = acc; dacc.color = acc
            c.drawRoundRect(d.x, d.y, d.x + d.w, d.y + h, 18f, 18f, dedge)
            c.drawRoundRect(d.x + 7f, d.y + 14f, d.x + 13f, d.y + h - 14f, 3f, 3f, dacc)
            for ((i, l) in d.lines.withIndex()) {
                dtxt.color = l.second
                dtxt.textSize = if (i == 0) 30f else 25f
                c.drawText(l.first, d.x + 28f, d.y + 40f + i * 38f, dtxt)
                if (i == 0) c.drawLine(d.x + 22f, d.y + 54f, d.x + d.w - 18f, d.y + 54f, dsep)
            }
        }
        txt.color = Color.WHITE
        val sw = txt.measureText(status)
        c.drawRect(8f, 60f, sw + 24f, 112f, bg)
        c.drawText(status, 16f, 98f, txt)
    }
}

class CaptureService : Service() {
    companion object { @Volatile var active = false }
    private var fSig = true; private var fFvg = true; private var fOb = true; private var fDm = true; private var fDash = true
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private lateinit var wm: WindowManager
    private var overlay: OverlayView? = null
    private val thread = HandlerThread("smc-cap")
    private lateinit var bg: Handler
    private val main = Handler(Looper.getMainLooper())
    private var running = false
    private var W = 0; private var H = 0
    private var top = 0.12f; private var bottom = 0.78f; private var axisX = 0.88f
    private var swing = 2; private var interval = 1000L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        CrashLog.install(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("smc", "SMC Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "smc").setContentTitle("SMC Overlay กำลังทำงาน")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        if (running) return START_NOT_STICKY
        Memory.bars.clear(); Memory.delta = 0.0
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        val sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        top = sp.getFloat("top", .17f); bottom = sp.getFloat("bottom", .84f)
        axisX = sp.getFloat("axisX", .83f); swing = sp.getInt("swing", 2)
        interval = sp.getLong("interval", 600L)
        fSig = sp.getBoolean("f_sig", true); fFvg = sp.getBoolean("f_fvg", true); fOb = sp.getBoolean("f_ob", true)
        fDm = sp.getBoolean("f_dm", true); fDash = sp.getBoolean("f_dash", true)

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        W = b.width(); H = b.height()

        overlay = OverlayView(this)
        val lp = WindowManager.LayoutParams(
            -1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        wm.addView(overlay, lp)

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, main)
        reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
        vd = projection!!.createVirtualDisplay(
            "smc", W, H, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, null
        )

        thread.start(); bg = Handler(thread.looper)
        running = true
        active = true
        bg.postDelayed(tick, 800)
        return START_NOT_STICKY
    }

    private var lastSig: IntArray? = null
    private var lastFull: Bitmap? = null
    private var stable = 0
    private var drawn = false
    private val needStable = 2   // จำนวนรอบ (≈ วินาที) ที่จอต้องนิ่งก่อนวาด

    private val tick = object : Runnable {
        override fun run() {
            try { step() } catch (e: Throwable) { show("error: " + e.javaClass.simpleName + " " + e.message) }
            if (running) bg.postDelayed(this, interval)
        }
    }

    private fun show(s: String) = show(emptyList(), emptyList(), null, null, s)

    private fun show(items: List<Item>, boxes: List<Box>, dash: Dash?, clip: RectF?, s: String) {
        main.post { overlay?.set(items, boxes, dash, clip, s) }
    }

    private fun toBitmap(img: android.media.Image): Bitmap {
        try {
            val pl = img.planes[0]
            val raw = Bitmap.createBitmap(pl.rowStride / pl.pixelStride, H, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(pl.buffer)
            return Bitmap.createBitmap(raw, 0, 0, W, H)
        } finally { img.close() }
    }

    private fun diff(a: IntArray, b: IntArray): Double {
        if (a.size != b.size) return 1.0
        var d = 0L; var t = 0L
        for (i in a.indices) { d += Math.abs(a[i] - b[i]); t += a[i] + b[i] }
        return if (t == 0L) 1.0 else d.toDouble() / t
    }

    private val dashLines = 10
    private fun dashW() = W * 0.40f
    private fun dashH() = dashLines * 38f + 16f

    private fun step() {
        val img = reader?.acquireLatestImage()
        if (img == null) {
            stable++                       // ไม่มีเฟรมใหม่ = จอนิ่ง
        } else {
            val full = toBitmap(img)
            val ct = (H * top).toInt(); val cb = (H * bottom).toInt(); val ax = (W * axisX).toInt()
            val dx1 = ax - 8; val dx0 = (dx1 - dashW()).toInt()
            val sig = Vision.signature(Bitmap.createBitmap(full, 0, ct, ax, cb - ct), dx0, 8, dx1, 8 + dashH().toInt())
            val prev = lastSig
            val moved = prev == null || diff(sig, prev) > (if (drawn) 0.12 else 0.05)
            lastFull = full
            if (moved) {
                stable = 0; drawn = false; lastSig = sig
                show("SMC: กำลังเลื่อน… รอจอนิ่ง $needStable วิ")
                return
            }
            stable++
        }
        val f = lastFull
        if (stable >= needStable && !drawn && f != null) analyze(f)
    }

    private fun analyze(full: Bitmap) {
        val ct = (H * top).toInt(); val cb = (H * bottom).toInt(); val ax = (W * axisX).toInt()
        val chart = Bitmap.createBitmap(full, 0, ct, ax, cb - ct)
        val strip = Bitmap.createBitmap(full, ax, ct, W - ax, cb - ct)

        val cs = Vision.candles(chart)
        if (cs.size < 2 * swing + 6) { show("SMC: พบแท่งเทียน ${cs.size} (ปรับพื้นที่/สี/ซูมให้เห็นแท่งชัด)"); stable = 0; return }
        val axis = Vision.axis(strip, ct)
        if (axis == null) { show("SMC: อ่านแกนราคาไม่ได้ (ลองลดค่า axisX)"); stable = 0; return }

        val nw = cs.map { c ->
            val hi = axis.price((c.top + ct).toDouble()); val lo = axis.price((c.bottom + ct).toDouble())
            val bt = axis.price((c.bodyTop + ct).toDouble()); val bb = axis.price((c.bodyBottom + ct).toDouble())
            if (c.bull) MBar(bb, hi, lo, bt) else MBar(bt, hi, lo, bb)
        }
        val off = Memory.merge(nw, 4.0 * Math.abs(axis.a))
        val dl = Memory.delta
        val bars = Memory.bars.mapIndexed { j, b -> Bar(j, b.o, b.h, b.l, b.c) }

        val n = cs.size
        val spacing = if (n > 1) (cs[n - 1].x - cs[0].x).toFloat() / (n - 1) else 10f
        fun xOf(j: Int): Float {
            val i = j - off
            return when {
                i < 0 -> cs[0].x + i * spacing
                i >= n -> cs[n - 1].x + (i - (n - 1)) * spacing
                else -> cs[i].x.toFloat()
            }
        }
        fun yOf(v: Double) = axis.y(v + dl).toFloat()
        fun f(v: Double) = String.format(java.util.Locale.US, "%." + axis.dec + "f", v + dl)

        val all = Signals.detect(bars, swing)
        val inf = Signals.info(bars, all)
        val price = inf.price
        val visHi = axis.price(ct.toDouble()) - dl
        val visLo = axis.price(cb.toDouble()) - dl
        val vis = Signals.zones(bars, swing, all).filter { maxOf(it.bottom, visLo) < minOf(it.top, visHi) }
        fun pickZ(kind: String, k: Int) =
            vis.filter { it.kind == kind }.sortedBy { Math.abs((it.top + it.bottom) / 2 - price) }.take(k)
        val zs = (if (fFvg) pickZ("FVG", 4) else emptyList()) + (if (fOb) pickZ("OB", 2) else emptyList()) +
            (if (fDm) pickZ("DM", 2) + pickZ("SP", 2) else emptyList())
        val sigs = if (fSig) all.filter { it.to >= off && it.level > visLo && it.level < visHi }.takeLast(6) else emptyList()
        val rightX = ax.toFloat()

        val items = sigs.map { s ->
            val col = when {
                s.type == "MSS" -> 0xFFFFD600.toInt()
                s.type == "CISD" -> 0xFFFF40FF.toInt()
                else -> 0xFF00E5FF.toInt()
            }
            Item(xOf(s.from), xOf(s.to), yOf(s.level), "${s.type} ${if (s.bull) "▲" else "▼"}", col)
        }
        val colFvg = 0xFFB464FF.toInt(); val colOb = 0xFFFFC800.toInt()
        val colDm = 0xFF00AAFF.toInt(); val colSp = 0xFFFF8C00.toInt()
        val boxes = zs.map { z ->
            val col = when (z.kind) { "FVG" -> colFvg; "OB" -> colOb; "DM" -> colDm; else -> colSp }
            Box(xOf(z.from), yOf(z.top), rightX, yOf(z.bottom), z.kind + (if (z.bull) "▲" else "▼"), col)
        }

        val pct = if (inf.hi > inf.lo) (price - inf.lo) / (inf.hi - inf.lo) * 100.0 else 50.0
        fun near(kind: String): String {
            val z = zs.filter { it.kind == kind }.minByOrNull { Math.abs((it.top + it.bottom) / 2 - price) }
            return if (z == null) "-" else f(z.bottom) + "-" + f(z.top)
        }
        val up = 0xFF40E0D0.toInt(); val down = 0xFFFF7A3C.toInt(); val gray = Color.rgb(215, 215, 215)
        val trendTxt = when (inf.trend) { 1 -> "▲ ขาขึ้น (Bullish)"; -1 -> "▼ ขาลง (Bearish)"; else -> "– ไซด์เวย์" }
        val trendCol = when (inf.trend) { 1 -> up; -1 -> down; else -> gray }
        val zoneTxt = if (pct >= 50) "PREMIUM " + pct.toInt() + "%" else "DISCOUNT " + pct.toInt() + "%"
        val fb = vis.count { it.kind == "FVG" && it.bull }
        val fs = vis.count { it.kind == "FVG" && !it.bull }
        val last = inf.last
        val lastTxt = if (last == null) "ล่าสุด: -" else "ล่าสุด: " + last.type + (if (last.bull) "▲ " else "▼ ") + f(last.level)
        val bias = when {
            inf.trend == 1 && pct < 50 -> "แผน: รอซื้อที่ DM/OB"
            inf.trend == 1 -> "แผน: รอย่อ ไม่ไล่ซื้อ"
            inf.trend == -1 && pct >= 50 -> "แผน: รอขายที่ SP/OB"
            inf.trend == -1 -> "แผน: รอเด้ง ไม่ไล่ขาย"
            else -> "แผน: รอโครงสร้างชัด"
        }
        val lines = listOf(
            "SMC · " + trendTxt to trendCol,
            lastTxt to gray,
            "ราคา " + f(price) + " · " + zoneTxt to gray,
            "ช่วง " + f(inf.lo) + " – " + f(inf.hi) to gray,
            "FVG ▲" + fb + " ▼" + fs to colFvg,
            "OB " + near("OB") to colOb,
            "DM " + near("DM") to colDm,
            "SP " + near("SP") to colSp,
            bias to trendCol,
            "ประวัติ " + bars.size + " แท่ง · แกน ±" + String.format(java.util.Locale.US, "%.1f", axis.err) + "px" to gray
        )
        val dx = ax - 8f - dashW()
        val dash = if (fDash) Dash(dx, ct + 8f, dashW(), lines) else null
        val clipR = RectF(0f, ct.toFloat(), rightX, cb.toFloat())
        show(items, boxes, dash, clipR, "SMC: ${cs.size} แท่ง · ${zs.size} โซน · ${sigs.size} สัญญาณ")
        drawn = true; stable = 0
    }

    override fun onDestroy() {
        running = false
        active = false
        if (::bg.isInitialized) bg.removeCallbacksAndMessages(null)
        vd?.release(); reader?.close(); projection?.stop()
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        thread.quitSafely()
        super.onDestroy()
    }
}



class MainActivity : ComponentActivity() {
    private val BG = 0xFF0B0F14.toInt(); private val CARD = 0xFF141B24.toInt(); private val LINE = 0xFF263241.toInt()
    private val TXT = 0xFFE8EEF5.toInt(); private val MUTED = 0xFF8A97A8.toInt()
    private val TEAL = 0xFF22D3B6.toInt(); private val BLUE = 0xFF3B82F6.toInt(); private val RED = 0xFFEF4444.toInt()

    private val ui = Handler(Looper.getMainLooper())
    private var dot: View? = null
    private var statusTv: TextView? = null
    private var mainBtn: TextView? = null
    private val seeks = ArrayList<SeekBar>()
    private val sp by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }

    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK && r.data != null) {
            startForegroundService(Intent(this, CaptureService::class.java)
                .putExtra("code", r.resultCode).putExtra("data", r.data))
            ui.postDelayed({ refresh() }, 800)
            if (sp.getBoolean("f_mt5", true)) {
                Toast.makeText(this, "เริ่มแล้ว — กำลังเปิด MT5 รอจอนิ่ง 1-2 วินาที", Toast.LENGTH_LONG).show()
                ui.postDelayed({ openMt5() }, 700)
            } else {
                Toast.makeText(this, "เริ่มแล้ว — สลับไป MT5 แล้วรอจอนิ่ง 1-2 วินาที", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        try {
            buildUi()
        } catch (e: Throwable) {
            try { getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().apply() } catch (x: Throwable) { }
            val tv = TextView(this).apply {
                text = "เปิดหน้าตั้งค่าไม่สำเร็จ (จับภาพส่งให้ช่วยแก้):\n" + android.util.Log.getStackTraceString(e).take(1800)
                setTextIsSelectable(true); textSize = 11f; setPadding(32, 96, 32, 32)
            }
            setContentView(ScrollView(this).apply { addView(tv) })
        }
    }

    // ---------- helpers ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(bottom: Int = 12) = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(bottom)) }
    private fun rounded(fill: Int, r: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply { setColor(fill); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun label(t: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = rounded(CARD, 18, LINE)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    private fun chip(t: String, onClick: () -> Unit): TextView = label(t, 13f, TXT, true).apply {
        gravity = Gravity.CENTER; background = rounded(0xFF1E2833.toInt(), 12, LINE)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(8), 0) }
    }

    private fun slider(parent: LinearLayout, title: String, key: String, def: Float, lo: Int, hi: Int) {
        if (!sp.contains(key)) sp.edit().putFloat(key, def).apply()
        val v = (sp.getFloat(key, def) * 100).toInt().coerceIn(lo, hi)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(label(title, 13f, MUTED, false), LinearLayout.LayoutParams(0, -2, 1f))
        val valTv = label("$v%", 13f, TEAL, true)
        head.addView(valTv)
        parent.addView(head, lp(0))
        val sb = SeekBar(this).apply {
            min = lo; max = hi; progress = v
            progressTintList = ColorStateList.valueOf(TEAL); thumbTintList = ColorStateList.valueOf(TEAL)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, u: Boolean) {
                    valTv.text = "$p%"; sp.edit().putFloat(key, p / 100f).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        sb.tag = key
        seeks.add(sb)
        parent.addView(sb, lp(8))
    }

    private fun setSeeks(top: Int, bottom: Int, axisX: Int) {
        for (sb in seeks) when (sb.tag) {
            "top" -> sb.progress = top
            "bottom" -> sb.progress = bottom
            "axisX" -> sb.progress = axisX
        }
    }

    private fun toggleRow(parent: LinearLayout, title: String, key: String) {
        val on = intArrayOf(android.R.attr.state_checked)
        val sw = Switch(this).apply {
            text = title; textSize = 14f; setTextColor(TXT); isChecked = sp.getBoolean(key, true)
            thumbTintList = ColorStateList(arrayOf(on, intArrayOf()), intArrayOf(TEAL, MUTED))
            trackTintList = ColorStateList(arrayOf(on, intArrayOf()), intArrayOf(0x6622D3B6, 0x33FFFFFF))
            setOnCheckedChangeListener { _, c -> sp.edit().putBoolean(key, c).apply() }
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(sw, lp(0))
    }

    // ---------- UI ----------
    private fun buildUi() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        CrashLog.install(this)
        window.statusBarColor = BG; window.navigationBarColor = BG
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(BG)
            setPadding(dp(18), dp(40), dp(18), dp(28))
        }

        // หัวแอป
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply {
            val id = resources.getIdentifier("mt5z_icon", "drawable", packageName)
            if (id != 0) setImageResource(id)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(CARD, 14); clipToOutline = true
        }
        head.addView(logo, LinearLayout.LayoutParams(dp(56), dp(56)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(label("MT5Z", 22f, TXT, true))
        titles.addView(label("BOS · MSS · CISD · FVG · OB · DM · SP", 12f, MUTED, false))
        head.addView(titles)
        root.addView(head, lp(18))

        // สถานะ + ปุ่มหลัก
        val st = card()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dot = View(this).apply { background = rounded(MUTED, 6) }
        row.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)))
        statusTv = label("หยุดอยู่", 15f, TXT, true).apply { setPadding(dp(10), 0, 0, 0) }
        row.addView(statusTv)
        st.addView(row, lp(12))
        mainBtn = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
            setOnClickListener { onMain() }
        }
        st.addView(mainBtn, LinearLayout.LayoutParams(-1, dp(54)))
        root.addView(st, lp())

        // พื้นที่ชาร์ต
        val area = card()
        area.addView(label("พื้นที่ชาร์ต", 15f, TXT, true), lp(2))
        area.addView(label("ให้กรอบครอบกราฟและแกนราคาพอดี (มีผลเมื่อกดเริ่มใหม่)", 12f, MUTED, false), lp(10))
        slider(area, "ขอบบน", "top", 0.17f, 5, 40)
        slider(area, "ขอบล่าง", "bottom", 0.84f, 60, 95)
        slider(area, "จุดเริ่มแกนราคา", "axisX", 0.83f, 60, 95)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(chip("มือถือแนวตั้ง") { setSeeks(17, 84, 83) })
        chips.addView(chip("กราฟเต็มจอ") { setSeeks(10, 88, 85) })
        area.addView(chips, lp(0))
        root.addView(area, lp())

        // Swing
        val sw = card()
        sw.addView(label("ความไวโครงสร้าง (Swing)", 15f, TXT, true), lp(2))
        sw.addView(label("น้อย = จับสัญญาณไวแต่ผิดง่าย · มาก = ช้าแต่นิ่งกว่า", 12f, MUTED, false), lp(10))
        val stepRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val num = label(sp.getInt("swing", 2).toString(), 22f, TXT, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(26), 0)
        }
        stepRow.addView(chip("−") {
            val v = (sp.getInt("swing", 2) - 1).coerceIn(1, 6); sp.edit().putInt("swing", v).apply(); num.text = v.toString()
        })
        stepRow.addView(num)
        stepRow.addView(chip("+") {
            val v = (sp.getInt("swing", 2) + 1).coerceIn(1, 6); sp.edit().putInt("swing", v).apply(); num.text = v.toString()
        })
        sw.addView(stepRow, lp(0))
        root.addView(sw, lp())

        // ฟีเจอร์
        val ft = card()
        ft.addView(label("ฟีเจอร์ที่แสดง", 15f, TXT, true), lp(6))
        toggleRow(ft, "BOS / MSS / CISD", "f_sig")
        toggleRow(ft, "FVG (ช่องว่างราคา)", "f_fvg")
        toggleRow(ft, "Order Block (OB)", "f_ob")
        toggleRow(ft, "Demand / Supply (DM / SP)", "f_dm")
        toggleRow(ft, "แดชบอร์ด (เทรนด์ · แผน)", "f_dash")
        toggleRow(ft, "เปิดแอป MT5 อัตโนมัติเมื่อกดเริ่ม", "f_mt5")
        root.addView(ft, lp())

        // เช็กลิสต์
        val tips = card()
        tips.addView(label("ก่อนใช้งานใน MT5", 15f, TXT, true), lp(6))
        val tipText = "✔ แท่งขึ้น = เขียวสด (0,255,0)  แท่งลง = แดงสด (255,0,0)  พื้นหลังดำ\n" +
            "✔ ปิดเส้น Bid/Ask กับ Grid และลบกล่อง OB/FVG ของอินดิเคเตอร์อื่น\n" +
            "✔ ใช้แนวตั้ง ซูมให้แท่งมีช่องว่าง ล็อก Timeframe\n" +
            "✔ กดเริ่ม → สลับไป MT5 → ทิ้งจอนิ่ง 1-2 วินาที เส้นจะขึ้นเอง"
        tips.addView(label(tipText, 13f, MUTED, false).apply { setLineSpacing(0f, 1.25f) }, lp(0))
        root.addView(tips, lp())

        // error ล่าสุด (ถ้ามี)
        val crash = sp.getString("crash", null)
        if (crash != null) {
            val cc = card()
            cc.addView(label("แอปปิดเองครั้งล่าสุด (ส่งข้อความนี้ให้ช่วยแก้)", 13f, RED, true), lp(6))
            cc.addView(label(crash, 10f, MUTED, false).apply { setTextIsSelectable(true) }, lp(8))
            cc.addView(chip("ล้างข้อความ") { sp.edit().remove("crash").apply(); cc.visibility = View.GONE })
            root.addView(cc, lp())
        }

        root.addView(label("ตัวช่วยดูกราฟเท่านั้น ไม่ใช่คำแนะนำการซื้อขาย · ไม่ส่งคำสั่งเทรด", 11f, MUTED, false).apply {
            gravity = Gravity.CENTER
        }, lp(0))

        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })
        refresh()
    }

    private fun openMt5() {
        for (p in listOf("net.metaquotes.metatrader5", "net.metaquotes.metatrader4")) {
            val li = packageManager.getLaunchIntentForPackage(p)
            if (li != null) { startActivity(li); return }
        }
        Toast.makeText(this, "ไม่พบแอป MetaTrader ในเครื่อง — เปิดเองได้เลย", Toast.LENGTH_LONG).show()
    }

    private fun refresh() {
        val on = CaptureService.active
        statusTv?.text = if (on) "กำลังทำงาน — สลับไปดู MT5 ได้เลย" else "หยุดอยู่"
        (dot?.background as? GradientDrawable)?.setColor(if (on) TEAL else MUTED)
        mainBtn?.text = if (on) "หยุดการทำงาน" else "เริ่มทำงาน"
        mainBtn?.background = if (on) rounded(RED, 16)
            else GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(TEAL, BLUE)).apply { cornerRadius = dp(16).toFloat() }
    }

    private fun onMain() {
        if (CaptureService.active) {
            stopService(Intent(this, CaptureService::class.java))
            ui.postDelayed({ refresh() }, 500)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "อนุญาต 'แสดงทับแอปอื่น' แล้วกดเริ่มอีกครั้ง", Toast.LENGTH_LONG).show()
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        capture.launch(mpm.createScreenCaptureIntent())
    }

    private val poll = object : Runnable { override fun run() { refresh(); ui.postDelayed(this, 1000) } }
    override fun onResume() { super.onResume(); ui.post(poll) }
    override fun onPause() { super.onPause(); ui.removeCallbacks(poll) }
}
