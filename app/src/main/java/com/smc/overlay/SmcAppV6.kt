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
import android.view.MotionEvent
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

data class Liq(val kind: String, val level: Double, val from: Int, val to: Int, val swept: Boolean, val sweepAt: Int)

object Sess {
    /** ช่วงตลาดโดยประมาณ (UTC): เอเชีย 00-09, ลอนดอน 07-16, นิวยอร์ก 12-21 */
    fun now(): String {
        val h = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.HOUR_OF_DAY)
        val parts = ArrayList<String>()
        if (h in 0..8) parts.add("เอเชีย")
        if (h in 7..15) parts.add("ลอนดอน")
        if (h in 12..20) parts.add("นิวยอร์ก")
        if (parts.isEmpty()) return "นอกช่วงหลัก (เงียบ)"
        return parts.joinToString("+") + (if (parts.size >= 2) " (ทับซ้อน แรง)" else "")
    }
}

object Theme {
    /** fvg, ob, dm, sp, mss, cisd, bos */
    fun pal(i: Int): IntArray = when (i) {
        1 -> intArrayOf(0xFFFF00FF.toInt(), 0xFFFFFF00.toInt(), 0xFF00FFFF.toInt(), 0xFFFF6A00.toInt(), 0xFFFFA500.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt())
        2 -> intArrayOf(0xFFC4A7FF.toInt(), 0xFFFFE08A.toInt(), 0xFF9AD8FF.toInt(), 0xFFFFB38A.toInt(), 0xFFFFE08A.toInt(), 0xFFFFA8E8.toInt(), 0xFF9AF0FF.toInt())
        3 -> intArrayOf(0xFFBBBBBB.toInt(), 0xFFFFFFFF.toInt(), 0xFFDDDDDD.toInt(), 0xFF999999.toInt(), 0xFFFFFFFF.toInt(), 0xFFCCCCCC.toInt(), 0xFFEEEEEE.toInt())
        else -> intArrayOf(0xFFB464FF.toInt(), 0xFFFFC800.toInt(), 0xFF00AAFF.toInt(), 0xFFFF8C00.toInt(), 0xFFFFD600.toInt(), 0xFFFF40FF.toInt(), 0xFF00E5FF.toInt())
    }
    val names = listOf("ปกติ", "สว่างจัด", "พาสเทล", "ขาวเทา")
}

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
        var prevDir = 0   // ทิศแท่งก่อนหน้า: ขึ้นติดกันถือเป็นชุดเดียว เริ่มชุดใหม่เมื่อสีเปลี่ยน
        for (i in 0 until m) {
            val b = bars[i]
            if (!bearOpen.isNaN() && i - bearI > 30) bearOpen = Double.NaN
            if (!bullOpen.isNaN() && i - bullI > 30) bullOpen = Double.NaN
            if (b.c < b.o) {
                if (!bullOpen.isNaN() && b.c < bullOpen) {
                    out += Signal("CISD", false, bullOpen, bullI, i)
                    bullOpen = Double.NaN
                    if (prevDir != -1 || bearOpen.isNaN()) { bearOpen = b.o; bearI = i }
                } else if (prevDir != -1) { bearOpen = b.o; bearI = i }
                prevDir = -1
            } else if (b.c > b.o) {
                if (!bearOpen.isNaN() && b.c > bearOpen) {
                    out += Signal("CISD", true, bearOpen, bearI, i)
                    bearOpen = Double.NaN
                    if (prevDir != 1 || bullOpen.isNaN()) { bullOpen = b.o; bullI = i }
                } else if (prevDir != 1) { bullOpen = b.o; bullI = i }
                prevDir = 1
            } else prevDir = 0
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

    /** Equal High / Equal Low (สภาพคล่อง) และการกวาด (ไส้ทะลุแล้วปิดกลับ) */
    fun liquidity(bars: List<Bar>, n: Int): List<Liq> {
        val out = ArrayList<Liq>()
        val m = bars.size - 1
        if (m < 2 * n + 6) return out
        var avg = 0.0
        for (i in 0 until m) avg += bars[i].h - bars[i].l
        avg /= m
        if (avg <= 0.0) return out
        val tol = avg * 0.15
        val hi = ArrayList<Int>(); val lo = ArrayList<Int>()
        for (p in n until m - n) {
            var isH = true; var isL = true
            for (k in 1..n) {
                if (bars[p].h <= bars[p - k].h || bars[p].h <= bars[p + k].h) isH = false
                if (bars[p].l >= bars[p - k].l || bars[p].l >= bars[p + k].l) isL = false
            }
            if (isH) hi.add(p)
            if (isL) lo.add(p)
        }
        fun scan(idx: List<Int>, high: Boolean) {
            for (t in 1 until idx.size) {
                val a = idx[t - 1]; val b = idx[t]
                if (b - a < 3) continue
                val va = if (high) bars[a].h else bars[a].l
                val vb = if (high) bars[b].h else bars[b].l
                if (Math.abs(va - vb) > tol) continue
                val level = if (high) maxOf(va, vb) else minOf(va, vb)
                var swept = false; var at = -1; var broken = false
                for (q in b + 1..m) {
                    if (high) {
                        if (bars[q].c > level) { broken = true; break }
                        if (bars[q].h > level) { swept = true; at = q; break }
                    } else {
                        if (bars[q].c < level) { broken = true; break }
                        if (bars[q].l < level) { swept = true; at = q; break }
                    }
                }
                if (!broken) out.add(Liq(if (high) "EQH" else "EQL", level, a, b, swept, at))
            }
        }
        scan(hi, true); scan(lo, false)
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
    @Volatile var bullC = 0
    @Volatile var bearC = 0   // 0 = ใช้ค่าเริ่มต้น (เขียวสด/แดงสด)
    fun setColors(b: Int, r: Int) {
        if (b != 0 && r != 0) { bullC = b or 0xFF000000.toInt(); bearC = r or 0xFF000000.toInt() } else { bullC = 0; bearC = 0 }
    }
    private fun near(p: Int, c: Int) =
        Math.abs(Color.red(p) - Color.red(c)) + Math.abs(Color.green(p) - Color.green(c)) + Math.abs(Color.blue(p) - Color.blue(c)) <= 110

    private fun kind(p: Int): Int {
        val bc = bullC; val rc = bearC
        if (bc != 0 && rc != 0) return when { near(p, bc) -> 1; near(p, rc) -> -1; else -> 0 }
        return legacyKind(p)
    }

    private fun legacyKind(p: Int): Int {
        val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
        return when {
            g > 150 && r < 110 && b < 110 -> 1
            r > 170 && g < 90 && b < 90 -> -1
            else -> 0
        }
    }

    fun candles(bmp: Bitmap, ignore: Rect? = null): List<Candle> {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val kd = IntArray(w * h)
        for (i in px.indices) kd[i] = kind(px[i])
        if (ignore != null) {   // แดนบอด: พื้นที่ที่ไม่ให้อ่านแท่ง
            val bx0 = ignore.left.coerceIn(0, w); val bx1 = ignore.right.coerceIn(0, w)
            val by0 = ignore.top.coerceIn(0, h); val by1 = ignore.bottom.coerceIn(0, h)
            for (y in by0 until by1) for (x in bx0 until bx1) kd[y * w + x] = 0
        }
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
    fun signature(bmp: Bitmap, rx0: Int, ry0: Int, rx1: Int, ry1: Int, ig: Rect? = null): IntArray {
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
                    val skip = (x >= rx0 && x <= rx1 && y >= ry0 && y <= ry1) || (ig != null && x >= ig.left && x <= ig.right && y >= ig.top && y <= ig.bottom)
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


    data class Calib(val top: Float, val bottom: Float, val axisX: Float, val bars: Int,
                     val bullPx: Int, val bearPx: Int, val colors: List<Int>, val bullC: Int, val bearC: Int)

    /** อ่านภาพแคปหน้าจอ MT5 (เต็มจอ ไม่ครอป) แล้วหาขอบบน/ล่าง/จุดเริ่มแกนราคา + เช็กสีแท่ง */
    fun calibrate(bmp: Bitmap): Calib? {
        val w = bmp.width; val h = bmp.height
        val x0 = (w * 0.55f).toInt()
        val strip = Bitmap.createBitmap(bmp, x0, 0, w - x0, h)
        val sc = 2
        val big = Bitmap.createScaledBitmap(strip, strip.width * sc, strip.height * sc, true)
        val res = Tasks.await(recognizer.process(InputImage.fromBitmap(big, 0)))
        val num = Regex("^\\d{3,7}(\\.\\d{1,5})?$")
        val ys = ArrayList<Double>(); val ps = ArrayList<Double>(); val xs = ArrayList<Double>()
        for (blk in res.textBlocks) for (ln in blk.lines) {
            val t = ln.text.replace(",", "").replace(" ", "")
            if (!num.matches(t)) continue
            val bx = ln.boundingBox ?: continue
            ys.add(bx.centerY().toDouble() / sc); ps.add(t.toDouble()); xs.add(bx.left.toDouble() / sc + x0)
        }
        // ตัดค่าที่ไม่อยู่ในเส้นแกนราคา (ป้ายราคาปัจจุบัน, ยอดเงินด้านล่าง ฯลฯ) ทีละตัว
        val idx = ys.indices.toMutableList()
        while (idx.size >= 4) {
            val f = fit(idx.map { ys[it] }, idx.map { ps[it] }) ?: return null
            var worst = idx[0]; var wr = -1.0
            for (i in idx) {
                val r = Math.abs(ps[i] - f.price(ys[i])) / Math.abs(f.a)
                if (r > wr) { wr = r; worst = i }
            }
            if (wr <= 8.0) break
            idx.remove(worst)
        }
        if (idx.size < 4) return null
        val ky = idx.map { ys[it] }.sorted()
        val gaps = ky.zipWithNext { a, b -> b - a }.sorted()
        val gap = gaps[gaps.size / 2]
        val top = ((ky.first() - gap * 0.5) / h).coerceIn(0.0, 0.9)
        val bottom = ((ky.last() + gap * 0.9) / h).coerceIn(top + 0.1, 1.0)
        val left = idx.map { xs[it] }.minOrNull()!! - 5
        val axisX = (left / w).coerceIn(0.3, 0.99)

        val ct = (top * h).toInt().coerceIn(0, h - 2)
        val cb = (bottom * h).toInt().coerceIn(ct + 2, h)
        val ax = left.toInt().coerceIn(2, w)
        val chart = Bitmap.createBitmap(bmp, 0, ct, ax, cb - ct)
        val px = IntArray(chart.width * chart.height); chart.getPixels(px, 0, chart.width, 0, 0, chart.width, chart.height)
        var bu = 0; var be = 0
        val hist = HashMap<Int, LongArray>()
        var i = 0
        while (i < px.size) {
            val p = px[i]
            val k = legacyKind(p)
            if (k == 1) bu++ else if (k == -1) be++
            val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
            if (mx - mn >= 70 && mx >= 120) {
                val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                val a = hist.getOrPut(key) { LongArray(4) }
                a[0]++; a[1] += r.toLong(); a[2] += g.toLong(); a[3] += b.toLong()
            }
            i += 2
        }
        val colors = ArrayList<Int>()
        for (a in hist.values.sortedByDescending { it[0] }) {
            val c = Color.rgb((a[1] / a[0]).toInt(), (a[2] / a[0]).toInt(), (a[3] / a[0]).toInt())
            val far = colors.all {
                Math.abs(Color.red(it) - Color.red(c)) + Math.abs(Color.green(it) - Color.green(c)) + Math.abs(Color.blue(it) - Color.blue(c)) > 150
            }
            if (far) colors.add(c)
            if (colors.size == 2) break
        }
        // สีแท่งไม่ใช่เขียวสด/แดงสด → ใช้สีที่พบในภาพ (เขียว/ฟ้า = แท่งขึ้น, แดง/ชมพู/ส้ม = แท่งลง)
        var bc = 0; var rc = 0
        if (!(bu >= 40 && be >= 40) && colors.size == 2) {
            val h0 = FloatArray(3); val h1 = FloatArray(3)
            Color.colorToHSV(colors[0], h0); Color.colorToHSV(colors[1], h1)
            fun isBull(h: Float) = h >= 75f && h <= 200f
            fun isBear(h: Float) = h < 35f || h >= 300f
            if (isBull(h0[0]) && isBear(h1[0])) { bc = colors[0]; rc = colors[1] }
            else if (isBull(h1[0]) && isBear(h0[0])) { bc = colors[1]; rc = colors[0] }
        }
        setColors(bc, rc)
        val bars = candles(chart).size
        return Calib(top.toFloat(), bottom.toFloat(), axisX.toFloat(), bars, bu, be, colors, bullC, bearC)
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

    private var fillAlpha = 0x24
    fun setTheme(alpha: Int, scale: Float) {
        fillAlpha = alpha.coerceIn(8, 160)
        txt.textSize = 34f * scale; small.textSize = 24f * scale
    }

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
            fill.color = (b.color and 0x00FFFFFF) or (fillAlpha shl 24)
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
        if (status.isNotEmpty()) {
            val keep = txt.textSize
            txt.textSize = 34f; txt.color = Color.WHITE
            val sw = txt.measureText(status)
            c.drawRect(8f, 60f, sw + 24f, 112f, bg)
            c.drawText(status, 16f, 98f, txt)
            txt.textSize = keep
        }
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
    private lateinit var sp: android.content.SharedPreferences
    private var lastSigKey = ""; private var lastZoneKey = ""; private var lastLiqKey = ""
    private var firstRun = true
    private var drawnAt = 0L
    private var lastSave = 0L
    private var bar: View? = null
    private var showAll = true; private var showZones = true; private var showDash = true
    private var lastItems: List<Item> = emptyList(); private var lastBoxes: List<Box> = emptyList()
    private var lastDash: Dash? = null; private var lastClip: RectF? = null; private var lastStatus = ""

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        CrashLog.install(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("smc", "SMC Overlay", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("smc_alert", "แจ้งเตือนสัญญาณ", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val n = Notification.Builder(this, "smc").setContentTitle("SMC Overlay กำลังทำงาน")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        if (running) return START_NOT_STICKY
        Memory.bars.clear(); Memory.delta = 0.0; loadMem()
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        Vision.setColors(sp.getInt("c_bull", 0), sp.getInt("c_bear", 0))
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
        overlay!!.setTheme((sp.getFloat("th_alpha", .14f) * 255).toInt(), sp.getFloat("th_scale", 1f))
        wm.addView(overlay, lp)
        if (sp.getBoolean("f_bar", true)) { try { buildBar() } catch (e: Throwable) { } }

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
        lastItems = items; lastBoxes = boxes; lastDash = dash; lastClip = clip; lastStatus = s
        render()
    }

    private fun render() {
        val a = showAll; val z = showZones; val d = showDash
        val it = lastItems; val bx = lastBoxes; val ds = lastDash; val cl = lastClip; val st = lastStatus
        main.post { overlay?.set(if (a) it else emptyList(), if (a && z) bx else emptyList(), if (a && d) ds else null, cl, if (a) st else "") }
    }

    /** ปุ่มลอย: SMC (เปิด/ปิดทั้งหมด) · โซน · แผง ลากย้ายได้ที่แถบ ≡ */
    private fun buildBar() {
        val d = resources.displayMetrics.density
        fun btn(t: String, on: () -> Boolean, tg: () -> Unit): TextView {
            val tv = TextView(this)
            tv.text = t; tv.textSize = 11f; tv.setTextColor(Color.WHITE); tv.typeface = Typeface.DEFAULT_BOLD
            tv.gravity = Gravity.CENTER
            tv.setPadding((9 * d).toInt(), (7 * d).toInt(), (9 * d).toInt(), (7 * d).toInt())
            tv.alpha = if (on()) 1f else 0.35f
            tv.setOnClickListener { tg(); tv.alpha = if (on()) 1f else 0.35f; render() }
            return tv
        }
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.background = GradientDrawable().apply { setColor(0xD9141A22.toInt()); cornerRadius = 14 * d }
        val grip = TextView(this)
        grip.text = "≡"; grip.textSize = 16f; grip.setTextColor(0xFF9AA5B4.toInt()); grip.gravity = Gravity.CENTER
        grip.setPadding(0, (3 * d).toInt(), 0, (1 * d).toInt())
        col.addView(grip)
        col.addView(btn("SMC", { showAll }, { showAll = !showAll }))
        col.addView(btn("โซน", { showZones }, { showZones = !showZones }))
        col.addView(btn("แผง", { showDash }, { showDash = !showDash }))
        val lp = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 0; lp.y = (H * 0.30f).toInt()
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        grip.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                    try { wm.updateViewLayout(col, lp) } catch (_: Throwable) { }
                }
            }
            true
        }
        wm.addView(col, lp); bar = col
    }

    private fun blindOn() = sp.getBoolean("f_blind", false)
    private fun blindRect(ct: Int): Rect? {
        if (!blindOn()) return null
        val x0 = (W * sp.getFloat("bl_x0", 0f)).toInt(); val x1 = (W * sp.getFloat("bl_x1", .35f)).toInt()
        val y0 = (H * sp.getFloat("bl_y0", .10f)).toInt() - ct; val y1 = (H * sp.getFloat("bl_y1", .20f)).toInt() - ct
        return Rect(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1))
    }
    private fun blindBox(): List<Box> {
        if (!blindOn()) return emptyList()
        val x0 = W * sp.getFloat("bl_x0", 0f); val x1 = W * sp.getFloat("bl_x1", .35f)
        val y0 = H * sp.getFloat("bl_y0", .10f); val y1 = H * sp.getFloat("bl_y1", .20f)
        return listOf(Box(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1), "แดนบอด", 0xFF9CA3AF.toInt()))
    }

    private fun alert(title: String, text: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            val n = Notification.Builder(this, "smc_alert").setContentTitle(title).setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setAutoCancel(true).build()
            nm.notify(100 + (System.currentTimeMillis() % 100000).toInt(), n)
        } catch (e: Throwable) { }
    }

    private val memFile by lazy { java.io.File(filesDir, "memory.csv") }

    private fun saveMem() {
        try {
            val sb = StringBuilder()
            sb.append(System.currentTimeMillis()).append('\n')
            for (b in Memory.bars) sb.append(b.o).append(',').append(b.h).append(',').append(b.l).append(',').append(b.c).append('\n')
            memFile.writeText(sb.toString())
        } catch (e: Throwable) { }
    }

    private fun loadMem() {
        try {
            if (!memFile.exists()) return
            val ln = memFile.readLines()
            val ts = ln.firstOrNull()?.toLongOrNull() ?: return
            if (System.currentTimeMillis() - ts > 24L * 3600 * 1000) return
            for (l in ln.drop(1)) {
                val q = l.split(',')
                if (q.size == 4) Memory.bars.add(MBar(q[0].toDouble(), q[1].toDouble(), q[2].toDouble(), q[3].toDouble()))
            }
        } catch (e: Throwable) { Memory.bars.clear() }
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

    private val dashLines = 13
    private fun dashW() = W * 0.40f
    private fun dashH() = dashLines * 38f + 16f

    private fun step() {
        val refSec = sp.getInt("refresh", 20)
        if (drawn && refSec > 0 && SystemClock.elapsedRealtime() - drawnAt > refSec * 1000L) {
            drawn = false; stable = 0; lastSig = null
            show("SMC: กำลังอัปเดต…")
            return
        }
        val img = reader?.acquireLatestImage()
        if (img == null) {
            stable++                       // ไม่มีเฟรมใหม่ = จอนิ่ง
        } else {
            val full = toBitmap(img)
            val ct = (H * top).toInt(); val cb = (H * bottom).toInt(); val ax = (W * axisX).toInt()
            val dx1 = ax - 8; val dx0 = (dx1 - dashW()).toInt()
            val sig = Vision.signature(Bitmap.createBitmap(full, 0, ct, ax, cb - ct), dx0, 8, dx1, 8 + dashH().toInt(), blindRect(ct))
            val prev = lastSig
            // เพิ่งวาดเสร็จ: ใช้จอที่มีโอเวอร์เลย์แล้วเป็นตัวเทียบใหม่
            if (drawn && SystemClock.elapsedRealtime() - drawnAt < 1500) { lastSig = sig; lastFull = full; return }
            val moved = prev == null || diff(sig, prev) > 0.06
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

        val cs = Vision.candles(chart, blindRect(ct))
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
        val pal = Theme.pal(sp.getInt("th_theme", 0))
        val htf = sp.getInt("htf_dir", 0)
        val htfName = sp.getString("htf_name", "H1") ?: "H1"
        val gray2 = 0xFF9CA3AF.toInt()
        val items = ArrayList<Item>()
        for (sg in sigs) {
            val aligned = htf == 0 || sg.bull == (htf > 0)
            val col = if (!aligned) gray2 else when (sg.type) { "MSS" -> pal[4]; "CISD" -> pal[5]; else -> pal[6] }
            items.add(Item(xOf(sg.from), xOf(sg.to), yOf(sg.level),
                sg.type + " " + (if (sg.bull) "▲" else "▼") + (if (aligned) "" else " สวน"), col))
        }
        // สภาพคล่อง Equal High/Low และการกวาด
        val liqs = if (sp.getBoolean("f_liq", true)) Signals.liquidity(bars, swing).filter {
            it.level > visLo && it.level < visHi && (!it.swept || it.sweepAt >= bars.size - 40)
        }.sortedBy { it.to }.takeLast(4) else emptyList()
        for (q in liqs) {
            val col = if (q.kind == "EQH") 0xFFFF9AA2.toInt() else 0xFF9AE6B4.toInt()
            items.add(Item(xOf(q.from), if (q.swept) xOf(q.sweepAt) else rightX, yOf(q.level),
                q.kind + (if (q.swept) " ⚡กวาด" else ""), col))
        }
        val colFvg = pal[0]; val colOb = pal[1]; val colDm = pal[2]; val colSp = pal[3]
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
        val dirT = if (htf != 0) htf else inf.trend
        val bias = when {
            dirT == 1 && pct < 50 -> "แผน: รอซื้อที่ DM/OB"
            dirT == 1 -> "แผน: รอย่อ ไม่ไล่ซื้อ"
            dirT == -1 && pct >= 50 -> "แผน: รอขายที่ SP/OB"
            dirT == -1 -> "แผน: รอเด้ง ไม่ไล่ขาย"
            else -> "แผน: รอโครงสร้างชัด"
        }
        // เครื่องคิดขนาดไม้ (SL ที่ขอบโซนใกล้สุดตามทิศ)
        var calcTxt: String? = null
        if (sp.getBoolean("f_calc", false)) {
            val cap = sp.getFloat("calc_cap", 0f).toDouble()
            val rk = sp.getFloat("calc_risk", 1f).toDouble()
            val cv = sp.getFloat("calc_val", 100f).toDouble()
            if (cap > 0 && rk > 0 && cv > 0) {
                if (dirT == 0) calcTxt = "ไม้: รอทิศทางชัด"
                else {
                    val cand = if (dirT > 0) zs.filter { it.bull && it.bottom < price }.maxByOrNull { it.top }
                        else zs.filter { !it.bull && it.top > price }.minByOrNull { it.bottom }
                    if (cand == null) calcTxt = "ไม้: ไม่มีโซนรองรับ"
                    else {
                        val buf = (inf.hi - inf.lo) * 0.02
                        val sl = if (dirT > 0) cand.bottom - buf else cand.top + buf
                        val dist = Math.abs(price - sl)
                        val riskAmt = cap * rk / 100.0
                        val lot = if (dist > 0) Math.floor(riskAmt / (dist * cv) * 100.0) / 100.0 else 0.0
                        calcTxt = (if (dirT > 0) "ซื้อ " else "ขาย ") + String.format(java.util.Locale.US, "%.2f", lot) +
                            " ล็อต · SL " + f(sl) + " (เสี่ยง " + riskAmt.toInt() + ")"
                    }
                }
            }
        }
        val amber = 0xFFFBBF24.toInt()
        val lines = ArrayList<Pair<String, Int>>()
        lines.add("SMC · " + trendTxt to trendCol)
        lines.add(lastTxt to gray)
        lines.add("ราคา " + f(price) + " · " + zoneTxt to gray)
        lines.add("ช่วง " + f(inf.lo) + " – " + f(inf.hi) to gray)
        lines.add("FVG ▲" + fb + " ▼" + fs to colFvg)
        lines.add("OB " + near("OB") to colOb)
        lines.add("DM " + near("DM") to colDm)
        lines.add("SP " + near("SP") to colSp)
        lines.add(bias to trendCol)
        if (htf != 0) {
            val al = last != null && last.bull == (htf > 0)
            val ht = htfName + (if (htf > 0) " ▲ ขึ้น" else " ▼ ลง") +
                (if (last == null) "" else if (al) " · ล่าสุดตรงทิศ ✔" else " · ล่าสุดสวนทาง ⚠")
            lines.add(ht to (if (last == null || al) up else amber))
        }
        if (sp.getBoolean("f_sess", true)) lines.add("ช่วง: " + Sess.now() to gray)
        val ctxt = calcTxt
        if (ctxt != null) lines.add(ctxt to amber)
        lines.add("ประวัติ " + bars.size + " แท่ง · แกน ±" + String.format(java.util.Locale.US, "%.1f", axis.err) + "px" to gray)
        val dx = ax - 8f - dashW()
        val dash = if (fDash) Dash(dx, ct + 8f, dashW(), lines) else null
        val clipR = RectF(0f, ct.toFloat(), rightX, cb.toFloat())
        if (sp.getBoolean("f_alert", true)) {
            val newest = all.lastOrNull { it.to >= bars.size - 4 }
            val sk = if (newest == null) "" else newest.type + newest.bull + Math.round(newest.level * 100)
            if (sk != lastSigKey) {
                if (!firstRun && newest != null) alert("MT5Z: " + newest.type + (if (newest.bull) " ▲" else " ▼"),
                    "ระดับ " + f(newest.level) + (if (htf != 0 && newest.bull != (htf > 0)) " · สวนเทรนด์ " + htfName else ""))
                lastSigKey = sk
            }
            val inZone = zs.firstOrNull { price >= it.bottom && price <= it.top }
            val zk = if (inZone == null) "" else inZone.kind + inZone.bull + Math.round(inZone.top * 100)
            if (zk != lastZoneKey) {
                if (!firstRun && inZone != null) alert("MT5Z: ราคาเข้าโซน " + inZone.kind + (if (inZone.bull) "▲" else "▼"),
                    f(inZone.bottom) + " - " + f(inZone.top))
                lastZoneKey = zk
            }
            val sw = liqs.lastOrNull { it.swept && it.sweepAt >= bars.size - 3 }
            val lk = if (sw == null) "" else sw.kind + Math.round(sw.level * 100)
            if (lk != lastLiqKey) {
                if (!firstRun && sw != null) alert("MT5Z: กวาดสภาพคล่อง " + sw.kind, "ระดับ " + f(sw.level))
                lastLiqKey = lk
            }
        }
        firstRun = false
        val ta = (sp.getFloat("th_alpha", .14f) * 255).toInt(); val ts = sp.getFloat("th_scale", 1f)
        main.post { overlay?.setTheme(ta, ts) }
        show(items, boxes + blindBox(), dash, clipR, "SMC: ${cs.size} แท่ง · ${zs.size} โซน · ${sigs.size} สัญญาณ")
        drawn = true; stable = 0; drawnAt = SystemClock.elapsedRealtime()
        if (drawnAt - lastSave > 15000) { saveMem(); lastSave = drawnAt }
    }
    override fun onDestroy() {
        running = false
        active = false
        saveMem()
        bar?.let { try { wm.removeView(it) } catch (_: Exception) { } }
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
    private var calibTv: TextView? = null
    private val DEV_NAME = "MT5Z"   // <-- ใส่ชื่อเจ้าของ/ผู้พัฒนาที่ต้องการแสดงในแอป
    private val LINE_URL = "https://line.me/R/ti/g/XFVAfwN-Nz"
    private val FB_URL = "https://www.facebook.com/share/18sAoBQC3s/"
    private val pick = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) calibrateFrom(uri) }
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

    private fun setSeekKey(key: String, v: Int) { for (sb in seeks) if (sb.tag == key) sb.progress = v }

    private var colorTv: TextView? = null
    private fun colorRefresh() {
        val b = sp.getInt("c_bull", 0); val r = sp.getInt("c_bear", 0)
        colorTv?.text = if (b == 0 || r == 0) "สีแท่งที่ใช้: มาตรฐาน (เขียวสด/แดงสด)" else "สีแท่งที่ใช้: ขึ้น " + hex(b) + " · ลง " + hex(r)
    }

    private fun numField(parent: LinearLayout, title: String, key: String, def: Float): EditText {
        parent.addView(label(title, 13f, MUTED, false), lp(2))
        val e = EditText(this)
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        e.setText((if (sp.contains(key)) sp.getFloat(key, def) else def).toString())
        e.setTextColor(TXT); e.textSize = 15f; e.background = rounded(0xFF1E2833.toInt(), 10, LINE)
        e.setPadding(dp(12), dp(8), dp(12), dp(8))
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(t: android.text.Editable?) {
                val v = t?.toString()?.toFloatOrNull()
                if (v != null) sp.edit().putFloat(key, v).apply()
            }
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        parent.addView(e, lp(8))
        return e
    }

    private fun setSeeks(top: Int, bottom: Int, axisX: Int) {
        for (sb in seeks) when (sb.tag) {
            "top" -> sb.progress = top
            "bottom" -> sb.progress = bottom
            "axisX" -> sb.progress = axisX
        }
    }


    private fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)

    private fun copyText(t: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("color", t))
        Toast.makeText(this, "คัดลอกแล้ว: $t", Toast.LENGTH_SHORT).show()
    }

    private fun openUrl(u: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
        catch (e: Throwable) { Toast.makeText(this, "เปิดลิงก์ไม่ได้", Toast.LENGTH_SHORT).show() }
    }

    private fun colorRow(parent: LinearLayout, name: String, c: Int, rgb: String) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val sw = View(this).apply { background = rounded(c or 0xFF000000.toInt(), 8, LINE) }
        row.addView(sw, LinearLayout.LayoutParams(dp(30), dp(30)))
        val t = label(name + "\n" + hex(c) + "  ·  RGB " + rgb, 13f, TXT, false).apply { setPadding(dp(12), 0, dp(8), 0) }
        row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(chip("คัดลอก") { copyText(hex(c).substring(1)) })
        parent.addView(row, lp(8))
    }

    /** อ่านภาพแคปจอ MT5 แล้วตั้งค่าพื้นที่ชาร์ตให้อัตโนมัติ */
    private fun calibrateFrom(uri: Uri) {
        calibTv?.text = "กำลังอ่านภาพ…"; calibTv?.setTextColor(MUTED)
        Thread {
            var msg = ""; var ok = false
            try {
                val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                if (bmp == null) msg = "เปิดภาพไม่ได้"
                else {
                    val c = Vision.calibrate(bmp)
                    if (c == null) msg = "อ่านแกนราคาไม่ได้ — ใช้ภาพแคปเต็มจอที่เห็นตัวเลขราคาด้านขวาชัดๆ (ไม่ครอป)"
                    else {
                        val t = Math.round(c.top * 100).coerceIn(5, 40)
                        val b = Math.round(c.bottom * 100).coerceIn(60, 95)
                        val a = Math.round(c.axisX * 100).coerceIn(60, 95)
                        ui.post { setSeeks(t, b, a) }
                        sp.edit().putInt("c_bull", c.bullC).putInt("c_bear", c.bearC).apply()
                        val stdOk = c.bullPx >= 40 && c.bearPx >= 40
                        val colorOk = stdOk || c.bullC != 0
                        val sb = StringBuilder()
                        sb.append("✔ ตั้งค่าแล้ว: ขอบบน $t%  ขอบล่าง $b%  แกนราคา $a%\n")
                        sb.append(if (c.bars >= 12) "✔ อ่านแท่งได้ ${c.bars} แท่ง\n"
                            else "⚠ อ่านแท่งได้ ${c.bars} แท่ง (น้อยไป — ซูมออกให้เห็นแท่งเยอะขึ้น หรือเช็กสีแท่ง)\n")
                        if (stdOk) sb.append("✔ สีแท่งตรงมาตรฐาน (เขียวสด/แดงสด)")
                        else if (c.bullC != 0) sb.append("✔ ใช้สีแท่งจากภาพ: ขึ้น " + hex(c.bullC) + " · ลง " + hex(c.bearC) + " (ไม่ต้องเปลี่ยนสีใน MT5)")
                        else {
                            sb.append("⚠ สีแท่งยังไม่ตรง")
                            if (c.colors.isNotEmpty()) sb.append(" (พบ " + c.colors.joinToString(" , ") { hex(it) } + ")")
                            sb.append("\n→ ตั้งเป็นเขียวสด 00FF00 / แดงสด FF0000 ตามรหัสด้านล่าง แล้วแคปใหม่อีกครั้ง")
                        }
                        sb.append("\n(กดหยุดแล้วเริ่มใหม่เพื่อใช้ค่าใหม่)")
                        msg = sb.toString(); ok = colorOk && c.bars >= 12
                    }
                }
            } catch (e: Throwable) { msg = "ผิดพลาด: " + e.javaClass.simpleName + " " + (e.message ?: "") }
            ui.post { calibTv?.text = msg; calibTv?.setTextColor(if (ok) TEAL else 0xFFFBBF24.toInt()); colorRefresh() }
        }.start()
    }

    private fun toggleRow(parent: LinearLayout, title: String, key: String, def: Boolean = true) {
        val on = intArrayOf(android.R.attr.state_checked)
        val sw = Switch(this).apply {
            text = title; textSize = 14f; setTextColor(TXT); isChecked = sp.getBoolean(key, def)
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

        // ตั้งค่าอัตโนมัติจากภาพ
        val ac = card()
        ac.addView(label("ตั้งค่าอัตโนมัติจากภาพ", 15f, TXT, true), lp(2))
        ac.addView(label("แคปหน้าจอ MT5 (เต็มจอ ไม่ครอป ตอนยังไม่เปิดโอเวอร์เลย์) แล้วเลือกภาพ แอปจะหาขอบกราฟ แกนราคา และสีแท่ง (ถ้าไม่ใช่เขียวสด/แดงสด แอปจะใช้สีของคุณเองให้)", 12f, MUTED, false), lp(10))
        ac.addView(chip("เลือกภาพแคปจอ MT5") { pick.launch("image/*") }, lp(8))
        calibTv = label("", 13f, MUTED, false).apply { setLineSpacing(0f, 1.2f) }
        ac.addView(calibTv, lp(8))
        colorTv = label("", 12f, MUTED, false)
        colorRefresh()
        ac.addView(colorTv, lp(6))
        ac.addView(chip("ใช้สีมาตรฐาน (เขียวสด/แดงสด)") {
            sp.edit().putInt("c_bull", 0).putInt("c_bear", 0).apply(); Vision.setColors(0, 0); colorRefresh()
        }, lp(0))
        root.addView(ac, lp())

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

        // รหัสสี
        val cc2 = card()
        cc2.addView(label("รหัสสีที่ต้องตั้งใน MT5", 15f, TXT, true), lp(2))
        cc2.addView(label("ถ้าอยากใช้สีมาตรฐาน ตั้งทั้งตัวแท่งและขอบ/ไส้ตามนี้ (หรือแคปภาพให้แอปใช้สีของคุณเอง ไม่ต้องเปลี่ยนสีก็ได้)", 12f, MUTED, false), lp(10))
        colorRow(cc2, "แท่งขึ้น (เขียวสด)", 0x00FF00, "0, 255, 0")
        colorRow(cc2, "แท่งลง (แดงสด)", 0xFF0000, "255, 0, 0")
        colorRow(cc2, "พื้นหลัง (ดำ)", 0x000000, "0, 0, 0")
        root.addView(cc2, lp())

        // ฟีเจอร์
        val ft = card()
        ft.addView(label("ฟีเจอร์ที่แสดง", 15f, TXT, true), lp(6))
        toggleRow(ft, "BOS / MSS / CISD", "f_sig")
        toggleRow(ft, "FVG (ช่องว่างราคา)", "f_fvg")
        toggleRow(ft, "Order Block (OB)", "f_ob")
        toggleRow(ft, "Demand / Supply (DM / SP)", "f_dm")
        toggleRow(ft, "แดชบอร์ด (เทรนด์ · แผน)", "f_dash")
        toggleRow(ft, "เปิดแอป MT5 อัตโนมัติเมื่อกดเริ่ม", "f_mt5")
        toggleRow(ft, "แจ้งเตือน (สัญญาณใหม่ · เข้าโซน · กวาดสภาพคล่อง)", "f_alert")
        toggleRow(ft, "สภาพคล่อง EQH / EQL", "f_liq")
        toggleRow(ft, "ช่วงตลาด เอเชีย/ลอนดอน/นิวยอร์ก", "f_sess")
        toggleRow(ft, "ปุ่มลอย SMC / โซน / แผง (ลากย้ายได้)", "f_bar")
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

        // เทรนด์ TF ใหญ่
        val hc = card()
        hc.addView(label("เทรนด์ TF ใหญ่", 15f, TXT, true), lp(2))
        hc.addView(label("ดูเทรนด์ TF ใหญ่เอง แล้วบอกแอป แอปจะเทียบกับสัญญาณ และทำเครื่องหมาย \"สวน\" เมื่อสวนทาง", 12f, MUTED, false), lp(8))
        val htfTv = label("", 13f, TEAL, true)
        fun htfRefresh() {
            val d = sp.getInt("htf_dir", 0)
            htfTv.text = if (d == 0) "ตอนนี้: ปิดอยู่" else "ตอนนี้: " + (sp.getString("htf_name", "H1") ?: "H1") + (if (d > 0) " ▲ ขาขึ้น" else " ▼ ขาลง")
        }
        htfRefresh()
        hc.addView(htfTv, lp(8))
        val hr1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (nm in listOf("M15", "H1", "H4", "D1")) hr1.addView(chip(nm) { sp.edit().putString("htf_name", nm).apply(); htfRefresh() })
        hc.addView(hr1, lp(8))
        val hr2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hr2.addView(chip("ปิด") { sp.edit().putInt("htf_dir", 0).apply(); htfRefresh() })
        hr2.addView(chip("▲ ขึ้น") { sp.edit().putInt("htf_dir", 1).apply(); htfRefresh() })
        hr2.addView(chip("▼ ลง") { sp.edit().putInt("htf_dir", -1).apply(); htfRefresh() })
        hc.addView(hr2, lp(0))
        root.addView(hc, lp())

        // เครื่องคิดไม้
        val cc3 = card()
        cc3.addView(label("เครื่องคิดขนาดไม้", 15f, TXT, true), lp(2))
        cc3.addView(label("คิดจากทุน % ความเสี่ยง และระยะ SL ที่ขอบโซนใกล้สุดตามทิศ แสดงในแผง (เป็นตัวช่วยคำนวณ ไม่ใช่คำแนะนำ)", 12f, MUTED, false), lp(8))
        toggleRow(cc3, "เปิดเครื่องคิดไม้", "f_calc", false)
        numField(cc3, "ทุน (หน่วยเงินเดียวกับบัญชี)", "calc_cap", 0f)
        numField(cc3, "เสี่ยงต่อไม้ (%)", "calc_risk", 1f)
        val valEt = numField(cc3, "มูลค่าต่อ 1 ล็อต เมื่อราคาเคลื่อน 1.00", "calc_val", 100f)
        val pr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pr.addView(chip("ทอง 100") { valEt.setText("100.0") })
        pr.addView(chip("EURUSD 100000") { valEt.setText("100000.0") })
        pr.addView(chip("BTC 1") { valEt.setText("1.0") })
        cc3.addView(pr, lp(0))
        root.addView(cc3, lp())

        // แดนบอด
        val bl = card()
        bl.addView(label("แดนบอด (พื้นที่ที่ไม่ให้แอปอ่าน)", 15f, TXT, true), lp(2))
        bl.addView(label("ครอบส่วนที่ไม่อยากให้นับเป็นแท่ง เช่น แผงอินดิเคเตอร์อื่น ปุ่ม หรือข้อความสี จะมีกรอบเทาแสดงบนจอ มีผลรอบอัปเดตถัดไป", 12f, MUTED, false), lp(8))
        toggleRow(bl, "เปิดแดนบอด", "f_blind", false)
        slider(bl, "ซ้าย", "bl_x0", 0f, 0, 100)
        slider(bl, "บน", "bl_y0", 0.10f, 0, 100)
        slider(bl, "ขวา", "bl_x1", 0.35f, 0, 100)
        slider(bl, "ล่าง", "bl_y1", 0.20f, 0, 100)
        val bp = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun setBlind(a: Int, b: Int, c: Int, d: Int) { setSeekKey("bl_x0", a); setSeekKey("bl_y0", b); setSeekKey("bl_x1", c); setSeekKey("bl_y1", d) }
        bp.addView(chip("มุมบนซ้าย") { setBlind(0, 10, 40, 20) })
        bp.addView(chip("แถบบน") { setBlind(0, 5, 100, 15) })
        bp.addView(chip("มุมล่างซ้าย") { setBlind(0, 70, 35, 85) })
        bl.addView(bp, lp(0))
        root.addView(bl, lp())

        // ธีมโอเวอร์เลย์
        val th = card()
        th.addView(label("ธีมโอเวอร์เลย์", 15f, TXT, true), lp(2))
        th.addView(label("เลือกชุดสี ความโปร่งใสของโซน และขนาดตัวอักษร", 12f, MUTED, false), lp(8))
        val thTv = label("", 13f, TEAL, true)
        fun thRefresh() { thTv.text = "ธีมตอนนี้: " + Theme.names[sp.getInt("th_theme", 0).coerceIn(0, 3)] }
        thRefresh()
        th.addView(thTv, lp(8))
        val tr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, nm) in Theme.names.withIndex()) tr.addView(chip(nm) { sp.edit().putInt("th_theme", i).apply(); thRefresh() })
        th.addView(tr, lp(8))
        slider(th, "ความทึบของโซน", "th_alpha", 0.14f, 5, 60)
        slider(th, "ขนาดตัวอักษรบนกราฟ", "th_scale", 1.0f, 80, 160)
        root.addView(th, lp())

        // อัปเดต + ความจำ
        val rf = card()
        rf.addView(label("รอบอัปเดตและความจำโซน", 15f, TXT, true), lp(2))
        rf.addView(label("ทุกกี่วินาทีให้อ่านกราฟใหม่ (ช่วงอัปเดตโอเวอร์เลย์จะหายแวบหนึ่ง) แอปจำโซนไว้ในเครื่อง 24 ชม. เปิดใหม่ไม่ต้องเริ่มจากศูนย์", 12f, MUTED, false), lp(8))
        val rfTv = label("", 13f, TEAL, true)
        fun rfRefresh() { val v = sp.getInt("refresh", 20); rfTv.text = if (v == 0) "อัปเดตตอนจอเลื่อนเท่านั้น" else "อัปเดตทุก $v วินาที" }
        rfRefresh()
        rf.addView(rfTv, lp(8))
        val rr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in listOf(0, 10, 20, 30, 60)) rr.addView(chip(if (v == 0) "ปิด" else "$v วิ") { sp.edit().putInt("refresh", v).apply(); rfRefresh() })
        rf.addView(rr, lp(8))
        rf.addView(chip("ล้างความจำโซน") {
            try { java.io.File(filesDir, "memory.csv").delete() } catch (e: Throwable) { }
            Toast.makeText(this, "ล้างแล้ว (หยุดแล้วเริ่มใหม่เพื่อใช้ค่าว่าง)", Toast.LENGTH_SHORT).show()
        }, lp(0))
        root.addView(rf, lp())

        // วิธีใช้งาน
        val gd = card()
        gd.addView(label("วิธีใช้งานแอป", 15f, TXT, true), lp(8))
        val gt = "1. ตั้ง MT5: ปิด Grid และเส้น Bid/Ask, ใช้แนวตั้ง, ล็อก Timeframe, ซูมให้แท่งมีช่องว่าง สีแท่งใช้มาตรฐาน (รหัสด้านบน) หรือจะแคปภาพให้แอปใช้สีของคุณก็ได้\n\n" +
            "2. ตั้งค่าอัตโนมัติ: แคปหน้าจอ MT5 เต็มจอ (ตอนยังไม่กดเริ่ม) → \"เลือกภาพแคปจอ MT5\" → แอปตั้งขอบกราฟ แกนราคา และสีแท่งให้\n\n" +
            "3. กด \"เริ่มทำงาน\" → อนุญาต \"แสดงทับแอปอื่น\" (กดไม่ได้: ตั้งค่า → แอป → MT5Z → ⋮ → อนุญาตการตั้งค่าที่จำกัด) → เลือกจับภาพ \"ทั้งหน้าจอ\"\n\n" +
            "4. สลับไป MT5 ทิ้งจอนิ่ง 1-2 วินาที เส้นและโซนจะขึ้นเอง เลื่อน/ซูมแล้วรอให้นิ่งอีกครั้ง\n\n" +
            "5. ปุ่มลอยด้านข้าง: SMC = เปิด/ปิดทั้งหมด · โซน = ซ่อนกล่อง · แผง = ซ่อนแผงข้อมูล ลากย้ายที่แถบ ≡\n\n" +
            "6. ความหมาย: BOS ทะลุโครงสร้างตามเทรนด์ · MSS เปลี่ยนโครงสร้าง · CISD เปลี่ยนทิศการส่งราคา · FVG ช่องว่างราคา · OB Order Block · DM/SP โซนดีมานด์/ซัพพลาย · EQH/EQL แนวสภาพคล่อง (⚡กวาด = ไส้ทะลุแล้วปิดกลับ) · \"สวน\" = สัญญาณสวน TF ใหญ่\n\n" +
            "7. แจ้งเตือน: เด้งเมื่อมีสัญญาณใหม่ ราคาเข้าโซน หรือเกิดการกวาดสภาพคล่อง\n\n" +
            "8. ถ้าไม่ขึ้น: เช็กสีแท่ง, เลือกภาพแคปจอใหม่, ซูมออกให้เห็นแท่ง 20 แท่งขึ้นไป, ใช้แดนบอดกันส่วนที่รบกวน, ตั้งแบตเตอรี่ของแอปเป็น \"ไม่จำกัด\"\n\n" +
            "ไม่ใช้งานให้กดหยุด เพราะระหว่างทำงานแอปเห็นหน้าจอทั้งหมด · แอปเป็นตัวช่วยดูกราฟ ไม่ใช่คำแนะนำการซื้อขาย"
        gd.addView(label(gt, 13f, MUTED, false).apply { setLineSpacing(0f, 1.25f) }, lp(0))
        root.addView(gd, lp())

        // ผู้พัฒนา
        val dv = card()
        dv.addView(label("ผู้พัฒนา", 15f, TXT, true), lp(2))
        dv.addView(label(DEV_NAME, 18f, TEAL, true), lp(10))
        dv.addView(label("ติดตามข่าว อัปเดต และแจ้งปัญหาได้ที่กลุ่ม", 12f, MUTED, false), lp(8))
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        links.addView(chip("กลุ่ม LINE") { openUrl(LINE_URL) })
        links.addView(chip("Facebook") { openUrl(FB_URL) })
        dv.addView(links, lp(0))
        root.addView(dv, lp())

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
