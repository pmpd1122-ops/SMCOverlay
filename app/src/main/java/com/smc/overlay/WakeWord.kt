package com.smc.overlay

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.*
import kotlin.math.*

/** คำปลุกแบบทำในเครื่อง: เทียบเสียงกับตัวอย่างที่ผู้ใช้อัดไว้ (MFCC + DTW) ไม่ส่งเสียงออกเน็ต */
object WakeWord {
    private const val RATE = 16000
    private const val HOP = 160
    private const val WIN = 400
    private const val STRICT = 1.0f
    @Volatile private var run = false
    private var thread: Thread? = null

    private fun file(c: Context) = File(c.filesDir, "wake.bin")
    fun trained(c: Context) = file(c).exists()
    fun clear(c: Context) { file(c).delete() }

    fun start(ctx: Context, onWake: () -> Unit) {
        if (run || !trained(ctx)) return
        val temps = try { load(ctx) } catch (_: Throwable) { return }
        // เกณฑ์ตัดสิน: ค่าเฉลี่ยความต่างระหว่างตัวอย่างของผู้ใช้ (STRICT มาก = เรียกติดง่ายขึ้น)
        var sum = 0f; var pairs = 0
        for (i in temps.indices) for (j in i + 1 until temps.size) { sum += dtw(temps[i], temps[j]); pairs++ }
        if (pairs == 0) return
        val limit = sum / pairs * STRICT
        run = true
        thread = Thread {
            while (run) {
                try {
                    if (Voice.busy()) { Thread.sleep(200); continue }
                    val f = capture { run && !Voice.busy() } ?: continue
                    // ต้องเหมือนอย่างน้อย 2 ใน 3 ตัวอย่าง และยาวใกล้เคียงกัน
                    val hit = temps.count { t ->
                        f.size > t.size * 0.75 && f.size < t.size * 1.3 && dtw(f, t) <= limit
                    } >= 2
                    if (hit && run && !Voice.busy()) onWake()
                } catch (_: Throwable) { SystemClock.sleep(2000) }
            }
        }.also { it.start() }
    }

    fun stop() { run = false; thread = null }

    /** อัดตัวอย่าง 3 ครั้ง (เรียกจากเธรดพื้นหลัง) */
    fun train(ctx: Context, tell: (String) -> Unit): Boolean {
        val list = ArrayList<Array<FloatArray>>()
        for (i in 1..3) {
            tell("ครั้งที่ $i/3 พูดว่า น้องเลขา")
            SystemClock.sleep(1200)
            val end = SystemClock.uptimeMillis() + 7000
            list.add(capture { SystemClock.uptimeMillis() < end } ?: return false)
        }
        DataOutputStream(file(ctx).outputStream().buffered()).use { o ->
            o.writeInt(list.size)
            for (t in list) { o.writeInt(t.size); for (r in t) for (v in r) o.writeFloat(v) }
        }
        return true
    }

    private fun load(c: Context) = DataInputStream(file(c).inputStream().buffered()).use { i ->
        List(i.readInt()) { Array(i.readInt()) { FloatArray(12) { i.readFloat() } } }
    }

    /** รอจนได้ยินเสียงพูดสั้น ๆ หนึ่งช่วง แล้วคืนค่าลักษณะเสียง */
    @Suppress("MissingPermission")
    private fun capture(go: () -> Boolean): Array<FloatArray>? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, RATE))
        try {
            rec.startRecording()
            val pre = ArrayDeque<ShortArray>()
            val seg = ArrayList<ShortArray>()
            var noise = 200.0; var quiet = 0; var talking = false
            while (go()) {
                val b = ShortArray(HOP)
                if (rec.read(b, 0, HOP) != HOP) { SystemClock.sleep(1000); return null }
                val rms = sqrt(b.sumOf { it.toDouble() * it } / HOP)
                val loud = rms > max(noise * 3, 800.0)
                if (!talking) {
                    pre.addLast(b); if (pre.size > 10) pre.removeFirst()
                    if (loud) { talking = true; seg.addAll(pre) } else noise = noise * 0.95 + rms * 0.05
                } else {
                    seg.add(b)
                    quiet = if (loud) 0 else quiet + 1
                    if (quiet >= 30) {
                        val n = seg.size - 20
                        // สั้นไปหรือยาวไป (คุยกันปกติ) ให้ข้าม
                        if (n in 45..150) return mfcc(seg.subList(0, n))
                        talking = false; quiet = 0; seg.clear(); pre.clear()
                    }
                }
            }
            return null
        } finally { try { rec.stop() } catch (_: Throwable) { }; rec.release() }
    }

    private fun mfcc(blocks: List<ShortArray>): Array<FloatArray> {
        val x = FloatArray(blocks.size * HOP) { blocks[it / HOP][it % HOP].toFloat() }
        fun mel(f: Double) = 2595 * log10(1 + f / 700)
        val edge = IntArray(28) { ((700 * (10.0.pow(mel(8000.0) * it / 27 / 2595) - 1)) * 512 / RATE).toInt() }
        val out = Array((x.size - WIN) / HOP + 1) { k ->
            val re = FloatArray(512); val im = FloatArray(512)
            for (n in 0 until WIN) {
                val i = k * HOP + n
                val s = x[i] - if (i > 0) 0.97f * x[i - 1] else 0f
                re[n] = s * (0.54f - 0.46f * cos(2 * PI * n / (WIN - 1)).toFloat())
            }
            fft(re, im)
            val e = DoubleArray(26) { m ->
                var sum = 1.0
                for (b in edge[m] until edge[m + 2]) {
                    val w = if (b < edge[m + 1]) (b - edge[m]).toDouble() / (edge[m + 1] - edge[m])
                    else (edge[m + 2] - b).toDouble() / (edge[m + 2] - edge[m + 1])
                    sum += w * (re[b] * re[b] + im[b] * im[b])
                }
                ln(sum)
            }
            FloatArray(12) { c -> (0 until 26).sumOf { e[it] * cos(PI * (c + 1) * (it + 0.5) / 26) }.toFloat() }
        }
        for (c in 0 until 12) { val m = out.map { it[c] }.average().toFloat(); for (r in out) r[c] -= m }
        return out
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= n) {
            for (s in 0 until n step len) for (k in 0 until len / 2) {
                val a = -2 * PI * k / len
                val wr = cos(a).toFloat(); val wi = sin(a).toFloat()
                val p = s + k; val q = p + len / 2
                val tr = re[q] * wr - im[q] * wi; val ti = re[q] * wi + im[q] * wr
                re[q] = re[p] - tr; im[q] = im[p] - ti
                re[p] += tr; im[p] += ti
            }
            len *= 2
        }
    }

    private fun dtw(a: Array<FloatArray>, b: Array<FloatArray>): Float {
        var prev = FloatArray(b.size + 1) { Float.MAX_VALUE }.also { it[0] = 0f }
        for (r in a) {
            val cur = FloatArray(b.size + 1) { Float.MAX_VALUE }
            for (j in 1..b.size) {
                var d = 0f
                for (c in 0 until 12) { val v = r[c] - b[j - 1][c]; d += v * v }
                cur[j] = sqrt(d) + minOf(prev[j - 1], prev[j], cur[j - 1])
            }
            prev = cur
        }
        return prev[b.size] / (a.size + b.size)
    }
}
