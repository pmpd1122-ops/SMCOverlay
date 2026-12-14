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


data class Bar(val x: Int, val o: Double, val h: Double, val l: Double, val c: Double)
data class Signal(val type: String, val bull: Boolean, val level: Double, val from: Int, val to: Int)

object Signals {
    /** แท่งสุดท้ายถือว่ายังไม่ปิด ไม่นำมายืนยันสัญญาณ */
    fun detect(bars: List<Bar>, n: Int): List<Signal> {
        val out = ArrayList<Signal>()
        val m = bars.size - 1
        if (m < 2 * n + 3) return out

        // ---- BOS / MSS (swing + ราคาปิดทะลุ) ----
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

        // ---- CISD (ปิดผ่านจุดเปิดของแท่งแรกในชุดเทียนฝั่งตรงข้าม) ----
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
        val buMin = IntArray(w) { Int.MAX_VALUE }; val buMax = IntArray(w) { -1 }; val buN = IntArray(w)
        val beMin = IntArray(w) { Int.MAX_VALUE }; val beMax = IntArray(w) { -1 }; val beN = IntArray(w)
        for (x in 0 until w) for (y in 0 until h) {
            when (kind(px[y * w + x])) {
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
                        for (cx in x..x1) if (kind(px[y * w + cx]) == k) c++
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
        for (invert in listOf(false, true)) for (sc in listOf(2, 3)) {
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

    /** ลายนิ้วมือของชาร์ต (ไว้ตรวจว่าจอเลื่อนอยู่หรือนิ่ง) */
    fun signature(bmp: Bitmap): IntArray {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val cols = IntArray(w / 4 + 1); val rows = IntArray(h / 4 + 1)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if (kind(px[y * w + x]) != 0) { cols[x / 4]++; rows[y / 4]++ }
                x += 2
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

class OverlayView(ctx: Context) : View(ctx) {
    private var items: List<Item> = emptyList()
    private var status = "SMC: เริ่มทำงาน…"
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 3f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; typeface = Typeface.DEFAULT_BOLD }
    private val bg = Paint().apply { color = Color.argb(150, 0, 0, 0) }

    fun set(list: List<Item>, s: String) { items = list; status = s; invalidate() }

    override fun onDraw(c: Canvas) {
        for (it in items) {
            line.color = it.color; txt.color = it.color
            c.drawLine(it.x1, it.y, it.x2, it.y, line)
            val tw = txt.measureText(it.label)
            val tx = (it.x1 + it.x2) / 2 - tw / 2
            c.drawText(it.label, tx, it.y - 12, txt)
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
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("smc", "SMC Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "smc").setContentTitle("SMC Overlay กำลังทำงาน")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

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
            try { step() } catch (e: Exception) { show(emptyList(), "error: ${e.message}") }
            if (running) bg.postDelayed(this, interval)
        }
    }

    private fun show(items: List<Item>, s: String) { main.post { overlay?.set(items, s) } }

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

    private fun step() {
        val img = reader?.acquireLatestImage()
        if (img == null) {
            stable++                       // ไม่มีเฟรมใหม่ = จอนิ่ง
        } else {
            val full = toBitmap(img)
            val ct = (H * top).toInt(); val cb = (H * bottom).toInt(); val ax = (W * axisX).toInt()
            val sig = Vision.signature(Bitmap.createBitmap(full, 0, ct, ax, cb - ct))
            val prev = lastSig
            val moved = prev == null || diff(sig, prev) > (if (drawn) 0.12 else 0.05)
            lastFull = full
            if (moved) {
                stable = 0; drawn = false; lastSig = sig
                show(emptyList(), "SMC: กำลังเลื่อน… รอจอนิ่ง $needStable วิ")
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
        if (cs.size < 2 * swing + 4) { show(emptyList(), "SMC: พบแท่งเทียน ${cs.size} (ปรับพื้นที่/สี)"); stable = 0; return }
        val axis = Vision.axis(strip, ct)
        if (axis == null) { show(emptyList(), "SMC: อ่านแกนราคาไม่ได้ (ลองลดค่า axisX)"); stable = 0; return }

        val bars = cs.map { c ->
            val hi = axis.price((c.top + ct).toDouble()); val lo = axis.price((c.bottom + ct).toDouble())
            val bt = axis.price((c.bodyTop + ct).toDouble()); val bb = axis.price((c.bodyBottom + ct).toDouble())
            if (c.bull) Bar(c.x, bb, hi, lo, bt) else Bar(c.x, bt, hi, lo, bb)
        }
        val sigs = Signals.detect(bars, swing).takeLast(8)
        val items = sigs.map { s ->
            val col = when {
                s.type == "MSS" -> 0xFFFFD600.toInt()
                s.type == "CISD" -> 0xFFFF40FF.toInt()
                else -> 0xFF00E5FF.toInt()
            }
            Item(bars[s.from].x.toFloat(), bars[s.to].x.toFloat(), axis.y(s.level).toFloat(),
                "${s.type} ${if (s.bull) "▲" else "▼"}", col)
        }
        show(items, "SMC: ${cs.size} แท่ง · ${sigs.size} สัญญาณ")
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
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        val sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        root.addView(TextView(this).apply {
            text = "SMC Overlay (BOS / MSS / CISD)\n\nตั้งค่าใน MT5: แท่งขึ้น=เขียวสด (0,255,0), แท่งลง=แดงสด (255,0,0), " +
                "พื้นหลังดำ, ปิด grid, ล็อก Timeframe, ซูมให้แท่งมีช่องว่างระหว่างกัน\n"
        })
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

