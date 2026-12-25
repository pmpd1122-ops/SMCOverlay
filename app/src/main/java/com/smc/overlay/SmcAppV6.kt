package com.smc.overlay

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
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
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.view.HapticFeedbackConstants
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
                out += Signal(if (trend == -1) "CHoCH" else "BOS", true, hiP, hiI, i)
                trend = 1; hiP = Double.NaN
            } else if (!loP.isNaN() && c < loP) {
                out += Signal(if (trend == 1) "CHoCH" else "BOS", false, loP, loI, i)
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

    /** FVG / Order Block / Demand (DZ) / Supply (SZ) ที่ยังไม่ถูกทำลาย */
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

        // DZ / SZ: swing ที่ราคาพุ่งออกแรง (>= 1.5 เท่าของช่วงเฉลี่ย)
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
                    if (!broken) out.add(Zone("DZ", true, bodyTop, b.l, p))
                }
            }
            if (isH) {
                val bodyBot = minOf(b.o, b.c)
                var mn = b.l
                for (q in p + 1..end) mn = minOf(mn, bars[q].l)
                if (bodyBot - mn >= avg * 1.5) {
                    var broken = false
                    for (q in p + 1..m) if (bars[q].c > b.h) { broken = true; break }
                    if (!broken) out.add(Zone("SZ", false, b.h, bodyBot, p))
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
        // ลบเส้นประของออเดอร์/SL/TP: พิกเซลสีที่สั้นในแนวตั้งและเรียงยาวตามแนวนอน (แท่งและไส้ที่ตัดผ่านยังอยู่)
        val thinMax = maxOf(6, w / 100)
        val thin = BooleanArray(w * h)
        val thinRow = IntArray(h)
        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                val k = kd[y * w + x]
                var e = y
                while (e + 1 < h && kd[(e + 1) * w + x] == k) e++
                if (k != 0 && e - y + 1 <= thinMax) for (i in y..e) { thin[i * w + x] = true; thinRow[i]++ }
                y = e + 1
            }
        }
        for (y in 0 until h) if (thinRow[y] > w * 0.3) for (x in 0 until w) if (thin[y * w + x]) kd[y * w + x] = 0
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
            var lo = Int.MAX_VALUE; var hi = -1
            for (cx in x..x1) { lo = minOf(lo, mn[cx]); hi = maxOf(hi, mx[cx]) }
            // เอาเฉพาะช่วงต่อเนื่องที่ยาวที่สุด ตัดจุดสีหลงจากตัวหนังสือ/ป้ายบนกราฟ
            val gap = maxOf(8, h / 150)
            var top = Int.MAX_VALUE; var bot = -1
            var start = -1; var last = -1; var count = 0; var best = 0
            fun close() { if (count > best) { best = count; top = start; bot = last } }
            for (y in lo..hi) {
                if ((x..x1).none { kd[y * w + it] == k }) continue
                if (start < 0 || y - last > gap) { close(); start = y; count = 0 }
                last = y; count++
            }
            close()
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
data class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val label: String, val color: Int,
               val extra: String = "", val extraColor: Int = 0)
data class Dash(val x: Float, val y: Float, val w: Float, val lines: List<Pair<String, Int>>)

class OverlayView(ctx: Context) : View(ctx) {
    private var items: List<Item> = emptyList()
    private var boxes: List<Box> = emptyList()
    private var dash: Dash? = null
    private var clip: RectF? = null
    private var status = "SMC: เริ่มทำงาน…"
    var marks: List<Mark> = emptyList()
    private val face = Fonts.bold(ctx)
    private val mp = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun arrow(c: Canvas, m: Mark) {
        val k = if (m.bull) 1f else -1f
        val y = m.y + 12f * k          // ปลายลูกศรชี้เข้าหาแท่ง
        val p = Path().apply {
            moveTo(m.x, y); lineTo(m.x + 24f, y + 30f * k); lineTo(m.x + 7f, y + 30f * k); lineTo(m.x + 7f, y + 68f * k)
            lineTo(m.x - 7f, y + 68f * k); lineTo(m.x - 7f, y + 30f * k); lineTo(m.x - 24f, y + 30f * k); close()
        }
        val col = if (m.old) 0xFF9CA3AF.toInt() else context.getSharedPreferences("cfg", Context.MODE_PRIVATE).getInt(if (m.bull) "c_buy" else "c_sell", if (m.bull) 0xFF00E5FF.toInt() else 0xFFE040FB.toInt())
        mp.style = Paint.Style.STROKE; mp.strokeWidth = 9f; mp.color = Color.BLACK; c.drawPath(p, mp)
        mp.style = Paint.Style.FILL; mp.color = if (m.solid) col else Color.BLACK; c.drawPath(p, mp)
        mp.style = Paint.Style.STROKE; mp.strokeWidth = 4f; mp.color = col; c.drawPath(p, mp)
    }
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
        val d = context.getSharedPreferences("cfg", Context.MODE_PRIVATE).getInt("c_dbg", 0xFF080C12.toInt())
        dbg.color = (d and 0x00FFFFFF) or (205 shl 24)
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
            if (b.extra.isNotEmpty()) {
                val y = maxOf(t, cl?.top ?: t) + 52
                if (y <= bt) {
                    c.save(); c.clipRect(b.x1, t, b.x2, bt)
                    small.color = b.extraColor; c.drawText(b.extra, b.x1 + 6, y, small)
                    c.restore()
                }
            }
        }
        for (it in items) {
            line.color = it.color; txt.color = it.color
            c.drawLine(it.x1, it.y, it.x2, it.y, line)
            val tw = txt.measureText(it.label)
            c.drawText(it.label, (it.x1 + it.x2) / 2 - tw / 2, it.y - 12, txt)
        }
        for (m in marks) {
            arrow(c, m)
            val ly = if (m.bull) m.y + 128f else m.y - 92f
            mp.textSize = if (m.old) 34f else 46f; mp.typeface = face
            val lx = m.x - mp.measureText(m.label) / 2
            mp.style = Paint.Style.STROKE; mp.strokeWidth = 10f; mp.color = Color.BLACK; c.drawText(m.label, lx, ly, mp)
            mp.style = Paint.Style.FILL; mp.color = if (m.old) 0xFF9CA3AF.toInt() else Color.YELLOW; c.drawText(m.label, lx, ly, mp)
        }
        if (cl != null) c.restore()
        val d = dash
        if (d != null) {
            val h = d.lines.size * 34f + 24f
            val acc = d.lines.firstOrNull()?.second ?: Color.WHITE
            val panel = CutDrawable(0xE6060C1A.toInt(), 26f, 0xFF00E5FF.toInt(), 2.5f)
            panel.setBounds(d.x.toInt(), d.y.toInt(), (d.x + d.w).toInt(), (d.y + h).toInt()); panel.draw(c)
            dacc.color = (acc and 0x00FFFFFF) or 0x38000000
            c.drawRect(d.x + 30f, d.y + 6f, d.x + d.w - 8f, d.y + 46f, dacc)
            dtxt.typeface = face
            for ((i, l) in d.lines.withIndex()) {
                val y = d.y + 38f + i * 34f
                if (l.first == "-") { dsep.color = 0x8800E5FF.toInt(); c.drawLine(d.x + 16f, y - 9f, d.x + d.w - 16f, y - 9f, dsep); continue }
                dtxt.color = l.second
                dtxt.textSize = if (i == 0) 29f else 24f
                val room = d.w - 34f
                val w = dtxt.measureText(l.first)
                if (w > room) dtxt.textSize *= room / w
                c.drawText(l.first, d.x + 18f, y, dtxt)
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
    companion object {
        @Volatile var active = false
        private var self: CaptureService? = null
        fun voice(cmd: String) { self?.onVoice(cmd) }
    }

    private fun onVoice(cmd: String) {
        when (cmd) {
            "hide" -> showAll = false
            "show" -> showAll = true
            "zones_off" -> showZones = false
            "zones_on" -> showZones = true
            "plan" -> { bg.postDelayed({ makePlan() }, 6000); return }
            else -> return
        }
        render()
    }

    private var micBtn: View? = null
    private var girl: View? = null

    /** ปุ่มไมค์ลอยบนหน้า MT5 */
    private fun buildMic() {
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val btn = TextView(this).apply {
            text = "🎤"; textSize = 18f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xB31C1C1E.toInt()); cornerRadius = px(25).toFloat(); setStroke(px(1), 0x66FFFFFF) }
        }
        val lp = WindowManager.LayoutParams(
            px(46), px(46), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = px(6); lp.y = (H * 0.30f).toInt() + px(58)
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        btn.setOnTouchListener { _, e ->
            val dragged = Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > 10 * d
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> if (dragged) {
                    lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                    try { wm.updateViewLayout(btn, lp) } catch (_: Throwable) { }
                }
                MotionEvent.ACTION_UP -> if (!dragged) {
                    Voice.listening = true
                    try { startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch (_: Throwable) { Voice.listening = false }
                }
            }
            true
        }
        wm.addView(btn, lp); micBtn = btn
    }

    /** โชว์ตัวน้องเฉพาะตอนกำลังพูด แล้วเก็บ */
    private var nextChat = 0L
    private val girlTick = object : Runnable {
        override fun run() {
            try {
                val now = android.os.SystemClock.uptimeMillis()
                if (nextChat == 0L) nextChat = now + 600_000L
                else if (now > nextChat && !Voice.busy()) {
                    if (Voice.enabled(this@CaptureService)) Voice.say(this@CaptureService, Chat.idleLine())
                    nextChat = now + 600_000L
                }
                val talking = Voice.busy()
                if (talking && girl == null) {
                    val d = resources.displayMetrics.density
                    val v = AssistantView(this@CaptureService)
                    val lp = WindowManager.LayoutParams(
                        (240 * d).toInt(), (320 * d).toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT
                    )
                    lp.gravity = Gravity.BOTTOM or Gravity.END
                    lp.alpha = 0.8f
                    wm.addView(v, lp); girl = v
                } else if (!talking) removeGirl()
            } catch (_: Throwable) { }
            main.postDelayed(this, 250)
        }
    }

    private fun removeGirl() {
        girl?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        girl = null
    }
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
    private var lastSigKey = ""; private var lastZoneKey = ""; private var lastLiqKey = ""; private var lastPlanKey = ""
    private var firstRun = true
    private var drawnAt = 0L
    private var lastSave = 0L
    private var bar: View? = null
    private var marks: List<Mark> = emptyList(); private var showArrows = true
    private var showAll = true; private var showZones = true; private var showDash = true; @Volatile private var fullDash = false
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
        val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            (if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))

        if (running) return START_NOT_STICKY
        Memory.bars.clear(); Memory.delta = 0.0; loadMem()
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        Vision.setColors(sp.getInt("c_bull", 0), sp.getInt("c_bear", 0))
        top = sp.getFloat("top", .17f); bottom = sp.getFloat("bottom", .84f)
        axisX = sp.getFloat("axisX", .83f); swing = sp.getInt("swing", 2)
        interval = sp.getLong("interval", 300L)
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
        try { buildMic() } catch (e: Throwable) { }
        self = this
        main.post(girlTick)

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
        if (mic) WakeWord.start(applicationContext) {
            main.post {
                Voice.listening = true
                try { startActivity(Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Throwable) { Voice.listening = false }
            }
        }
        return START_NOT_STICKY
    }

    private var lastSig: IntArray? = null
    private var lastFull: Bitmap? = null
    private var stable = 0
    private var drawn = false
    private val needStable = 1   // จำนวนรอบสแกนที่จอต้องนิ่งก่อนวาด

    private val tick = object : Runnable {
        override fun run() {
            try { if (!Voice.busy()) step() } catch (e: Throwable) { show("error: " + e.javaClass.simpleName + " " + e.message) }
            if (running) bg.postDelayed(this, interval)
        }
    }

    private fun show(s: String) = run { marks = emptyList(); showMsg(s) }
    private fun showMsg(s: String) = show(emptyList(), emptyList(), null, null, s)

    private fun show(items: List<Item>, boxes: List<Box>, dash: Dash?, clip: RectF?, s: String) {
        lastItems = items; lastBoxes = boxes; lastDash = dash; lastClip = clip; lastStatus = s
        render()
    }

    private fun render() {
        val a = showAll; val z = showZones; val d = showDash
        val it = lastItems; val bx = lastBoxes; val ds = lastDash; val cl = lastClip; val st = lastStatus
        val mk = if (a && showArrows) marks else emptyList()
        main.post { overlay?.marks = mk; overlay?.set(if (a) it else emptyList(), if (a && z) bx else emptyList(), if (a && d) ds else null, cl, if (a) st else "") }
    }

    /** ปุ่มลอยกลมแบบ AssistiveTouch: แตะแล้วเมนูเด้ง แตะนอกเมนูเพื่อปิด ลากได้ */
    private fun buildBar() {
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun round(fill: Int, r: Int, stroke: Int) = GradientDrawable().apply {
            setColor(fill); cornerRadius = r * d; setStroke(px(1), stroke)
        }
        val root = FrameLayout(this)
        val bubble = TextView(this).apply {
            text = "MT5Z"; textSize = 10f; typeface = Fonts.bold(context); setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = round(0xB31C1C1E.toInt(), 25, 0x66FFFFFF)
        }
        val panel = GridLayout(this).apply {
            columnCount = 3; visibility = View.GONE
            setPadding(px(10), px(10), px(10), px(10))
            background = round(0xEB1C1C1E.toInt(), 26, 0x33FFFFFF)
        }
        val lp = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = px(4); lp.y = (H * 0.30f).toInt()
        var homeX = lp.x; var homeY = lp.y
        fun move() { try { wm.updateViewLayout(root, lp) } catch (_: Throwable) { } }
        fun open(show: Boolean) {
            if (show == (panel.visibility == View.VISIBLE)) return
            panel.visibility = if (show) View.VISIBLE else View.GONE
            bubble.visibility = if (show) View.GONE else View.VISIBLE
            if (show) {
                homeX = lp.x; homeY = lp.y
                lp.x = ((W - px(212)) / 2); lp.y = minOf(lp.y, H - px(240))
                panel.alpha = 0f; panel.scaleX = 0.7f; panel.scaleY = 0.7f
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start()
            } else { lp.x = homeX; lp.y = homeY }
            move()
        }
        fun tile(icon: String, name: String, on: () -> Boolean, tg: () -> Unit) {
            val tv = TextView(this).apply {
                textSize = 11f; typeface = Fonts.bold(context); gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f)
                text = icon + "\n" + name
            }
            fun paint() {
                val o = on()
                tv.setTextColor(if (o) Color.WHITE else 0xFF8E8E93.toInt())
                tv.background = round(if (o) 0xFF0A84FF.toInt() else 0xFF2C2C2E.toInt(), 16, 0)
            }
            paint()
            tv.setOnClickListener { tg(); paint(); if (!paused) render() }
            panel.addView(tv, GridLayout.LayoutParams().apply {
                width = px(58); height = px(58); setMargins(px(4), px(4), px(4), px(4))
            })
        }
        tile("◉", "SMC", { showAll }, { showAll = !showAll })
        tile("▲", "ลูกศร", { showArrows }, { showArrows = !showArrows })
        tile("▦", "โซน", { showZones }, { showZones = !showZones })
        tile("☰", "แผง", { showDash }, {
            // ย่อ -> เต็ม -> ปิด
            if (!showDash) { showDash = true; fullDash = false } else if (!fullDash) fullDash = true else showDash = false
            drawn = false
        })
        tile("⚑", "กรอง TF", { sp.getBoolean("f_arrow_htf", false) }, { sp.edit().putBoolean("f_arrow_htf", !sp.getBoolean("f_arrow_htf", false)).apply() })
        tile("◷", "TF", { (sp.getString("tf_manual", "") ?: "") != "" }, {
            val list = listOf("") + Mtf.all
            val next = list[(list.indexOf(sp.getString("tf_manual", "")) + 1) % list.size]
            sp.edit().putString("tf_manual", next).apply()
            android.widget.Toast.makeText(this, if (next == "") "TF: อัตโนมัติ" else "TF: " + next, android.widget.Toast.LENGTH_SHORT).show()
            drawn = false
        })
        tile("✎", "วางแผน", { false }, { open(false); bg.post { makePlan() } })
        tile("✕", "ปิดเมนู", { false }, { open(false) })

        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        bubble.setOnTouchListener { _, e ->
            val dragged = Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > 10 * d
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> if (dragged) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); move() }
                MotionEvent.ACTION_UP -> if (!dragged) { if (paused) { paused = false; lastSig = null; drawn = false }; open(true) } else {
                    lp.x = if (lp.x + px(25) < W / 2) px(4) else W - px(54); move()   // ดูดเข้าขอบจอ
                }
            }
            true
        }
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) open(false); false }
        root.addView(bubble, FrameLayout.LayoutParams(px(50), px(50)))
        root.addView(panel, FrameLayout.LayoutParams(-2, -2))
        wm.addView(root, lp); bar = root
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
        Voice.say(this, "แจ้งเตือนค่ะ " + title.removePrefix("MT5Z: "), Voice.CHEER)
        try {
            val nm = getSystemService(NotificationManager::class.java)
            val n = Notification.Builder(this, "smc_alert").setContentTitle(title).setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setAutoCancel(true).build()
            nm.notify(100 + (System.currentTimeMillis() % 100000).toInt(), n)
        } catch (e: Throwable) { }
    }

    private val memFile by lazy { java.io.File(filesDir, "memory3.csv") }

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

    private var dashLines = 7
    private fun dashW() = W * 0.40f
    private fun dashH() = dashLines * 34f + 24f

    @Volatile private var switching = false
    private var lastSwitch = 0L
    private var lastTarget = ""
    @Volatile private var blockedUntil = 0L

    private fun grab() = reader?.acquireLatestImage()?.let { toBitmap(it) }

    /** คืน true เมื่อเริ่มสลับจริง ถ้า false ให้วิเคราะห์ TF ปัจจุบันต่อ */
    private fun switchTf(cur: String, target: String): Boolean {
        val svc = AutoTf.instance ?: return false
        val now = SystemClock.elapsedRealtime()
        // พักถ้าเพิ่งล้มเหลว หรือเพิ่งสั่ง TF เดิมแล้วกราฟไม่เปลี่ยน
        if (switching || now < blockedUntil || (target == lastTarget && now - lastSwitch < 30000)) return false
        switching = true; lastSwitch = now; lastTarget = target
        marks = emptyList(); show("")          // ซ่อนโอเวอร์เลย์ก่อนอ่านปุ่ม
        fun done(msg: String) { switching = false; drawn = false; stable = 0; lastSig = null
            if (msg != "") { blockedUntil = SystemClock.elapsedRealtime() + 300000; show(msg) } }
        bg.postDelayed({
            try {
                val a = grab()?.let { AutoTf.locate(it, cur, 0.14f) }
                if (a == null) done("SMC: หาปุ่ม $cur ไม่เจอ เปลี่ยนเป็น $target เอง") else {
                    svc.tap(a.first, a.second)
                    bg.postDelayed({
                        try {
                            val b = grab()?.let { AutoTf.locate(it, target, 1f) }
                            if (b == null) done("SMC: หาปุ่ม $target ไม่เจอ เลือกเอง") else { svc.tap(b.first, b.second); done("") }
                        } catch (e: Throwable) { done("SMC: สลับ TF ไม่สำเร็จ") }
                    }, 1200)
                }
            } catch (e: Throwable) { done("SMC: สลับ TF ไม่สำเร็จ") }
        }, 800)
        return true
    }

    private var retryAt = 0L
    @Volatile private var lastPlan: PlanData? = null
    @Volatile private var paused = false       // พักอ่านจอระหว่างดูรูปแผน

    private fun makePlan() {
        fun toast(t: String) = main.post { android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show() }
        val d = lastPlan
        if (d == null || System.currentTimeMillis() - d.at > 180_000 || d.bars.size < 20) {
            toast("ยังไม่มีข้อมูลกราฟล่าสุด เปิดกราฟให้แอปอ่านก่อน"); return
        }
        try {
            paused = true
            show("")
            PlanImage.saveAndOpen(this, PlanImage.draw(d, BitmapFactory.decodeResource(resources, R.drawable.qr_line)))
            toast("บันทึกรูปแผนแล้ว กลับไปที่กราฟแล้วแตะปุ่ม MT5Z เพื่ออ่านต่อ")
        } catch (e: Throwable) { paused = false; toast("สร้างรูปแผนไม่สำเร็จ") }
    }
    /** อ่านไม่สำเร็จ: พักก่อนลองใหม่ ไม่รัน OCR ถี่ทุกรอบ */
    private fun fail(msg: String) { lastPlan = null; show(msg); stable = 0; retryAt = SystemClock.elapsedRealtime() + 1500 }

    private fun step() {
        if (switching || paused) return
        val bounds = wm.currentWindowMetrics.bounds
        if (bounds.width() != W || bounds.height() != H) {   // จอถูกหมุน/เปลี่ยนขนาด ภาพจับจะเพี้ยน
            show("SMC: หมุนจอกลับเป็นแบบเดิมก่อน")
            lastSig = null; lastFull = null; drawn = false; stable = 0
            reader?.acquireLatestImage()?.close()
            return
        }
        if (sp.getBoolean("f_news", true)) {
            News.refresh(sp)
            val nl = News.status()
            val key = nl.alertKey
            if (key != null && key != sp.getString("news_key", "")) {
                sp.edit().putString("news_key", key).apply()
                if (sp.getBoolean("f_alert", true)) alert("MT5Z: ข่าวสำคัญใกล้ออก", nl.text)
            }
        }
        Group.poll(this, Mtf.symbol)
        val gl = Group.lines(Mtf.symbol).firstOrNull()
        val gk = gl?.alertKey
        if (gl != null && gk != null && gk != sp.getString("group_alert", "")) {
            sp.edit().putString("group_alert", gk).apply()
            if (sp.getBoolean("f_alert", true)) alert("MT5Z: จุดเข้าจากกลุ่ม " + Mtf.symbol, gl.text)
        }
        val refSec = sp.getInt("refresh", 5)
        if (drawn && refSec > 0 && SystemClock.elapsedRealtime() - drawnAt > refSec * 1000L) {
            // ซ่อนแค่เสี้ยววินาทีเพื่อถ่ายกราฟเปล่า แล้วโชว์ของเดิมระหว่างวิเคราะห์
            switching = true
            main.post { overlay?.alpha = 0f }
            bg.postDelayed({
                try {
                    val clean = grab()
                    drawnAt = SystemClock.elapsedRealtime()
                    main.post { overlay?.alpha = 1f }
                    if (clean != null) { lastFull = clean; analyze(clean) }
                } catch (e: Throwable) {
                    fail("SMC: อ่านจอพลาด กำลังลองใหม่"); drawn = false
                } finally {
                    main.post { overlay?.alpha = 1f }
                    switching = false
                }
            }, 200)
            return
        }
        val img = reader?.acquireLatestImage()
        if (img == null) {
            stable++                       // ไม่มีเฟรมใหม่ = จอนิ่ง
        } else {
            val full = toBitmap(img)
            val ct = (H * top).toInt(); val cb = (H * bottom).toInt(); val ax = (W * axisX).toInt()
            val dx1 = ax - (W * 0.07f).toInt(); val dx0 = (dx1 - dashW()).toInt()
            val sig = Vision.signature(Bitmap.createBitmap(full, 0, ct, ax, cb - ct), dx0, 8, dx1, 8 + dashH().toInt(), blindRect(ct))
            val prev = lastSig
            // เพิ่งวาดเสร็จ: ใช้จอที่มีโอเวอร์เลย์แล้วเป็นตัวเทียบใหม่
            if (drawn && SystemClock.elapsedRealtime() - drawnAt < 1500) { lastSig = sig; lastFull = full; return }
            val moved = prev == null || diff(sig, prev) > 0.06
            lastFull = full
            if (moved) {
                // เฟรมนี้ยังมีเส้น/กล่องของแอปติดอยู่ ห้ามเอาไปวิเคราะห์ ให้รอเฟรมใหม่
                if (lastItems.isNotEmpty() || lastBoxes.isNotEmpty() || marks.isNotEmpty()) lastFull = null
                stable = 0; drawn = false; lastSig = sig
                show("SMC: กำลังเลื่อน… รอจอนิ่ง")
                return
            }
            stable++
        }
        val f = lastFull
        if (stable >= needStable && !drawn && f != null && SystemClock.elapsedRealtime() >= retryAt) analyze(f)
    }

    private fun isLive(tf: String, st: Setup, price: Double, size: Int): Boolean {
        val dir = if (st.bull) "b" else "s"
        val k = "live_" + tf + "_" + dir
        val now = System.currentTimeMillis()
        if (Math.abs(sp.getFloat(k, 0f) - price) < 0.3 && now - sp.getLong(k + "_t", 0L) < 6 * 3600_000L) return true      // จับได้ทันไว้แล้ว
        if (st.entryAt < size - 3) return false                          // ย้อนหลัง
        sp.edit().putFloat(k, price.toFloat()).putLong(k + "_t", now).apply()
        return true
    }

    private fun analyze(full: Bitmap) {
        val ct = (H * top).toInt(); val cb = (H * bottom).toInt(); val ax = (W * axisX).toInt()
        val chart = Bitmap.createBitmap(full, 0, ct, ax, cb - ct)
        val strip = Bitmap.createBitmap(full, ax, ct, W - ax, cb - ct)

        val cs = Vision.candles(chart, blindRect(ct))
        if (cs.size < 2 * swing + 6) { fail("SMC: พบแท่งเทียน ${cs.size} (ปรับพื้นที่/สี/ซูมให้เห็นแท่งชัด)"); return }
        val axL = maxOf(0, ax - (W * 0.06f).toInt())   // เผื่อซ้าย กันเลขหลักแรกโดนตัด
        val axis = Vision.axis(Bitmap.createBitmap(full, axL, ct, W - axL, cb - ct), ct)
        if (axis == null) { fail("SMC: อ่านแกนราคาไม่ได้ (ลองลดค่า axisX)"); return }
        // อ่านไม่มั่นใจ = ไม่แสดงสัญญาณ และไม่บันทึกแท่งเพี้ยนลงความจำ
        if (axis.n < 4 || axis.err > 4.0) { fail("SMC: ⚠ อ่านกราฟไม่ชัด (แกนราคา) ห้ามใช้สัญญาณ"); return }
        val heights = cs.map { it.bottom - it.top }.sorted()
        val mid = maxOf(1, heights[heights.size / 2])
        val stretched = heights.count { it > mid * 5 && it > (cb - ct) * 0.35 }
        if (stretched > cs.size * 0.15) { fail("SMC: ⚠ อ่านกราฟไม่ชัด (แท่งเทียน) มีเส้นหรือสิ่งบังกราฟ"); return }

        val nw = cs.map { c ->
            val hi = axis.price((c.top + ct).toDouble()); val lo = axis.price((c.bottom + ct).toDouble())
            val bt = axis.price((c.bodyTop + ct).toDouble()); val bb = axis.price((c.bodyBottom + ct).toDouble())
            if (c.bull) MBar(bb, hi, lo, bt) else MBar(bt, hi, lo, bb)
        }
        val manual = (sp.getString("tf_manual", "") ?: "").takeIf { it in Mtf.all } ?: ""
        val read = Mtf.read(full)      // อ่านชื่อคู่เงินด้วย
        val tf = if (manual != "") manual else read
        if (tf == null) { fail("SMC: อ่าน TF ไม่ได้ กดปุ่ม TF ในเมนูเพื่อเลือกเอง"); return }
        if (tf != sp.getString("mem_tf", "")) {      // เปลี่ยน TF: ไม่เอาแท่งคนละ TF มาปนกัน
            Memory.bars.clear(); firstRun = true
            sp.edit().putString("mem_tf", tf).apply()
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
            (if (fDm) pickZ("DZ", 3) + pickZ("SZ", 3) else emptyList())
        val sigs = if (fSig) all.filter { it.to >= off && it.level > visLo && it.level < visHi }.takeLast(20) else emptyList()
        val rightX = ax.toFloat()
        val pal = Theme.pal(sp.getInt("th_theme", 0)).also { p -> for (i in p.indices) p[i] = sp.getInt("c$i", p[i]) }
        // บันทึก TF นี้เป็นราคาจริง แล้วดึงโซน HTF มาใช้
        Mtf.save(sp, Mtf.snapshot(tf, inf, all, Signals.zones(bars, swing, all), bars, dl))
        // ข้อมูล HTF ที่ราคาห่างเกินไป = น่าจะเป็นคนละสัญลักษณ์ ไม่เอามาใช้
        val parent = Mtf.parent(sp, tf)?.takeIf { p -> (price + dl) in (p.lo - (p.hi - p.lo))..(p.hi + (p.hi - p.lo)) }
        val htf = parent?.trend ?: 0
        val htfName = parent?.tf ?: "HTF"
        val htfZones = parent?.zones?.map { it.copy(top = it.top - dl, bottom = it.bottom - dl) } ?: emptyList()
        val gray2 = 0xFF9CA3AF.toInt()
        if (manual == "" && sp.getBoolean("f_auto", true) && AutoTf.instance != null) {
            val target = if (tf == "M5") (if (parent == null || parent.old()) "H1" else null) else "M5"
            if (target != null && switchTf(tf, target)) return
        }
        lastPlan = PlanData(Mtf.symbol, tf, bars, Signals.zones(bars, swing, all), all,
            Signals.liquidity(bars, swing), if (htf != 0) htf else inf.trend, dl, axis.dec)
        val items = ArrayList<Item>()
        for (sg in sigs.filter { it.type != "CISD" }.takeLast(12) + sigs.filter { it.type == "CISD" }.takeLast(2)) {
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
            val col = if (q.kind == "EQH") sp.getInt("c_eqh", 0xFFFF9AA2.toInt()) else sp.getInt("c_eql", 0xFF9AE6B4.toInt())
            items.add(Item(xOf(q.from), if (q.swept) xOf(q.sweepAt) else rightX, yOf(q.level),
                q.kind + (if (!q.swept) "" else if (q.sweepAt == bars.size - 1) " ⚡กำลังกวาด (รอปิด)" else " ⚡กวาด"), col))
        }
        val colFvg = pal[0]; val colOb = pal[1]; val colDm = pal[2]; val colSp = pal[3]
        val boxes = zs.map { z ->
            val col = when (z.kind) { "FVG" -> colFvg; "OB" -> colOb; "DZ" -> colDm; else -> colSp }
            val no = if (z.kind == "DZ" || z.kind == "SZ") " " + (zs.filter { it.kind == z.kind }.indexOf(z) + 1) else ""
            Box(xOf(z.from), yOf(z.top), rightX, yOf(z.bottom), z.kind + no + (if (z.bull) "▲" else "▼"), col)
        }

        val pct = if (inf.hi > inf.lo) (price - inf.lo) / (inf.hi - inf.lo) * 100.0 else 50.0
        fun near(kind: String): String {
            val z = zs.filter { it.kind == kind }.minByOrNull { Math.abs((it.top + it.bottom) / 2 - price) }
            return if (z == null) "-" else f(z.bottom) + "-" + f(z.top)
        }
        val up = sp.getInt("c_up", 0xFF40E0D0.toInt()); val down = sp.getInt("c_down", 0xFFFF7A3C.toInt()); val gray = Color.rgb(215, 215, 215)
        val trendTxt = when (inf.trend) { 1 -> "▲ ขาขึ้น (Bullish)"; -1 -> "▼ ขาลง (Bearish)"; else -> "– ไซด์เวย์" }
        val trendCol = when (inf.trend) { 1 -> up; -1 -> down; else -> gray }
        val zoneTxt = if (pct >= 50) "PREMIUM " + pct.toInt() + "%" else "DISCOUNT " + pct.toInt() + "%"
        val fb = vis.count { it.kind == "FVG" && it.bull }
        val fs = vis.count { it.kind == "FVG" && !it.bull }
        val last = inf.last
        val lastTxt = if (last == null) "ล่าสุด: -" else "ล่าสุด: " + last.type + (if (last.bull) "▲ " else "▼ ") + f(last.level)
        val dirT = if (htf != 0) htf else inf.trend
        val bias = when {
            dirT == 1 && pct < 50 -> "แผน: รอซื้อที่ DZ/OB"
            dirT == 1 -> "แผน: รอย่อ ไม่ไล่ซื้อ"
            dirT == -1 && pct >= 50 -> "แผน: รอขายที่ SZ/OB"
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
        // ---- แผนเทรด Entry / SL / TP + เกรด (ประเมินจากโซนและบริบทบนจอ ไม่ใช่คำแนะนำ) ----
        var plan: PlanSnap? = null
        val rrWant = sp.getFloat("plan_rr", 2f).toDouble().coerceIn(1.0, 5.0)
        if (dirT != 0) {
            val pc = if (dirT > 0) zs.filter { it.bull && it.bottom < price }.maxByOrNull { it.top }
                else zs.filter { !it.bull && it.top > price }.minByOrNull { it.bottom }
            if (pc != null) {
                val pbuf = (inf.hi - inf.lo) * 0.02
                val pEntry = if (dirT > 0) pc.top else pc.bottom
                val pSl = if (dirT > 0) pc.bottom - pbuf else pc.top + pbuf
                val pRisk = Math.abs(pEntry - pSl)
                if (pRisk > 0.0) {
                    val pTp = if (dirT > 0) pEntry + pRisk * rrWant else pEntry - pRisk * rrWant
                    val okL = ArrayList<String>(); val noL = ArrayList<String>()
                    fun chk(cond: Boolean, txt: String) { if (cond) okL.add(txt) else noL.add(txt) }
                    val hUtc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.HOUR_OF_DAY)
                    chk(inf.trend == dirT, "โครงสร้างตรงทิศ")
                    chk(htf != 0 && last != null && last.bull == (htf > 0), "สัญญาณล่าสุดตรง TF ใหญ่")
                    chk((dirT > 0 && pct < 50.0) || (dirT < 0 && pct >= 50.0), if (dirT > 0) "อยู่โซน Discount" else "อยู่โซน Premium")
                    chk(liqs.any { it.swept && it.sweepAt >= bars.size - 12 && it.kind == (if (dirT > 0) "EQL" else "EQH") }, "เพิ่งกวาดสภาพคล่องฝั่งตรงข้าม")
                    chk(pc.kind != "FVG" && zs.any { it.kind == "FVG" && it.bull == pc.bull && it.bottom < pc.top && it.top > pc.bottom }, "โซนซ้อนกับ FVG")
                    chk(hUtc in 7..20, "ช่วง London/NY")
                    chk(Math.abs(price - pEntry) <= (inf.hi - inf.lo) * 0.12, "ราคาใกล้จุดเข้า")
                    val sc = okL.size
                    val gr = when { sc >= 6 -> "A"; sc == 5 -> "B"; sc == 4 -> "C"; else -> "-" }
                    plan = PlanSnap(dirT, f(pEntry), f(pSl), f(pTp), "1:" + String.format(java.util.Locale.US, "%.1f", rrWant),
                        gr, sc, 7, pc.kind + (if (pc.bull) "▲" else "▼"), okL, noL)
                }
            }
        }
        val pl = plan
        Live.trend = inf.trend; Live.price = f(price); Live.last = lastTxt.removePrefix("ล่าสุด: ")
        Live.zones = zs.size; Live.signals = sigs.size; Live.session = Sess.now(); Live.bias = bias
        Live.plan = pl; Live.updatedAt = System.currentTimeMillis()
        val lines = ArrayList<Pair<String, Int>>()
        lines.add("SMC · " + trendTxt to trendCol)
        lines.add(lastTxt to gray)
        lines.add("ราคา " + f(price) + " · " + zoneTxt to gray)
        lines.add("ช่วง " + f(inf.lo) + " – " + f(inf.hi) to gray)
        lines.add("FVG ▲" + fb + " ▼" + fs to colFvg)
        lines.add("OB " + near("OB") to colOb)
        lines.add("DZ " + near("DZ") to colDm)
        lines.add("SZ " + near("SZ") to colSp)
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
        // ---- SMC Pro Max ----
        val cyan = sp.getInt("c_buy", 0xFF00E5FF.toInt()); val pink = sp.getInt("c_sell", 0xFFE040FB.toInt())
        val found = if (parent == null) null
            else ProMax.find(bars, all, htfZones, htf, parent.hi - dl, parent.lo - dl, Signals.liquidity(bars, swing),
                sp.getFloat("spread", 0.30f).toDouble())
        // เรียลไทม์เท่านั้น: รับจุดสับตอนแท่งเพิ่งปิด จุดเก่าที่เพิ่งมาเจอไม่วาด
        val pm = found?.takeIf { it.step < 4 || isLive(tf, it, it.entry + dl, bars.size) }
        if (pl != null && pm == null) {
            if (pl.grade == "-") lines.add("แผน: รอ confluence เพิ่ม (" + pl.score + "/" + pl.max + ")" to gray)
            else {
                val pcol = if (pl.grade == "A") up else amber
                lines.add((if (pl.dir > 0) "ซื้อ @ " else "ขาย @ ") + pl.entry + " · เกรด " + pl.grade + " (" + pl.score + "/" + pl.max + ")" to pcol)
                lines.add("SL " + pl.sl + " · TP " + pl.tp to pcol)
            }
        }
        lines.add("ประวัติ " + bars.size + " แท่ง · แกน ±" + String.format(java.util.Locale.US, "%.1f", axis.err) + "px" to gray)
        val pmLines = ArrayList<Pair<String, Int>>()
        pmLines.add(Mtf.guide(tf, parent) to Color.YELLOW)
        if (parent != null && htf == 0) pmLines.add(htfName + " โครงสร้างยังไม่ชัด" to gray)
        if (pm == null) { if (parent != null) pmLines.add("รอราคากวาด $$$ ในโซน " + htfName to gray) }
        else {
            val col = if (pm.bull) cyan else pink
            pmLines.add((if (pm.bull) "▲ BUY " else "▼ SELL ") + (if (pm.step == 4) (if (pm.zone) "สับ · " else "สับ LQ (นอกโซน) · ") else "รอ · ") + pm.state to col)
            if (pm.step == 4 && pm.exitAt < 0 && !pm.state.startsWith("ถึง TP2")) {
                pmLines.add("สับ " + f(pm.entry) + pm.adds.mapIndexed { k, a -> " · เติม" + (k + 2) + " " + f(a.second) }.joinToString("") + " · SL " + f(pm.sl) to col)
                pmLines.add("TP1 " + f(pm.tp1) + " · TP2 " + f(pm.tp2) to gray)
                pmLines.add("MSS " + f(pm.mss) + " · โดดถ้าปิด" + (if (pm.bull) "ต่ำกว่า " else "สูงกว่า ") + f(pm.cut) to gray)
            }
        }
        // สัญญาณจบแล้ว (โดด/ถึง TP2) = ลบลูกศรและเส้นทั้งหมด; ผ่านจุดเข้าแล้ว = ลูกศรเทา กันเผลอเข้าตาม
        val closed = pm != null && (pm.exitAt >= 0 || pm.state.startsWith("ถึง TP2"))
        fun recent(i: Int) = i >= bars.size - 3
        marks = if (pm == null || pm.step != 4 || closed) emptyList() else
            (listOf(pm.entryAt to (if (pm.zone) "สับ" else "สับLQ")) + pm.adds.mapIndexed { k, a -> a.first to "เติม" + (k + 2) }).filter { it.first >= 0 && it.first >= off && it.first < off + n }
                .map { Mark(xOf(it.first), yOf(if (pm.bull) bars[it.first].l else bars[it.first].h), pm.bull, recent(it.first),
                    it.second + (if (recent(it.first)) "" else "แล้ว") + (if (pm.bull) " BUY" else " SELL"), !recent(it.first)) }
        // จุดที่มาเจอย้อนหลัง: ลูกศรเทา ไม่แจ้งเตือน ไม่ขึ้นแผนเข้า
        val past = found?.takeIf { pm == null && it.step == 4 }
        if (past != null) marks = (listOf(past.entryAt to "สับแล้ว") + past.adds.mapIndexed { k, a -> a.first to "เติม" + (k + 2) + "แล้ว" })
            .filter { it.first >= 0 && it.first >= off && it.first < off + n }
            .map { Mark(xOf(it.first), yOf(if (past.bull) bars[it.first].l else bars[it.first].h), past.bull, false,
                it.second + (if (past.bull) " BUY" else " SELL"), true) }
        val dx = ax - W * 0.07f - dashW()
        // ---- แดชบอร์ดอัจฉริยะ: บอกก่อนว่าตอนนี้ต้องทำอะไร ----
        val green = 0xFF22C55E.toInt()
        val on = pm != null && pm.step == 4
        val done = pm != null && pm.exitAt >= 0
        val tp2Hit = pm != null && pm.state.startsWith("ถึง TP2")
        val gain = if (pm != null && on) (if (pm.bull) price - pm.entry else pm.entry - price) else 0.0
        val fresh = pm != null && on && pm.entryAt >= bars.size - 3
        val act: Pair<String, Int> = when {
            parent == null -> Mtf.guide(tf, null) to Color.YELLOW
            htf == 0 -> "รอ " + htfName + " เลือกทิศ" to gray
            pm != null && !on -> pm.state + " · ยังไม่สับ" to amber
            pm == null -> "รอกวาด LQ " + (if (htf > 0) "▲ หา BUY" else "▼ หา SELL") to Color.YELLOW
            done -> "โดดแล้ว · รอรอบใหม่" to amber
            tp2Hit -> "ถึง TP2 · เก็บกำไร" to green
            pm.passed -> "MSS ผ่าน · ถือยาว" to green
            fresh -> (if (pm.zone) "สับ " else "สับ LQ นอกโซน ") + (if (pm.bull) "BUY" else "SELL") to (if (pm.bull) cyan else pink)
            gain > 3.0 -> "วิ่งไปแล้ว · อย่าไล่ราคา" to amber
            else -> "รอผ่าน MSS" to (if (pm.bull) cyan else pink)
        }
        val smart = ArrayList<Pair<String, Int>>()
        smart.add(act)
        smart.add((if (parent == null) tf else htfName + (if (htf > 0) " ▲" else if (htf < 0) " ▼" else " –") + " → " + tf) +
            " · " + Sess.now() to gray)
        if (parent != null && parent.old()) smart.add("⚠ ข้อมูล " + htfName + " เก่า สแกนใหม่" to amber)
        if (pm != null && on && !closed) {
            fun mk(ok: Boolean) = if (ok) "✔" else "○"
            val mssMark = if (pm.passed) "✔" else if (pm.state.startsWith("โดด: MSS")) "✘" else "○"
            smart.add("✔กวาด ✔สับ " + mk(pm.adds.isNotEmpty()) + "เติม " + pm.adds.size + "/3 " + mssMark + "MSS" to Color.WHITE)
            smart.add("สับ " + f(pm.entry) to Color.WHITE)
            pm.adds.forEachIndexed { k, a -> smart.add("เติม" + (k + 2) + " " + f(a.second) to Color.WHITE) }
            smart.add("SL " + f(pm.sl) + " · MSS " + f(pm.mss) to pink)
            smart.add("TP1 " + f(pm.tp1) + " · TP2 " + f(pm.tp2) to cyan)
            if (!fresh) smart.add("ผ่านจุดสับแล้ว · ห้ามเข้าตาม" to amber)
            smart.add("ตอนนี้ " + String.format(java.util.Locale.US, "%+.2f", gain) + " $" to (if (gain >= 0) green else amber))
        }
        smart.add("ราคา " + f(price) + " · " + zoneTxt to gray)
        if (ctxt != null) smart.add(ctxt to amber)
        val news = if (sp.getBoolean("f_news", true)) News.status() else null
        if (news != null) smart.add(1, news.text to news.color)
        if (sp.getBoolean("f_share", true)) {
            if (pm != null && pm.step == 4 && pm.exitAt < 0 && pm.entryAt >= bars.size - 3)
                Group.report(this, sp, Mtf.symbol, tf, pm.bull, pm.entry + dl, pm.sl + dl, pm.tp1 + dl)
        }
        Group.lines(Mtf.symbol).forEachIndexed { k, l -> smart.add(1 + k, l.text to l.color) }
        val open = past?.takeIf { it.exitAt < 0 && !it.state.startsWith("ถึง TP2") }
        if (open != null) smart.add(1, "สับแล้ว (ย้อนหลัง) SL " + f(open.sl) + " · TP " + f(open.tp1) + " / " + f(open.tp2) to gray)
        val pastItems = if (open == null) emptyList() else listOf(
            Triple("Entry เดิม", open.entry, gray), Triple("SL", open.sl, pink),
            Triple("TP1", open.tp1, cyan), Triple("TP2", open.tp2, cyan)
        ).filter { yOf(it.second) > ct && yOf(it.second) < cb }
            .map { Item(xOf(open.entryAt).coerceIn(0f, rightX * 0.8f), rightX, yOf(it.second), it.first + " " + f(it.second), it.third) }
        val full = ArrayList<Pair<String, Int>>(smart)
        full.add("-" to gray)
        full.addAll(lines.filter { it.first != ctxt && !it.first.startsWith("ราคา ") })
        val pmItems = if (pm == null || pm.step < 4 || closed) emptyList() else listOf(
            Triple(if (recent(pm.entryAt)) "Entry" else "Entry เดิม", pm.entry, if (recent(pm.entryAt)) Color.WHITE else gray), Triple("SL", pm.sl, pink),
            Triple("TP1", pm.tp1, cyan), Triple("TP2", pm.tp2, cyan),
            Triple("MSS", pm.mss, Color.WHITE), Triple("โดดถ้าปิดหลุด", pm.cut, pink)
        ).filter { yOf(it.second) > ct && yOf(it.second) < cb }
            .map { Item(xOf(pm.entryAt).coerceIn(0f, rightX * 0.8f), rightX, yOf(it.second), it.first + " " + f(it.second), it.third) }
        // ป้ายจุดที่โดนกวาด: เส้นที่ระดับ $$$ และป้ายที่ปลายไส้
        val pmSweep = if (pm == null || closed || pm.sweepAt < off || pm.sweepAt >= off + n) emptyList() else {
            val x = xOf(pm.sweepAt)
            val yl = yOf(pm.level)
            listOf(
                Item((x - spacing * 12).coerceAtLeast(0f), x, yl, "$$$ " + f(pm.level), sp.getInt("c_lq", Color.YELLOW))
            ).filter { it.y > ct && it.y < cb }
        }
        // ป้าย "สับ" ตรงจุดเข้า และ "จุดโดด" ที่ระดับ SL
        val pmEntry = if (pm == null || closed || pm.step < 4 || pm.entryAt < off || pm.entryAt >= off + n) emptyList() else {
            val x = xOf(pm.entryAt)
            listOf(
                Item(x - spacing * 3, x + spacing * 3, yOf(pm.sl), "จุดโดด", pink)
            ).filter { it.y > ct && it.y < cb }
        }
        val pmExit = if (pm == null || pm.exitAt < bars.size - 4 || pm.exitAt < off || pm.exitAt >= off + n || yOf(pm.exit) <= ct || yOf(pm.exit) >= cb) emptyList()
            else listOf(Item(xOf(pm.exitAt) - spacing * 2, xOf(pm.exitAt) + spacing * 2, yOf(pm.exit), "โดดตรงนี้", pink))
        if (pm != null && pm.exitAt >= bars.size - 4) {
            val key = pm.bull.toString() + Math.round((pm.entry + dl) * 10)
            if (key != sp.getString("pm_exit", "")) {
                sp.edit().putString("pm_exit", key).apply()
                if (sp.getBoolean("f_alert", true)) alert("MT5Z: " + pm.state, "ระดับ " + f(pm.exit))
            }
        }
        val pmKey = if (pm == null || pm.step < 4) "" else pm.bull.toString() + Math.round((pm.entry + dl) * 10)
        if (pmKey != "" && pmKey != sp.getString("pm_key", "")) {
            sp.edit().putString("pm_key", pmKey).apply()
            if (sp.getBoolean("f_alert", true) && pm != null && pm.entryAt >= bars.size - 5)
                alert("MT5Z: สับ " + (if (pm.bull) "BUY" else "SELL") + " " + tf, "ราคา " + f(pm.entry) + " · SL " + f(pm.sl))
        }
        val shown = if (fullDash) full else smart
        dashLines = shown.size
        val dash = if (fDash) Dash(dx, ct + 8f, dashW(), shown) else null
        val clipR = RectF(0f, ct.toFloat(), rightX, cb.toFloat())
        if (pm != null && !closed && pm.adds.isNotEmpty() && pm.adds.last().first >= bars.size - 4) {
            val k = pm.bull.toString() + Math.round((pm.entry + dl) * 10) + "_" + pm.adds.size
            if (k != sp.getString("pm_add", "")) {
                sp.edit().putString("pm_add", k).apply()
                if (sp.getBoolean("f_alert", true)) alert("MT5Z: จุดเติม " + (pm.adds.size + 1) + " " + tf, "ราคา " + f(pm.adds.last().second))
            }
        }
        firstRun = false
        val ta = (sp.getFloat("th_alpha", .14f) * 255).toInt(); val ts = sp.getFloat("th_scale", 1f)
        main.post { overlay?.setTheme(ta, ts) }
        val htfBoxes = htfZones.filter { yOf(it.top) < cb && yOf(it.bottom) > ct }.takeLast(6).map {
            Box(0f, yOf(it.top).coerceAtLeast(ct.toFloat()), rightX, yOf(it.bottom).coerceAtMost(cb.toFloat()),
                htfName + " " + it.kind + (if (it.kind == "DZ" || it.kind == "SZ") " " + (1 + htfZones.count { o ->
                    o.kind == it.kind && Math.abs((o.top + o.bottom) / 2 - price) < Math.abs((it.top + it.bottom) / 2 - price) }) else ""), if (it.bull) up else down)
        }
        show(items + pastItems + pmItems + pmSweep + pmEntry + pmExit, htfBoxes + boxes + blindBox().map { if (news == null) it else it.copy(extra = news.text, extraColor = news.color) }, dash, clipR, "")
        drawn = true; stable = 0; drawnAt = SystemClock.elapsedRealtime()
        if (drawnAt - lastSave > 15000) { saveMem(); lastSave = drawnAt }
    }
    override fun onDestroy() {
        WakeWord.stop()
        running = false
        active = false
        Live.clear()
        saveMem()
        bar?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        self = null
        main.removeCallbacks(girlTick)
        removeGirl()
        micBtn?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        if (::bg.isInitialized) bg.removeCallbacksAndMessages(null)
        vd?.release(); reader?.close(); projection?.stop()
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        thread.quitSafely()
        super.onDestroy()
    }
}



class MainActivity : ComponentActivity() {
    private val BG = 0xFF050814.toInt(); private val CARD = 0xCC0C1628.toInt(); private val LINE = 0xFF1E4A6E.toInt()
    private val TXT = 0xFFE8EEF5.toInt(); private val MUTED = 0xFF8A97A8.toInt()
    private val TEAL = 0xFF00E5FF.toInt(); private val BLUE = 0xFF7C5CFF.toInt(); private val RED = 0xFFFF3D71.toInt()

    private val ui = Handler(Looper.getMainLooper())
    private var dot: View? = null
    private var statusTv: TextView? = null
    private var mainBtn: TextView? = null
    private val seeks = ArrayList<SeekBar>()
    private var calibTv: TextView? = null
    private val DEV_NAME = "MT5Z"   // <-- ใส่ชื่อเจ้าของ/ผู้พัฒนาที่ต้องการแสดงในแอป
    private val LINE_URL = Links.LINE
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

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) trainWake() }

    /** สอนคำปลุก "น้องเลขา" */
    private fun trainWake() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO); return
        }
        if (CaptureService.active) { Toast.makeText(this, "หยุดสแกนก่อน แล้วค่อยสอนเสียงนะคะ", Toast.LENGTH_LONG).show(); return }
        Thread {
            val tell = { m: String -> runOnUiThread { Toast.makeText(this, m, Toast.LENGTH_SHORT).show() } }
            while (Voice.busy()) Thread.sleep(200)
            val ok = try { WakeWord.train(applicationContext, tell) } catch (_: Throwable) { false }
            tell(if (ok) "จำเสียงแล้วค่ะ กดเริ่มสแกน แล้วเรียก น้องเลขา ได้เลย" else "ไม่ได้ยินเสียง ลองกด 👂 ใหม่นะคะ")
        }.start()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (!Auth.loggedIn(this)) { toLogin(); return }
        Thread {
            if (!Auth.stillValid(applicationContext)) runOnUiThread { Auth.forget(this); stopService(Intent(this, CaptureService::class.java)); toLogin() }
        }.start()
        try {
            buildUi()
            News.refresh(sp)
            Owner.gate(this) { if (!WakeWord.trained(this)) trainWake() }
            val wanted = intent.getIntExtra("tab", -1)
            if (wanted >= 0) showTab(wanted)
            else if (s == null) Voice.say(this, "สวัสดีค่ะ ฉันคือเลขาส่วนตัวของคุณ")
        } catch (e: Throwable) {
            try { getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().apply() } catch (x: Throwable) { }
            val tv = TextView(this).apply {
                text = "เปิดหน้าตั้งค่าไม่สำเร็จ (จับภาพส่งให้ช่วยแก้):\n" + android.util.Log.getStackTraceString(e).take(1800)
                setTextIsSelectable(true); textSize = 11f; setPadding(32, 96, 32, 32)
            }
            setContentView(ScrollView(this).apply { addView(tv) })
        }
    }

    private fun toLogin() { startActivity(Intent(this, AuthActivity::class.java)); finish() }
    private var meFace: ImageView? = null
    private var meName: TextView? = null
    private fun editProfile() { startActivity(Intent(this, AuthActivity::class.java).putExtra("edit", true)) }
    private fun showProfile() {
        val pic = Auth.avatar(this)
        if (pic != null) meFace?.setImageBitmap(pic) else meFace?.setImageResource(R.drawable.mt5z_icon)
        meName?.text = Auth.name(this)
    }

    // ---------- helpers ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(bottom: Int = 12) = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(bottom)) }
    private fun rounded(fill: Int, r: Int, stroke: Int = 0): CutDrawable =
        CutDrawable(fill, dp(r).toFloat(), stroke, dp(1).toFloat())
    private fun label(t: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); typeface = if (bold) Fonts.bold(context) else Fonts.regular(context)
    }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = rounded(CARD, 18, LINE)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    private fun chip(t: String, onClick: () -> Unit): TextView = label(t, 13f, TXT, true).apply {
        gravity = Gravity.CENTER; background = rounded(0xFF11213A.toInt(), 12, LINE)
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
        e.setTextColor(TXT); e.textSize = 15f; e.background = rounded(0xFF11213A.toInt(), 10, LINE)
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

    private fun parseColor(t: String): Int? {
        val x = t.trim()
        val names = mapOf("clrlime" to "00FF00", "clrred" to "FF0000", "clrgreen" to "008000", "clrblue" to "0000FF",
            "clryellow" to "FFFF00", "clraqua" to "00FFFF", "clrmagenta" to "FF00FF", "clrwhite" to "FFFFFF",
            "clrblack" to "000000", "clrorange" to "FFA500", "clrgold" to "FFD700", "clrgray" to "808080")
        val rgb = x.split(",").mapNotNull { it.trim().toIntOrNull() }
        if (rgb.size == 3 && rgb.all { it in 0..255 }) return Color.rgb(rgb[0], rgb[1], rgb[2])
        val h = names[x.lowercase()] ?: x.removePrefix("#")
        return if (h.length == 6) h.toIntOrNull(16)?.let { it or 0xFF000000.toInt() } else null
    }

    private fun codeRow(parent: LinearLayout, name: String, key: String, def: Int) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cur = sp.getInt(key, 0).let { if (it == 0) def else it } and 0xFFFFFF
        val t = label(name, 13f, TXT, false)
        val e = android.widget.EditText(this).apply { setText(hex(cur)); setTextColor(cur or 0xFF000000.toInt()); textSize = 13f; setSingleLine() }
        row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(e, LinearLayout.LayoutParams(dp(110), -2))
        row.addView(chip("ใช้") {
            val c = parseColor(e.text.toString())
            if (c == null) e.error = "โค้ดสีไม่ถูกต้อง" else {
                sp.edit().putInt(key, c).apply(); e.setTextColor(c)
                if (key == "c_bull" || key == "c_bear") {
                    if (!sp.contains("c_bull") || sp.getInt("c_bull", 0) == 0) sp.edit().putInt("c_bull", 0xFF00FF00.toInt()).apply()
                    if (!sp.contains("c_bear") || sp.getInt("c_bear", 0) == 0) sp.edit().putInt("c_bear", 0xFFFF0000.toInt()).apply()
                    Vision.setColors(sp.getInt("c_bull", 0), sp.getInt("c_bear", 0)); colorRefresh()
                }
            }
        })
        parent.addView(row, lp(4))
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
            if (ok) sp.edit().putBoolean("setup_done", true).apply()
            ui.post { calibTv?.text = msg; calibTv?.setTextColor(if (ok) TEAL else 0xFFFBBF24.toInt()); colorRefresh() }
        }.start()
    }

    private fun toggleRow(parent: LinearLayout, title: String, key: String, def: Boolean = true) {
        val on = intArrayOf(android.R.attr.state_checked)
        val sw = Switch(this).apply {
            text = title; textSize = 14f; setTextColor(TXT); isChecked = sp.getBoolean(key, def)
            thumbTintList = ColorStateList(arrayOf(on, intArrayOf()), intArrayOf(TEAL, MUTED))
            trackTintList = ColorStateList(arrayOf(on, intArrayOf()), intArrayOf(0x6600E5FF, 0x33FFFFFF))
            setOnCheckedChangeListener { _, c -> sp.edit().putBoolean(key, c).apply() }
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(sw, lp(0))
    }

    // ---------- UI แบบแท็บ ----------
    private var hud: AssistantView? = null
    private var hudSub: TextView? = null
    private val telVals = LinkedHashMap<String, TextView>()
    private var wizard: LinearLayout? = null
    private val pages = ArrayList<View>()
    private val tabIcons = ArrayList<TextView>()
    private val tabNames = ArrayList<TextView>()
    private var curTab = 0
    private var web: WebView? = null
    private var webHolder: FrameLayout? = null
    private var webBar: ProgressBar? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var scan: ScanDialog? = null
    private var scanShowing = false
    private val DIARY_URL = "https://trade-diaryfx.blogspot.com/"
    private val DIARY_HOST = "trade-diaryfx.blogspot.com"
    private var sgGrade: TextView? = null
    private var sgHead: TextView? = null
    private var sgEntry: TextView? = null
    private var sgSl: TextView? = null
    private var sgTp: TextView? = null
    private var sgRr: TextView? = null
    private var sgWhy: TextView? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = fileCb
        fileCb = null
        cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
    }

    private fun mono(t: String, size: Float, color: Int, bold: Boolean = false): TextView =
        label(t, size, color, false).apply {
            typeface = if (bold) Fonts.bold(context) else Fonts.regular(context)
        }

    private fun pageBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(20), dp(18), dp(24))
    }

    private fun pageScroll(content: LinearLayout): ScrollView = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false; addView(content)
    }

    /** การ์ดที่พับเก็บได้ คืนค่า body ให้ใส่เนื้อหา */
    private fun section(parent: LinearLayout, title: String, startOpen: Boolean = false): LinearLayout {
        val box = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(title, 15f, TXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        val arrow = label(if (startOpen) "▾" else "▸", 18f, TEAL, true)
        head.addView(arrow)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (startOpen) View.VISIBLE else View.GONE
            setPadding(0, dp(12), 0, 0)
        }
        head.setOnClickListener {
            val open = body.visibility != View.VISIBLE
            body.visibility = if (open) View.VISIBLE else View.GONE
            arrow.text = if (open) "▾" else "▸"
        }
        box.addView(head, lp(0))
        box.addView(body, lp(0))
        parent.addView(box, lp())
        return body
    }

    private fun sub(parent: LinearLayout, title: String, desc: String) {
        parent.addView(label(title, 14f, TXT, true), lp(2))
        if (desc.isNotEmpty()) parent.addView(label(desc, 12f, MUTED, false), lp(10))
    }

    private fun gap(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(6), 0, dp(14)) })
    }

    private fun kvRow(parent: LinearLayout, key: String): TextView {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(mono(key, 12f, MUTED), LinearLayout.LayoutParams(dp(74), -2))
        val v = mono("--", 14f, TXT, true)
        row.addView(v, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(row, lp(7))
        return v
    }

    private fun buildUi() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        CrashLog.install(this)
        window.statusBarColor = BG; window.navigationBarColor = BG

        pages.clear(); tabIcons.clear(); tabNames.clear()
        pages.add(buildHomePage())
        pages.add(buildSignalsPage())
        pages.add(buildDiaryPage())
        pages.add(buildSettingsPage())
        val frame = FrameLayout(this)
        for (p in pages) frame.addView(p, FrameLayout.LayoutParams(-1, -1))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xF2060B18.toInt()); setPadding(0, dp(6), 0, dp(8))
        }
        val specs = listOf("⌂" to "หน้าหลัก", "◈" to "สัญญาณ", "✎" to "สมุดเทรด", "⚙" to "ตั้งค่า")
        for (i in specs.indices) {
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setOnClickListener { showTab(i) }
            }
            val ic = label(specs[i].first, 20f, MUTED, false).apply { gravity = Gravity.CENTER }
            val nm = label(specs[i].second, 10f, MUTED, true).apply { gravity = Gravity.CENTER }
            tab.addView(ic); tab.addView(nm)
            tabIcons.add(ic); tabNames.add(nm)
            nav.addView(tab, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = CyberBg(resources.displayMetrics.density) }
        screen.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        screen.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, dp(1)))
        screen.addView(nav, LinearLayout.LayoutParams(-1, -2))
        setContentView(screen)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val w = web
                if (curTab == 2 && w != null && w.canGoBack()) w.goBack()
                else if (curTab != 0) showTab(0)
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        showTab(0)
        refresh()
    }

    private fun showTab(i: Int) {
        curTab = i
        for (k in pages.indices) pages[k].visibility = if (k == i) View.VISIBLE else View.GONE
        for (k in tabIcons.indices) {
            val c = if (k == i) TEAL else MUTED
            tabIcons[k].setTextColor(c); tabNames[k].setTextColor(c)
        }
        pages[i].alpha = 0f
        pages[i].animate().alpha(1f).setDuration(180).start()
        if (i == 2) loadDiaryOnce()
    }

    // ================= หน้าหลัก (ไฮเทค) =================
    private fun buildHomePage(): View {
        val root = pageBox()

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply {
            val id = resources.getIdentifier("mt5z_icon", "drawable", packageName)
            if (id != 0) setImageResource(id)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(CARD, 12); clipToOutline = true
        }
        head.addView(logo, LinearLayout.LayoutParams(dp(46), dp(46)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(mono("MT5Z", 28f, TXT, true).apply { letterSpacing = 0.2f; setShadowLayer(24f, 0f, 0f, TEAL) })
        titles.addView(mono("SMC TERMINAL · v7", 11f, TEAL, false))
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val me = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { editProfile() }
        }
        val face = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CARD) }
            foreground = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), TEAL) }
            clipToOutline = true
        }
        meFace = face
        meName = label("", 11f, TXT, true).apply { maxLines = 1; maxWidth = dp(90); ellipsize = android.text.TextUtils.TruncateAt.END }
        me.addView(face, LinearLayout.LayoutParams(dp(46), dp(46)))
        me.addView(meName)
        head.addView(me)
        showProfile()
        root.addView(head, lp(14))

        // HUD + ฝนตัวอักษร
        // เรดาร์พื้นใส ลอยบนพื้นหลังแอป ปุ่มสแกนอยู่กลางวง
        val girl = AssistantView(this)
        hud = girl
        girl.setOnClickListener { Voice.say(this, Chat.tapLine()) }
        root.addView(girl, LinearLayout.LayoutParams(-1, dp(400)))

        mainBtn = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 17f
            typeface = Fonts.bold(context); setTextColor(Color.WHITE)
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CONFIRM); onMain() }
        }
        fun pill(label: String, onTap: (TextView) -> Unit) = TextView(this).apply {
            text = label; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(28).toFloat(); setStroke(dp(1), TEAL) }
            setOnClickListener { onTap(this) }
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(mainBtn, LinearLayout.LayoutParams(0, dp(56), 1f))
        controls.addView(pill("👂") {
            if (WakeWord.trained(this)) { WakeWord.clear(this); WakeWord.stop(); Toast.makeText(this, "ปิดคำปลุกแล้ว กดอีกครั้งเพื่อสอนใหม่", Toast.LENGTH_LONG).show() }
            else trainWake()
        }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { leftMargin = dp(10) })
        controls.addView(pill("🎤") { listen() }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { leftMargin = dp(10) })
        controls.addView(pill(if (Voice.enabled(this)) "🔊" else "🔇") { v -> v.text = if (Voice.toggle(this)) "🔊" else "🔇" },
            LinearLayout.LayoutParams(dp(56), dp(56)).apply { leftMargin = dp(10) })
        root.addView(controls, lp(8))

        hudSub = mono("", 11f, MUTED).apply { gravity = Gravity.CENTER }
        root.addView(hudSub, lp(12))

        // สถานะ + ปุ่มหลัก
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dot = View(this).apply { background = GradientDrawable().apply { setColor(MUTED); cornerRadius = dp(6).toFloat() } }
        row.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)))
        statusTv = mono("", 12f, TXT, true).apply { setPadding(dp(10), 0, 0, 0) }
        row.addView(statusTv)
        root.addView(row, lp(10))


        // ตัวช่วยตั้งค่าครั้งแรก
        val wz = card()
        wz.addView(mono("// SETUP · ตั้งค่าครั้งแรก", 12f, TEAL, true), lp(6))
        wz.addView(label("1) แคปหน้าจอ MT5 เต็มจอ แล้วกดเลือกภาพ\n2) ดูผล ✔ ในแท็บ ตั้งค่า\n3) กด เริ่มสแกน แล้วสลับไป MT5", 12f, MUTED, false)
            .apply { setLineSpacing(0f, 1.25f) }, lp(10))
        val wzRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wzRow.addView(chip("เลือกภาพแคปจอ") { pick.launch("image/*") })
        wzRow.addView(chip("ดูผล") { showTab(3) })
        wzRow.addView(chip("ซ่อน") { sp.edit().putBoolean("setup_done", true).apply(); wz.visibility = View.GONE })
        wz.addView(wzRow, lp(0))
        wizard = wz
        root.addView(wz, lp())

        // ข้อมูลสด
        val tel = card()
        tel.addView(mono("> LIVE TELEMETRY", 12f, TEAL, true), lp(8))
        telVals.clear()
        for (k in listOf("TREND", "PRICE", "LAST", "ZONES", "SESSION", "BIAS", "PLAN")) {
            telVals[k] = kvRow(tel, k)
        }
        root.addView(tel, lp())

        val community = label("เข้าร่วม MT5Z OFFICIAL COMMUNITY", 14f, 0xFF3DDC84.toInt(), true).apply {
            gravity = Gravity.CENTER; background = rounded(0xCC07241A.toInt(), 14, 0xFF1F8F5A.toInt())
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setOnClickListener { openUrl(LINE_URL) }
        }
        root.addView(community, lp())

        // ควบคุมด่วน
        val qc = card()
        qc.addView(mono("> QUICK CONTROL", 12f, TEAL, true), lp(8))
        qc.addView(label("เทรนด์ TF ใหญ่ (ดูเองแล้วบอกแอป เพื่อทำเครื่องหมาย \"สวน\")", 12f, MUTED, false), lp(8))
        val htfTv = mono("", 13f, TEAL, true)
        fun htfRefresh() {
            val dd = sp.getInt("htf_dir", 0)
            htfTv.text = if (dd == 0) "ตอนนี้: ปิดอยู่" else "ตอนนี้: " + (sp.getString("htf_name", "H1") ?: "H1") + (if (dd > 0) " ▲ ขาขึ้น" else " ▼ ขาลง")
        }
        htfRefresh()
        qc.addView(htfTv, lp(8))
        val hr1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (nm in listOf("M15", "H1", "H4", "D1")) hr1.addView(chip(nm) { sp.edit().putString("htf_name", nm).apply(); htfRefresh() })
        qc.addView(hr1, lp(8))
        val hr2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hr2.addView(chip("ปิด") { sp.edit().putInt("htf_dir", 0).apply(); htfRefresh() })
        hr2.addView(chip("▲ ขึ้น") { sp.edit().putInt("htf_dir", 1).apply(); htfRefresh() })
        hr2.addView(chip("▼ ลง") { sp.edit().putInt("htf_dir", -1).apply(); htfRefresh() })
        qc.addView(hr2, lp(8))
        toggleRow(qc, "แจ้งเตือน (สัญญาณ · เข้าโซน · กวาดสภาพคล่อง)", "f_alert")
        toggleRow(qc, "เปิด MT5 อัตโนมัติเมื่อกดเริ่ม", "f_mt5")
        root.addView(qc, lp())

        root.addView(mono("ตัวช่วยดูกราฟเท่านั้น ไม่ใช่คำแนะนำการซื้อขาย · ไม่ส่งคำสั่งเทรด", 10f, MUTED).apply {
            gravity = Gravity.CENTER
        }, lp(0))
        return pageScroll(root)
    }

    // ================= สัญญาณ =================
    private fun buildSignalsPage(): View {
        val root = pageBox()
        root.addView(mono("// SIGNAL PLAN", 12f, TEAL, true), lp(4))
        root.addView(label("สัญญาณ", 24f, TXT, true), lp(14))

        val plan = card()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sgGrade = mono("--", 32f, MUTED, true).apply {
            gravity = Gravity.CENTER; background = rounded(0xFF11213A.toInt(), 16, LINE)
        }
        top.addView(sgGrade, LinearLayout.LayoutParams(dp(72), dp(72)))
        sgHead = label("", 15f, TXT, true).apply { setPadding(dp(14), 0, 0, 0) }
        top.addView(sgHead, LinearLayout.LayoutParams(0, -2, 1f))
        plan.addView(top, lp(14))
        sgEntry = kvRow(plan, "ENTRY")
        sgSl = kvRow(plan, "SL")
        sgTp = kvRow(plan, "TP")
        sgRr = kvRow(plan, "R:R")
        sgWhy = label("", 12f, MUTED, false).apply { setLineSpacing(0f, 1.3f) }
        plan.addView(sgWhy, lp(0))
        root.addView(plan, lp())

        val rrc = card()
        rrc.addView(label("เป้าหมาย TP", 15f, TXT, true), lp(2))
        rrc.addView(label("TP = ระยะเสี่ยง (Entry ถึง SL) × ตัวคูณ", 12f, MUTED, false), lp(8))
        val rrTv = mono("", 13f, TEAL, true)
        fun rrRefresh() { rrTv.text = "ตอนนี้ R:R 1:" + sp.getFloat("plan_rr", 2f).toString() }
        rrRefresh()
        rrc.addView(rrTv, lp(8))
        val rrRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in listOf(1.5f, 2f, 3f)) rrRow.addView(chip("1:" + v.toString()) { sp.edit().putFloat("plan_rr", v).apply(); rrRefresh() })
        rrc.addView(rrRow, lp(0))
        root.addView(rrc, lp())

        val st = card()
        st.addView(label("บันทึกผล & สถิติ", 15f, TXT, true), lp(4))
        st.addView(label("เร็วๆ นี้ (รอบถัดไป): เก็บทุกแผนพร้อมผลชน TP/SL และสรุป win rate แยกตามเกรด", 12f, MUTED, false), lp(0))
        root.addView(st, lp())

        root.addView(label("เกรด A/B/C นับจากเงื่อนไขที่แอปเห็นบนจอ ยังไม่ผ่านการพิสูจน์ด้วยสถิติ ใช้เป็นตัวช่วยประกอบการตัดสินใจเท่านั้น ไม่ใช่คำแนะนำซื้อขาย", 11f, MUTED, false), lp(0))
        return pageScroll(root)
    }

    private fun refreshSignals(fresh: Boolean) {
        val p = Live.plan
        val on = CaptureService.active
        if (!fresh || p == null) {
            sgGrade?.text = "--"; sgGrade?.setTextColor(MUTED)
            sgHead?.text = if (!on) "ยังไม่ได้เริ่มสแกน" else if (!fresh) "กำลังรอข้อมูลจากกราฟ…" else "ยังไม่มีแผน — รอทิศหลักและโซนใกล้ราคา"
            sgEntry?.text = "--"; sgSl?.text = "--"; sgTp?.text = "--"; sgRr?.text = "--"
            sgWhy?.text = ""
            return
        }
        val gc = when (p.grade) { "A" -> 0xFF00E5FF.toInt(); "B" -> 0xFF60A5FA.toInt(); "C" -> 0xFFFBBF24.toInt(); else -> MUTED }
        sgGrade?.text = p.grade; sgGrade?.setTextColor(gc)
        sgHead?.text = (if (p.dir > 0) "ซื้อ (Buy Limit)" else "ขาย (Sell Limit)") + "\nโซน " + p.zone + " · ผ่าน " + p.score + "/" + p.max
        sgEntry?.text = p.entry; sgSl?.text = p.sl; sgTp?.text = p.tp; sgRr?.text = p.rr
        val sb = StringBuilder()
        for (s in p.ok) sb.append("✔ ").append(s).append('\n')
        for (s in p.no) sb.append("· ").append(s).append('\n')
        if (p.grade == "-") sb.append("\nยังไม่ผ่านเกณฑ์ขั้นต่ำ (ต้องได้ 4/").append(p.max).append(" ขึ้นไป)")
        sgWhy?.text = sb.toString().trimEnd()
    }

    // ================= สมุดเทรด (WebView) =================
    private fun buildDiaryPage(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(0, dp(30), 0, 0) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(6)) }
        bar.addView(chip("◀") { val w = web; if (w != null && w.canGoBack()) w.goBack() })
        bar.addView(chip("⟳ รีโหลด") { web?.reload() })
        bar.addView(chip("เปิดใน Chrome") { openUrl(DIARY_URL) })
        box.addView(bar, LinearLayout.LayoutParams(-1, -2))
        webBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(TEAL); visibility = View.GONE
        }
        box.addView(webBar, LinearLayout.LayoutParams(-1, dp(3)))
        val holder = FrameLayout(this)
        webHolder = holder
        box.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        return box
    }

    private fun loadDiaryOnce() {
        if (web != null) return
        val holder = webHolder ?: return
        val w = makeWeb()
        web = w
        holder.addView(w, FrameLayout.LayoutParams(-1, -1))
        w.loadUrl(DIARY_URL)
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb(): WebView {
        val w = WebView(this)
        w.setBackgroundColor(BG)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        CookieManager.getInstance().setAcceptCookie(true)
        w.addJavascriptInterface(DiaryBridge(), "MT5ZBridge")
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                val host = req.url.host ?: ""
                if (host == DIARY_HOST) return false
                openUrl(req.url.toString())
                return true
            }
            override fun onPageFinished(v: WebView, url: String?) { webBar?.visibility = View.GONE }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) {
                webBar?.progress = p
                webBar?.visibility = if (p in 1..99) View.VISIBLE else View.GONE
            }
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { fileChooser.launch(params.createIntent()); true } catch (e: Throwable) { fileCb = null; false }
            }
        }
        w.setDownloadListener { url, _, cd, mime, _ -> handleDownload(url, cd, mime) }
        return w
    }

    private fun handleDownload(url: String, cd: String?, mime: String?) {
        val mt = if (mime.isNullOrEmpty()) "application/octet-stream" else mime
        val name = URLUtil.guessFileName(url, cd, mt).replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (url.startsWith("blob:")) {
            val js = "(function(){var x=new XMLHttpRequest();x.open('GET','" + url + "',true);x.responseType='blob';" +
                "x.onload=function(){var r=new FileReader();r.onloadend=function(){MT5ZBridge.save('" + name + "','" + mt +
                "',String(r.result).split(',')[1]);};r.readAsDataURL(x.response);};x.send();})();"
            web?.evaluateJavascript(js, null)
        } else if (url.startsWith("http")) {
            try {
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                val rq = DownloadManager.Request(Uri.parse(url)).setMimeType(mt).setTitle(name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                dm.enqueue(rq)
                Toast.makeText(this, "กำลังดาวน์โหลด $name", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) { openUrl(url) }
        }
    }

    inner class DiaryBridge {
        @JavascriptInterface
        fun save(name: String, mime: String, b64: String) {
            try {
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                if (bytes.size > 20 * 1024 * 1024) throw RuntimeException("ไฟล์ใหญ่เกินไป")
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ui.post { Toast.makeText(this@MainActivity, "บันทึกไฟล์แล้วในโฟลเดอร์ Download: $name", Toast.LENGTH_LONG).show() }
                }
            } catch (e: Throwable) {
                ui.post { Toast.makeText(this@MainActivity, "บันทึกไฟล์ไม่สำเร็จ: " + (e.message ?: ""), Toast.LENGTH_LONG).show() }
            }
        }
    }

    // ================= ตั้งค่า (จัดกลุ่ม พับเก็บได้) =================
    private fun buildSettingsPage(): View {
        val root = pageBox()
        root.addView(mono("// SETTINGS", 12f, TEAL, true), lp(4))
        root.addView(label("ตั้งค่า", 24f, TXT, true), lp(14))

        // 1) ตั้งค่าจากภาพ + พื้นที่ชาร์ต
        val s1 = section(root, "ตั้งค่าจากภาพ · พื้นที่ชาร์ต", true)
        sub(s1, "ตั้งค่าอัตโนมัติจากภาพ", "แคปหน้าจอ MT5 (เต็มจอ ไม่ครอป ตอนยังไม่เปิดโอเวอร์เลย์) แล้วเลือกภาพ แอปจะหาขอบกราฟ แกนราคา และสีแท่งให้")
        s1.addView(chip("เลือกภาพแคปจอ MT5") { pick.launch("image/*") }, lp(8))
        calibTv = label("", 13f, MUTED, false).apply { setLineSpacing(0f, 1.2f) }
        s1.addView(calibTv, lp(8))
        colorTv = label("", 12f, MUTED, false)
        colorRefresh()
        s1.addView(colorTv, lp(6))
        s1.addView(chip("ใช้สีมาตรฐาน (เขียวสด/แดงสด)") {
            sp.edit().putInt("c_bull", 0).putInt("c_bear", 0).apply(); Vision.setColors(0, 0); colorRefresh()
        }, lp(8))
        gap(s1)
        sub(s1, "พื้นที่ชาร์ต", "ให้กรอบครอบกราฟและแกนราคาพอดี (มีผลเมื่อกดเริ่มใหม่)")
        slider(s1, "ขอบบน", "top", 0.17f, 5, 40)
        slider(s1, "ขอบล่าง", "bottom", 0.84f, 60, 95)
        slider(s1, "จุดเริ่มแกนราคา", "axisX", 0.83f, 60, 95)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(chip("มือถือแนวตั้ง") { setSeeks(17, 84, 83) })
        chips.addView(chip("กราฟเต็มจอ") { setSeeks(10, 88, 85) })
        s1.addView(chips, lp(8))
        gap(s1)
        sub(s1, "รหัสสีที่ต้องตั้งใน MT5", "ถ้าอยากใช้สีมาตรฐาน ตั้งทั้งตัวแท่งและขอบ/ไส้ตามนี้ (หรือแคปภาพให้แอปใช้สีของคุณเอง)")
        colorRow(s1, "แท่งขึ้น (เขียวสด)", 0x00FF00, "0, 255, 0")
        colorRow(s1, "แท่งลง (แดงสด)", 0xFF0000, "255, 0, 0")
        colorRow(s1, "พื้นหลัง (ดำ)", 0x000000, "0, 0, 0")

        // 2) แดนบอด
        val s2 = section(root, "แดนบอด")
        sub(s2, "พื้นที่ที่ไม่ให้แอปอ่าน", "ครอบส่วนที่ไม่อยากให้นับเป็นแท่ง เช่น แผงอินดิเคเตอร์อื่น ปุ่ม หรือข้อความสี จะมีกรอบเทาแสดงบนจอ มีผลรอบอัปเดตถัดไป")
        toggleRow(s2, "เปิดแดนบอด", "f_blind", false)
        slider(s2, "ซ้าย", "bl_x0", 0f, 0, 100)
        slider(s2, "บน", "bl_y0", 0.10f, 0, 100)
        slider(s2, "ขวา", "bl_x1", 0.35f, 0, 100)
        slider(s2, "ล่าง", "bl_y1", 0.20f, 0, 100)
        val bp = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun setBlind(a: Int, b: Int, c: Int, dd: Int) { setSeekKey("bl_x0", a); setSeekKey("bl_y0", b); setSeekKey("bl_x1", c); setSeekKey("bl_y1", dd) }
        bp.addView(chip("มุมบนซ้าย") { setBlind(0, 10, 40, 20) })
        bp.addView(chip("แถบบน") { setBlind(0, 5, 100, 15) })
        bp.addView(chip("มุมล่างซ้าย") { setBlind(0, 70, 35, 85) })
        s2.addView(bp, lp(0))

        // 3) การแสดงผล
        val s3 = section(root, "การแสดงผล")
        sub(s3, "ฟีเจอร์ที่แสดง", "")
        toggleRow(s3, "BOS / MSS / CISD", "f_sig")
        toggleRow(s3, "FVG (ช่องว่างราคา)", "f_fvg")
        toggleRow(s3, "Order Block (OB)", "f_ob")
        toggleRow(s3, "Demand / Supply (DZ / SZ)", "f_dm")
        toggleRow(s3, "แดชบอร์ด (เทรนด์ · แผน)", "f_dash")
        toggleRow(s3, "สภาพคล่อง EQH / EQL", "f_liq")
        toggleRow(s3, "ข่าว USD สำคัญ", "f_news")
        toggleRow(s3, "ส่งจุดเข้าให้กลุ่ม (คู่เงิน TF ราคา ไม่ส่งภาพ)", "f_share")
        fun spTxt() = "สเปรดสำหรับ SL ฝั่ง SELL: " + String.format(java.util.Locale.US, "%.2f", sp.getFloat("spread", 0.30f))
        val spTv = label(spTxt(), 13f, TXT, false)
        s3.addView(spTv, lp(8))
        val spRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in listOf(0.15f, 0.30f, 0.50f, 0.80f)) spRow.addView(chip(String.format(java.util.Locale.US, "%.2f", v)) { sp.edit().putFloat("spread", v).apply(); spTv.text = spTxt() })
        s3.addView(spRow, lp(0))
        toggleRow(s3, "ช่วงตลาด เอเชีย/ลอนดอน/นิวยอร์ก", "f_sess")
        toggleRow(s3, "ปุ่มลอย SMC / โซน / แผง (ลากย้ายได้)", "f_bar")
        gap(s3)
        sub(s3, "ธีมโอเวอร์เลย์", "เลือกชุดสี ความโปร่งใสของโซน และขนาดตัวอักษร")
        val thTv = mono("", 13f, TEAL, true)
        fun thRefresh() { thTv.text = "ธีมตอนนี้: " + Theme.names[sp.getInt("th_theme", 0).coerceIn(0, 3)] }
        thRefresh()
        s3.addView(thTv, lp(8))
        val tr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, nm) in Theme.names.withIndex()) tr.addView(chip(nm) { sp.edit().putInt("th_theme", i).apply(); thRefresh() })
        s3.addView(tr, lp(8))
        slider(s3, "ความทึบของโซน", "th_alpha", 0.14f, 5, 60)
        sub(s3, "โค้ดสี", "พิมพ์ #00FF00 หรือ 0,255,0 หรือ clrLime แล้วกดใช้")
        val rows = listOf(Triple("แท่งขึ้น (ให้ตรงกับ MT5)", "c_bull", 0x00FF00), Triple("แท่งลง (ให้ตรงกับ MT5)", "c_bear", 0xFF0000),
            Triple("พื้นหลังแดชบอร์ด", "c_dbg", 0x080C12), Triple("FVG", "c0", 0xB464FF), Triple("OB", "c1", 0xFFC800),
            Triple("DZ", "c2", 0x00AAFF), Triple("SZ", "c3", 0xFF8C00), Triple("CISD", "c5", 0xFF40FF), Triple("BOS/CHoCH", "c6", 0x00E5FF),
            Triple("EQH", "c_eqh", 0xFF9AA2), Triple("EQL", "c_eql", 0x9AE6B4), Triple("กวาด LQ $$$", "c_lq", 0xFFFF00),
            Triple("BUY", "c_buy", 0x00E5FF), Triple("SELL", "c_sell", 0xE040FB),
            Triple("โซน HTF ขาขึ้น", "c_up", 0x40E0D0), Triple("โซน HTF ขาลง", "c_down", 0xFF7A3C))
        for ((nm, key, def) in rows) codeRow(s3, nm, key, def)
        s3.addView(chip("คืนสีเดิม") {
            val e = sp.edit(); for ((_, k, _) in rows) e.remove(k); e.apply()
            Vision.setColors(0, 0); colorRefresh(); android.widget.Toast.makeText(this, "คืนสีเดิมแล้ว", android.widget.Toast.LENGTH_SHORT).show()
        }, lp(8))
        slider(s3, "ขนาดตัวอักษรบนกราฟ", "th_scale", 1.0f, 80, 160)

        // 4) การวิเคราะห์
        val s4 = section(root, "การวิเคราะห์ · ความจำ")
        sub(s4, "ความไวโครงสร้าง (Swing)", "น้อย = จับสัญญาณไวแต่ผิดง่าย · มาก = ช้าแต่นิ่งกว่า")
        val stepRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val num = label(sp.getInt("swing", 2).toString(), 22f, TXT, true).apply { gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(26), 0) }
        stepRow.addView(chip("−") { val v = (sp.getInt("swing", 2) - 1).coerceIn(1, 6); sp.edit().putInt("swing", v).apply(); num.text = v.toString() })
        stepRow.addView(num)
        stepRow.addView(chip("+") { val v = (sp.getInt("swing", 2) + 1).coerceIn(1, 6); sp.edit().putInt("swing", v).apply(); num.text = v.toString() })
        s4.addView(stepRow, lp(8))
        gap(s4)
        sub(s4, "รอบอัปเดตและความจำโซน", "ทุกกี่วินาทีให้อ่านกราฟใหม่ (โอเวอร์เลย์จะหายแวบหนึ่งตอนอัปเดต) แอปจำโซนไว้ในเครื่อง 24 ชม.")
        val rfTv = mono("", 13f, TEAL, true)
        fun rfRefresh() { val v = sp.getInt("refresh", 5); rfTv.text = if (v == 0) "อัปเดตตอนจอเลื่อนเท่านั้น" else "อัปเดตทุก $v วินาที" }
        rfRefresh()
        s4.addView(rfTv, lp(8))
        val rr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in listOf(0, 5, 10, 20, 30, 60)) rr.addView(chip(if (v == 0) "ปิด" else "$v วิ") { sp.edit().putInt("refresh", v).apply(); rfRefresh() })
        s4.addView(rr, lp(8))
        s4.addView(chip("ล้างความจำโซน") {
            try { java.io.File(filesDir, "memory3.csv").delete() } catch (e: Throwable) { }
            Toast.makeText(this, "ล้างแล้ว (หยุดแล้วเริ่มใหม่เพื่อใช้ค่าว่าง)", Toast.LENGTH_SHORT).show()
        }, lp(0))

        // 5) เครื่องคิดไม้
        val s5 = section(root, "เครื่องคิดขนาดไม้")
        sub(s5, "คิดจากทุน % ความเสี่ยง และระยะ SL", "SL อยู่ที่ขอบโซนใกล้สุดตามทิศ แสดงในแผง (เป็นตัวช่วยคำนวณ ไม่ใช่คำแนะนำ)")
        toggleRow(s5, "เปิดเครื่องคิดไม้", "f_calc", false)
        numField(s5, "ทุน (หน่วยเงินเดียวกับบัญชี)", "calc_cap", 0f)
        numField(s5, "เสี่ยงต่อไม้ (%)", "calc_risk", 1f)
        val valEt = numField(s5, "มูลค่าต่อ 1 ล็อต เมื่อราคาเคลื่อน 1.00", "calc_val", 100f)
        val pr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pr.addView(chip("ทอง 100") { valEt.setText("100.0") })
        pr.addView(chip("EURUSD 100000") { valEt.setText("100000.0") })
        pr.addView(chip("BTC 1") { valEt.setText("1.0") })
        s5.addView(pr, lp(0))

        // 6) วิธีใช้
        val s6 = section(root, "วิธีใช้ · เช็กลิสต์")
        sub(s6, "ก่อนใช้งานใน MT5", "")
        val tipText = "✔ แท่งขึ้น = เขียวสด (0,255,0)  แท่งลง = แดงสด (255,0,0)  พื้นหลังดำ\n" +
            "✔ ปิดเส้น Bid/Ask กับ Grid และลบกล่อง OB/FVG ของอินดิเคเตอร์อื่น\n" +
            "✔ ใช้แนวตั้ง ซูมให้แท่งมีช่องว่าง ล็อก Timeframe\n" +
            "✔ กดเริ่มสแกน → สลับไป MT5 → ทิ้งจอนิ่ง 1-2 วินาที เส้นจะขึ้นเอง"
        s6.addView(label(tipText, 13f, MUTED, false).apply { setLineSpacing(0f, 1.25f) }, lp(8))
        gap(s6)
        sub(s6, "วิธีใช้งานแอป", "")
        val gt = "1. ตั้ง MT5: ปิด Grid และเส้น Bid/Ask, ใช้แนวตั้ง, ล็อก Timeframe, ซูมให้แท่งมีช่องว่าง สีแท่งใช้มาตรฐานหรือแคปภาพให้แอปใช้สีของคุณก็ได้\n\n" +
            "2. ตั้งค่าอัตโนมัติ: แคปหน้าจอ MT5 เต็มจอ (ตอนยังไม่กดเริ่ม) → \"เลือกภาพแคปจอ MT5\" → แอปตั้งขอบกราฟ แกนราคา และสีแท่งให้\n\n" +
            "3. กด \"เริ่มสแกน\" → อนุญาต \"แสดงทับแอปอื่น\" (กดไม่ได้: ตั้งค่า → แอป → MT5Z → ⋮ → อนุญาตการตั้งค่าที่จำกัด) → เลือกจับภาพ \"ทั้งหน้าจอ\"\n\n" +
            "4. สลับไป MT5 ทิ้งจอนิ่ง 1-2 วินาที เส้นและโซนจะขึ้นเอง เลื่อน/ซูมแล้วรอให้นิ่งอีกครั้ง\n\n" +
            "5. ปุ่มลอยด้านข้าง: SMC = เปิด/ปิดทั้งหมด · โซน = ซ่อนกล่อง · แผง = ซ่อนแผงข้อมูล ลากย้ายที่แถบ ≡\n\n" +
            "6. ความหมาย: BOS ทะลุโครงสร้างตามเทรนด์ · CHoCH เปลี่ยนโครงสร้าง · CISD เปลี่ยนทิศการส่งราคา · FVG ช่องว่างราคา · OB Order Block · DZ/SZ โซนดีมานด์/ซัพพลาย · EQH/EQL แนวสภาพคล่อง (⚡กวาด = ไส้ทะลุแล้วปิดกลับ) · \"สวน\" = สัญญาณสวน TF ใหญ่\n\n" +
            "7. แจ้งเตือน: เด้งเมื่อมีสัญญาณใหม่ ราคาเข้าโซน กวาดสภาพคล่อง หรือมีแผนเกรด A/B ใหม่\n\n" +
            "8. ถ้าไม่ขึ้น: เช็กสีแท่ง, เลือกภาพแคปจอใหม่, ซูมออกให้เห็นแท่ง 20 แท่งขึ้นไป, ใช้แดนบอดกันส่วนที่รบกวน, ตั้งแบตเตอรี่ของแอปเป็น \"ไม่จำกัด\"\n\n" +
            "ไม่ใช้งานให้กดหยุด เพราะระหว่างทำงานแอปเห็นหน้าจอทั้งหมด · แอปเป็นตัวช่วยดูกราฟ ไม่ใช่คำแนะนำการซื้อขาย"
        s6.addView(label(gt, 13f, MUTED, false).apply { setLineSpacing(0f, 1.25f) }, lp(0))

        // 7) ผู้พัฒนา + error
        val s7 = section(root, "บัญชี · ผู้พัฒนา · ข้อผิดพลาด")
        s7.addView(label(DEV_NAME, 18f, TEAL, true), lp(10))
        s7.addView(label("ติดตามข่าว อัปเดต และแจ้งปัญหาได้ที่กลุ่ม", 12f, MUTED, false), lp(8))
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        links.addView(chip("MT5Z Community") { openUrl(LINE_URL) })
        links.addView(chip("Facebook") { openUrl(FB_URL) })
        s7.addView(links, lp(8))
        gap(s7)
        s7.addView(label("โปรไฟล์ของเครื่องนี้", 13f, TXT, false), lp(8))
        s7.addView(chip("แก้ไขชื่อ / รูป") { editProfile() }, lp(8))
        val crash = sp.getString("crash", null)
        if (crash != null) {
            gap(s7)
            s7.addView(label("แอปปิดเองครั้งล่าสุด (ส่งข้อความนี้ให้ช่วยแก้)", 13f, RED, true), lp(6))
            val ct = label(crash, 10f, MUTED, false).apply { setTextIsSelectable(true) }
            s7.addView(ct, lp(8))
            s7.addView(chip("ล้างข้อความ") { sp.edit().remove("crash").apply(); ct.visibility = View.GONE }, lp(0))
        }

        root.addView(mono("ตัวช่วยดูกราฟเท่านั้น ไม่ใช่คำแนะนำการซื้อขาย · ไม่ส่งคำสั่งเทรด", 10f, MUTED).apply {
            gravity = Gravity.CENTER
        }, lp(0))
        return pageScroll(root)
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
        statusTv?.text = if (on) "ONLINE · สลับไปดู MT5 ได้เลย" else "STANDBY · หยุดอยู่"
        (dot?.background as? GradientDrawable)?.setColor(if (on) TEAL else MUTED)
        mainBtn?.text = if (on) "■  หยุดสแกน" else "▶  เริ่มสแกน"
        mainBtn?.background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dp(100).toFloat()
            colors = if (on) intArrayOf(0xFFB91C3C.toInt(), 0xFF3B0A18.toInt()) else intArrayOf(0xFF0B3A2A.toInt(), 0xFF04160F.toInt())
            setStroke(dp(2), if (on) 0xFFFF8097.toInt() else 0xFF3DFFA0.toInt())
        }
        refreshLive()
    }

    private fun refreshLive() {
        val on = CaptureService.active
        val fresh = on && Live.updatedAt > 0L
        val up = 0xFF40E0D0.toInt(); val down = 0xFFFF7A3C.toInt()
        fun put(k: String, v: String, c: Int) { val tv = telVals[k]; if (tv != null) { tv.text = v; tv.setTextColor(c) } }

        if (!fresh) {
            val msg = if (on) "รอข้อมูล…" else "--"
            for (k in telVals.keys.toList()) put(k, msg, MUTED)
        } else {
            put("TREND", when (Live.trend) { 1 -> "▲ BULLISH"; -1 -> "▼ BEARISH"; else -> "– SIDEWAYS" },
                when (Live.trend) { 1 -> up; -1 -> down; else -> TXT })
            put("PRICE", Live.price, TXT)
            put("LAST", Live.last, TXT)
            put("ZONES", Live.zones.toString() + " โซน · " + Live.signals + " สัญญาณ", TXT)
            put("SESSION", Live.session, TXT)
            put("BIAS", Live.bias.removePrefix("แผน: "), TXT)
            val p = Live.plan
            if (p == null) put("PLAN", "ยังไม่มี", MUTED)
            else put("PLAN", (if (p.dir > 0) "BUY " else "SELL ") + p.entry + " · " + p.grade,
                if (p.grade == "A") up else if (p.grade == "-") MUTED else 0xFFFBBF24.toInt())
        }

        val hv = hud
        if (hv != null) {
            hv.online = on
            hv.title = if (!on) "STANDBY" else if (fresh) "ONLINE" else "SCANNING"
            hv.sub = if (fresh) Live.price else if (on) "waiting for chart…" else "tap START"
        }
        hudSub?.text = if (!on) "กดเริ่มสแกน หรือกดไมค์แล้วสั่งด้วยเสียง"
            else "ทิ้งจอ MT5 ให้นิ่ง 1-2 วินาที เส้นจะขึ้นเอง"
        wizard?.visibility = if (sp.getBoolean("setup_done", false)) View.GONE else View.VISIBLE
        refreshSignals(fresh)
    }

    private fun scanScript(): List<String> {
        val top = Math.round(sp.getFloat("top", 0.17f) * 100)
        val bottom = Math.round(sp.getFloat("bottom", 0.84f) * 100)
        val axis = Math.round(sp.getFloat("axisX", 0.83f) * 100)
        val sw = sp.getInt("swing", 2)
        val rf = sp.getInt("refresh", 5)
        val htf = sp.getInt("htf_dir", 0)
        val htfTxt = if (htf == 0) "OFF" else (sp.getString("htf_name", "H1") ?: "H1") + (if (htf > 0) " ▲" else " ▼")
        var mem = 0
        try {
            val f = java.io.File(filesDir, "memory3.csv")
            if (f.exists()) mem = f.readLines().size
        } catch (e: Throwable) { }
        return listOf(
            "\$ mt5z --start --engine smc-v6",
            "[ OK ] capture pipeline armed",
            "> chart area top=$top% bot=$bottom% axis=$axis%",
            "> swing=$sw refresh=" + (if (rf == 0) "on-move" else rf.toString() + "s"),
            "> htf bias: $htfTxt",
            "> chart memory: $mem records",
            "> scanning BOS / MSS / CISD",
            "> mapping FVG · OB · DZ · SZ",
            "> liquidity EQH/EQL sweep check",
            "[ OK ] overlay ready → MT5"
        )
    }

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val q = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (q != null) handleVoice(q)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val wanted = intent.getIntExtra("tab", -1)
        if (wanted >= 0) showTab(wanted)
    }

    private fun listen() {
        News.refresh(sp)
        try {
            speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "พูดได้เลยค่ะ"))
        } catch (e: Throwable) {
            Toast.makeText(this, "เครื่องนี้ไม่มีระบบฟังเสียง", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleVoice(q: String) {
        Chat.handle(this, q) { a -> act(a) }
    }

    private fun act(a: Reply) {
        Voice.say(this, a.text, a.pose)
        when (a.cmd) {
            "start" -> if (!CaptureService.active) onMain()
            "stop" -> if (CaptureService.active) onMain()
            "signal" -> showTab(1)
            "journal" -> showTab(2)
            "settings" -> showTab(3)
            else -> CaptureService.voice(a.cmd)
        }
    }

    private fun onMain() {
        if (CaptureService.active) {
            stopService(Intent(this, CaptureService::class.java))
            Live.clear()
            ui.postDelayed({ refresh() }, 500)
            return
        }
        if (scanShowing) return
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "อนุญาต 'แสดงทับแอปอื่น' แล้วกดเริ่มอีกครั้ง", Toast.LENGTH_LONG).show()
            return
        }
        scanShowing = true
        val dlg = ScanDialog(this, scanScript(),
            onDone = {
                scanShowing = false
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                capture.launch(mpm.createScreenCaptureIntent())
            },
            onCancel = { scanShowing = false })
        scan = dlg
        dlg.show()
    }

    private var nextChat = 0L
    private val poll = object : Runnable { override fun run() {
        refresh()
        // น้องชวนคุยเองเป็นระยะ ให้ดูมีชีวิต
        val now = android.os.SystemClock.uptimeMillis()
        if (nextChat == 0L) nextChat = now + 60_000L
        else if (now > nextChat && curTab == 0 && !Voice.busy()) {
            Voice.say(this@MainActivity, Chat.idleLine())
            nextChat = now + (60_000L..120_000L).random()
        }
        ui.postDelayed(this, 1000)
    } }
    override fun onResume() { super.onResume(); Lic.guard(this); showProfile(); web?.onResume(); ui.post(poll) }
    override fun onPause() { super.onPause(); web?.onPause(); ui.removeCallbacks(poll) }
    override fun onDestroy() {
        scan?.cancelQuiet()
        val w = web
        if (w != null) {
            (w.parent as? android.view.ViewGroup)?.removeView(w)
            w.destroy()
        }
        web = null
        super.onDestroy()
    }
}
