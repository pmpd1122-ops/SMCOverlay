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
import android.view.View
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

        fun pick(kind: String, k: Int) = out.filter { it.kind == kind }.sortedBy { it.from }.takeLast(k)
        return pick("FVG", 4) + pick("OB", 2) + pick("DM", 2) + pick("SP", 2)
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
data class Axis(val a: Double, val b: Double) {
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
        val ys = ArrayList<Double>(); val ps = ArrayList<Double>()
        for (blk in res.textBlocks) for (ln in blk.lines) {
            val v = ln.text.replace(",", "").replace(" ", "").toDoubleOrNull() ?: continue
            val bx = ln.boundingBox ?: continue
            ys.add(bx.centerY() / scale + yOffset.toDouble()); ps.add(v)
        }
        val f = fit(ys, ps) ?: return null
        // ตัดค่าที่เพี้ยน (เช่น ป้ายราคาปัจจุบัน) แล้วฟิตใหม่
        val ys2 = ArrayList<Double>(); val ps2 = ArrayList<Double>()
        for (i in ys.indices) if (Math.abs(ps[i] - f.price(ys[i])) / Math.abs(f.a) < 25) { ys2.add(ys[i]); ps2.add(ps[i]) }
        return fit(ys2, ps2) ?: f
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
    private val dbg = Paint().apply { color = Color.argb(185, 0, 0, 0) }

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
            c.drawRoundRect(d.x, d.y, d.x + d.w, d.y + h, 14f, 14f, dbg)
            for ((i, l) in d.lines.withIndex()) {
                dtxt.color = l.second
                c.drawText(l.first, d.x + 14f, d.y + 40f + i * 38f, dtxt)
            }
        }
        txt.color = Color.WHITE
        val sw = txt.measureText(status)
        c.drawRect(8f, 60f, sw + 24f, 112f, bg)
        c.drawText(status, 16f, 98f, txt)
    }
}

class CaptureService : Service() {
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
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        val sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        top = sp.getFloat("top", .12f); bottom = sp.getFloat("bottom", .78f)
        axisX = sp.getFloat("axisX", .88f); swing = sp.getInt("swing", 2)
        interval = sp.getLong("interval", 1000L)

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
        bg.postDelayed(tick, 800)
        return START_NOT_STICKY
    }

    private var lastSig: IntArray? = null
    private var lastFull: Bitmap? = null
    private var stable = 0
    private var drawn = false
    private val needStable = 3   // จำนวนรอบ (≈ วินาที) ที่จอต้องนิ่งก่อนวาด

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

    private val dashLines = 9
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

        val bars = cs.map { c ->
            val hi = axis.price((c.top + ct).toDouble()); val lo = axis.price((c.bottom + ct).toDouble())
            val bt = axis.price((c.bodyTop + ct).toDouble()); val bb = axis.price((c.bodyBottom + ct).toDouble())
            if (c.bull) Bar(c.x, bb, hi, lo, bt) else Bar(c.x, bt, hi, lo, bb)
        }
        val all = Signals.detect(bars, swing)
        val sigs = all.takeLast(6)
        val zs = Signals.zones(bars, swing, all)
        val inf = Signals.info(bars, all)
        val rightX = ax.toFloat()

        val items = sigs.map { s ->
            val col = when {
                s.type == "MSS" -> 0xFFFFD600.toInt()
                s.type == "CISD" -> 0xFFFF40FF.toInt()
                else -> 0xFF00E5FF.toInt()
            }
            Item(bars[s.from].x.toFloat(), bars[s.to].x.toFloat(), axis.y(s.level).toFloat(),
                "${s.type} ${if (s.bull) "▲" else "▼"}", col)
        }
        val colFvg = 0xFFB464FF.toInt(); val colOb = 0xFFFFC800.toInt()
        val colDm = 0xFF00AAFF.toInt(); val colSp = 0xFFFF8C00.toInt()
        val boxes = zs.map { z ->
            val col = when (z.kind) { "FVG" -> colFvg; "OB" -> colOb; "DM" -> colDm; else -> colSp }
            Box(bars[z.from].x.toFloat(), axis.y(z.top).toFloat(), rightX, axis.y(z.bottom).toFloat(),
                z.kind + (if (z.bull) "▲" else "▼"), col)
        }

        val price = inf.price
        val pct = if (inf.hi > inf.lo) (price - inf.lo) / (inf.hi - inf.lo) * 100.0 else 50.0
        fun f(v: Double) = String.format(java.util.Locale.US, "%.2f", v)
        fun near(kind: String): String {
            val z = zs.filter { it.kind == kind }.minByOrNull { Math.abs((it.top + it.bottom) / 2 - price) }
            return if (z == null) "-" else f(z.bottom) + "-" + f(z.top)
        }
        val up = 0xFF40E0D0.toInt(); val down = 0xFFFF7A3C.toInt(); val gray = Color.rgb(215, 215, 215)
        val trendTxt = when (inf.trend) { 1 -> "▲ ขาขึ้น (Bullish)"; -1 -> "▼ ขาลง (Bearish)"; else -> "– ไซด์เวย์" }
        val trendCol = when (inf.trend) { 1 -> up; -1 -> down; else -> gray }
        val zoneTxt = if (pct >= 50) "PREMIUM " + pct.toInt() + "%" else "DISCOUNT " + pct.toInt() + "%"
        val fb = zs.count { it.kind == "FVG" && it.bull }
        val fs = zs.count { it.kind == "FVG" && !it.bull }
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
            bias to trendCol
        )
        val dx = ax - 8f - dashW()
        val dash = Dash(dx, ct + 8f, dashW(), lines)
        val clipR = RectF(0f, ct.toFloat(), rightX, cb.toFloat())
        show(items, boxes, dash, clipR, "SMC: ${cs.size} แท่ง · ${zs.size} โซน · ${sigs.size} สัญญาณ")
        drawn = true; stable = 0
    }

    override fun onDestroy() {
        running = false
        if (::bg.isInitialized) bg.removeCallbacksAndMessages(null)
        vd?.release(); reader?.close(); projection?.stop()
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        thread.quitSafely()
        super.onDestroy()
    }
}



class MainActivity : ComponentActivity() {
    private val fields = LinkedHashMap<String, EditText>()

    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK && r.data != null) {
            save()
            startForegroundService(Intent(this, CaptureService::class.java)
                .putExtra("code", r.resultCode).putExtra("data", r.data))
            Toast.makeText(this, "เริ่มแล้ว — สลับไปแอป MT5", Toast.LENGTH_LONG).show()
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

    private fun buildUi() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        CrashLog.install(this)
        val sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        root.addView(TextView(this).apply {
            text = "SMC Overlay (BOS / MSS / CISD)\n\nตั้งค่าใน MT5: แท่งขึ้น=เขียวสด (0,255,0), แท่งลง=แดงสด (255,0,0), " +
                "พื้นหลังดำ, ปิด grid, ล็อก Timeframe, ซูมให้แท่งมีช่องว่างระหว่างกัน\n"
        })
        val crash = sp.getString("crash", null)
        if (crash != null) {
            root.addView(TextView(this).apply {
                text = "แอปปิดเองครั้งล่าสุด (ส่งข้อความนี้ให้ช่วยแก้):\n" + crash
                setTextIsSelectable(true); textSize = 11f
            })
            root.addView(Button(this).apply {
                text = "ล้างข้อความ error"
                setOnClickListener { sp.edit().remove("crash").apply(); text = "ล้างแล้ว" }
            })
        }
        fun f(key: String, label: String, def: String) {
            root.addView(TextView(this).apply { text = label })
            val e = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(when (key) { "swing" -> sp.getInt(key, def.toInt()).toString(); else -> sp.getFloat(key, def.toFloat()).toString() })
            }
            fields[key] = e; root.addView(e)
        }
        f("top", "ขอบบนของชาร์ต (0-1 ของความสูงจอ)", "0.12")
        f("bottom", "ขอบล่างของชาร์ต (0-1)", "0.78")
        f("axisX", "ตำแหน่งเริ่มแกนราคาด้านขวา (0-1 ของความกว้างจอ)", "0.88")
        f("swing", "Swing (จำนวนแท่งซ้าย/ขวา)", "2")
        root.addView(Button(this).apply { text = "เริ่ม"; setOnClickListener { start() } })
        root.addView(Button(this).apply {
            text = "หยุด"; setOnClickListener { stopService(Intent(this@MainActivity, CaptureService::class.java)) }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun save() {
        val e = getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
        fun fl(k: String, d: Float) = fields[k]!!.text.toString().toFloatOrNull() ?: d
        e.putFloat("top", fl("top", .12f)); e.putFloat("bottom", fl("bottom", .78f)); e.putFloat("axisX", fl("axisX", .88f))
        e.putInt("swing", (fields["swing"]!!.text.toString().toFloatOrNull() ?: 2f).toInt().coerceIn(1, 6))
        e.apply()
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "อนุญาต 'แสดงทับแอปอื่น' แล้วกดเริ่มอีกครั้ง", Toast.LENGTH_LONG).show()
            return
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        capture.launch(mpm.createScreenCaptureIntent())
    }
}

