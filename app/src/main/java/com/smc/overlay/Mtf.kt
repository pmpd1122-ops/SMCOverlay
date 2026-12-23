package com.smc.overlay

import android.content.SharedPreferences
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

data class Snap(val tf: String, val time: Long, val trend: Int, val hi: Double, val lo: Double, val zones: List<Zone>) {
    fun old(): Boolean {
        val hours = mapOf("W1" to 168, "D1" to 48, "H4" to 24, "H1" to 8, "M15" to 3).getOrElse(tf) { 1 }
        return System.currentTimeMillis() - time > hours * 3600_000L
    }
}

/** ดู HTF ก่อนแล้วไล่ลง LTF */
object Mtf {
    val all = listOf("H1", "M15", "M5", "M1")
    private val parents = mapOf("M5" to listOf("H1", "M15"), "M1" to listOf("M5"))
    private val ocr by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** คู่เงินที่อ่านเจอล่าสุด (ตัดตัวต่อท้ายบัญชีออก เช่น XAUUSDc -> XAUUSD) */
    @Volatile var symbol = ""
    private val symRx = Regex("\\b([A-Z]{3}(USD|JPY|EUR|GBP|CHF|CAD|AUD|NZD))[A-Za-z.]{0,3}")

    /** อ่าน TF จากส่วนบนของจอ MT5 (เรียกจากเธรดเบื้องหลังเท่านั้น) */
    fun read(full: Bitmap): String? = try {
        val top = Bitmap.createBitmap(full, 0, 0, full.width, full.height * 14 / 100)
        val res = Tasks.await(ocr.process(InputImage.fromBitmap(top, 0)))
        val rx = Regex("\\b(W1|D1|H4|H1|M15|M5|M3|M1)\\b")
        symbol = res.textBlocks.flatMap { it.lines }.firstNotNullOfOrNull { symRx.find(it.text)?.groupValues?.get(1) } ?: ""
        res.textBlocks.flatMap { it.lines }.sortedBy { it.boundingBox?.top ?: 0 }
            .firstNotNullOfOrNull { rx.find(it.text)?.value }
    } catch (e: Throwable) { null }

    /** ข้อ 1-3, 9: OB ต้นทางของ BOS/CHoCH ล่าสุด และสวิงหลักจาก OB ไปถึงปลายคลื่น */
    fun snapshot(tf: String, inf: Info, sigs: List<Signal>, zones: List<Zone>, bars: List<Bar>, dl: Double): Snap {
        var hi = inf.hi
        var lo = inf.lo
        val out = ArrayList(zones.filter { it.kind == "DZ" || it.kind == "SZ" })
        val brk = sigs.lastOrNull { it.type == "BOS" || it.type == "CHoCH" }
        if (brk != null) {
            val leg = bars.subList(brk.from, brk.to + 1)
            val o = if (brk.bull) leg.minByOrNull { it.l }!! else leg.maxByOrNull { it.h }!!
            val after = bars.subList(bars.indexOf(o), bars.size)
            if (brk.bull) { lo = o.l; hi = after.maxOf { it.h } } else { hi = o.h; lo = after.minOf { it.l } }
            // เก็บ OB เฉพาะเมื่อราคายังไม่ปิดทะลุ
            if (after.none { if (brk.bull) it.c < o.l else it.c > o.h }) out.add(Zone("OB", brk.bull, o.h, o.l, -1))
        }
        return Snap(tf, System.currentTimeMillis(), inf.trend, hi + dl, lo + dl,
            out.map { it.copy(top = it.top + dl, bottom = it.bottom + dl) })
    }

    fun save(sp: SharedPreferences, s: Snap) {
        val z = s.zones.joinToString(";") { "${it.kind},${it.bull},${it.top},${it.bottom}" }
        sp.edit().putString("snap_" + s.tf, "${s.time}|${s.trend}|${s.hi}|${s.lo}|$z").apply()
    }

    fun load(sp: SharedPreferences, tf: String): Snap? = try {
        val q = sp.getString("snap_$tf", null)!!.split("|")
        val z = q[4].split(";").filter { it.isNotEmpty() }.map {
            val v = it.split(",")
            Zone(v[0], v[1].toBoolean(), v[2].toDouble(), v[3].toDouble(), -1)
        }
        Snap(tf, q[0].toLong(), q[1].toInt(), q[2].toDouble(), q[3].toDouble(), z)
    } catch (e: Throwable) { null }

    /** ใช้ H1 หรือ M15 ตัวที่สแกนล่าสุด */
    fun parent(sp: SharedPreferences, tf: String): Snap? =
        parents[tf]?.mapNotNull { load(sp, it) }?.maxByOrNull { it.time }

    fun guide(tf: String, htf: Snap?): String = when {
        htf != null -> "${htf.tf} → $tf หาจุดสับ" + (if (htf.old()) " · ข้อมูล ${htf.tf} เก่า สแกนใหม่" else "")
        tf == "H1" || tf == "M15" -> "จำ $tf แล้ว → ไป M5"
        tf == "M5" -> "สแกน H1 หรือ M15 ก่อน แล้วกลับมา M5"
        tf == "M1" -> "สแกน M5 ก่อน แล้วกลับมา M1"
        else -> "ใช้เฉพาะ H1/M15 → M5 หรือ M5 → M1"
    }
}
