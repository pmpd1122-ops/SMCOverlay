package com.smc.overlay

/** ลำดับเข้าเทรด SMC Pro Max: โครงสร้าง HTF -> กวาด LQ ในโซน+รีเจค (สับ) -> รีเทส (เติม) -> MSS (ถือ/โดด) */
data class Setup(
    val bull: Boolean, val step: Int, val sweepAt: Int, val entryAt: Int,
    val entry: Double, val sl: Double, val tp1: Double, val tp2: Double, val state: String,
    val level: Double = 0.0, val wick: Double = 0.0,   // ระดับที่โดนกวาด และปลายไส้ที่กวาด
    val mss: Double = 0.0, val cut: Double = 0.0,      // MSS ที่ต้องผ่าน และระดับที่ปิดหลุดแล้วโดด
    val exitAt: Int = -1, val exit: Double = 0.0,
    val adds: List<Pair<Int, Double>> = emptyList(), // จุดเติม 2,3,4 (แท่ง, ราคา)
    val passed: Boolean = false,
    val zone: Boolean = true                    // false = กวาด+รีเจคแรง แต่อยู่นอกโซน HTF
)

object ProMax {
    private const val ATR_K = 0.2     // ค่าเผื่อ SL เป็นสัดส่วนของ ATR14
    private const val BE = 5.0        // กันหน้าทุนเมื่อกำไรเกินค่านี้ (500 จุด แบบ 2 ทศนิยม)

    fun find(bars: List<Bar>, sigs: List<Signal>, zones: List<Zone>, htf: Int, hi: Double, lo: Double, liqs: List<Liq> = emptyList(), spread: Double = 0.30): Setup? {
        val a = side(bars, sigs, zones, true, htf, hi, lo, liqs, spread)
        val b = side(bars, sigs, zones, false, htf, hi, lo, liqs, spread)
        return listOfNotNull(a, b).filter { htf == 0 || it.bull == (htf > 0) }.maxByOrNull { it.sweepAt }
    }

    private fun side(bars: List<Bar>, sigs: List<Signal>, zones: List<Zone>, bull: Boolean, htf: Int, hi: Double, lo: Double, liqs: List<Liq>, spread: Double): Setup? {
        val m = bars.size - 1          // แท่งสุดท้ายยังไม่ปิด
        val d = if (bull) 1.0 else -1.0
        fun far(b: Bar) = if (bull) b.l else b.h      // ฝั่งที่ถูกกวาด
        fun pivot(p: Int, k: Int) = p >= k && p + k < m &&
            (1..k).all { (far(bars[p - it]) - far(bars[p])) * d > 0 && (far(bars[p + it]) - far(bars[p])) * d > 0 }

        // ATR14 ถึงแท่ง i (ไม่ใช้แท่งหลังจากนั้น SL จึงไม่เปลี่ยนย้อนหลัง)
        fun atr(i: Int) = (maxOf(1, i - 13)..i).map {
            val x = bars[it]; val pc = bars[it - 1].c
            maxOf(x.h - x.l, Math.abs(x.h - pc), Math.abs(x.l - pc))
        }.let { if (it.isEmpty()) 0.0 else it.average() }
        // SELL ปิดที่ราคา Ask ส่วนกราฟเป็น Bid จึงต้องบวกสเปรด
        val ask = if (bull) 0.0 else spread
        fun buf(i: Int) = ATR_K * atr(i) + ask
        // กวาดต้องแตะโซน OB/DZ/SZ ของ HTF ถึงจะสับ
        fun inZone(i: Int) = zones.any {
            it.kind != "FVG" && it.bull == bull && it.from < i && bars[i].l <= it.top && bars[i].h >= it.bottom
        }
        // รีเจคจริง: ไส้ฝั่งกวาด >= 40% ของแท่ง และปิดเกินครึ่งแท่งกลับมา
        fun reject(i: Int): Boolean {
            val x = bars[i]
            val range = x.h - x.l
            if (range <= 0.0) return false
            val tail = if (bull) minOf(x.o, x.c) - x.l else x.h - maxOf(x.o, x.c)
            return tail >= range * 0.4 && (x.c - (x.h + x.l) / 2) * d > 0
        }
        val levels = ArrayList<Pair<Int, Double>>()   // LQ ที่ยังไม่โดนกวาด (ทุกสวิง ไม่ใช่แค่อันล่าสุด)
        var c = -1; var cLevel = 0.0      // กวาดล่าสุดที่ปิดกลับ (แรงหรือไม่ก็ได้)
        var z = -1; var zLevel = 0.0      // รีเจคจริง ในโซน HTF
        var o = -1; var oLevel = 0.0      // รีเจคจริง นอกโซน
        fun take(i: Int, lv: Double) {
            c = i; cLevel = lv
            if (!reject(i)) return
            if (inZone(i)) { z = i; zLevel = lv } else { o = i; oLevel = lv }
        }
        for (i in 0 until m) {
            if (pivot(i - 3, 3)) levels.add((i - 3) to far(bars[i - 3]))
            // ใช้ EQH/EQL ชุดเดียวกับเส้นที่วาดบนกราฟด้วย
            for (q in liqs) if (q.to == i - 1 && q.kind == (if (bull) "EQL" else "EQH")) levels.add(q.to to q.level)
            levels.removeAll { i - it.first > 120 }
            val hit = levels.filter { (far(bars[i]) - it.second) * d < 0 }
            val back = hit.filter { (bars[i].c - it.second) * d > 0 }
            if (back.isNotEmpty()) take(i, if (bull) back.minOf { it.second } else back.maxOf { it.second })
            // ไส้ถัดมาภายใน 5 แท่งที่ไปไกลกว่าเดิมแล้วปิดกลับ = ใช้ไส้นั้นแทน
            else if (c >= 0 && i - c <= 5 && (far(bars[i]) - far(bars[c])) * d < 0 && (bars[i].c - cLevel) * d > 0) take(i, cLevel)
            levels.removeAll(hit.toSet())
        }
        // จุดในโซนมาก่อน จุดนอกโซนแทนได้เมื่อจุดในโซนห่างเกิน 20 แท่ง
        val useZone = z >= 0 && m - z <= 60 && (o < 0 || o - z <= 20)
        val s = if (useZone) z else o
        val swept = if (useZone) zLevel else oLevel
        if (s < 0 || m - s > 60) {
            if (c < 0 || m - c > 60) return null
            val w = far(bars[c])
            return Setup(bull, 1, c, -1, 0.0, w - d * buf(c), 0.0, 0.0, "กวาดแล้วแต่รีเจคไม่แรง", cLevel, w)
        }

        val ext = far(bars[s])
        val trendOk = htf != 0 && bull == (htf > 0)   // ข้อ 1: โครงสร้างจาก HTF
        val sl = ext - d * buf(s)
        fun hit(b: Bar, v: Double) = (far(b) - v) * d <= 0
        fun wait(step: Int, t: String) = Setup(bull, step, s, -1, 0.0, sl, 0.0, 0.0, t, swept, ext)

        if (!trendOk) return wait(0, "รอ BOS/MSS ให้ตรงทิศ")

        // สับทันทีที่แท่งกวาด LQ ปิดรีเจคกลับ ส่วนรีเทสเป็นจุดเติม
        val e = s
        val entry = bars[e].c
        val prev = bars.subList(maxOf(0, s - 40), s + 1)
        val near = if (bull) prev.maxOf { it.h } else prev.minOf { it.l }
        val major = if (bull) hi else lo                       // ไฮ/โลว์เดิมของ HTF
        var tp1 = if ((major - entry) * d > 0) major else near   // TP1 โซนไฮ/โลว์เดิม
        if ((tp1 - entry) * d <= 0) tp1 = entry + d * Math.abs(entry - sl) * 2
        if ((tp1 - entry) * d < Math.abs(entry - sl)) tp1 = entry + d * Math.abs(entry - sl) * 1.5   // TP1 ใกล้กว่า 1R = ขยับเป็น 1.5R
        val arrow = sl + d * (hi - lo)                           // TP2 เต็มสวิง HTF
        val tp2 = if ((arrow - tp1) * d > 0) arrow else tp1

        // MSS = โครงสร้างภายในก่อนกวาด ผ่านได้ถือ ปิดกลับข้ามระดับ LQ ก่อนผ่านให้โดด
        val inner = bars.subList(maxOf(0, s - 12), s + 1)
        val mss = if (bull) inner.maxOf { it.h } else inner.minOf { it.l }
        val cut = swept
        var passed = false
        var exitAt = -1
        var exit = 0.0
        val adds = ArrayList<Pair<Int, Double>>()
        var lastPivot = ext         // ปลายรีเทสของจุดเติมล่าสุด
        var run = bars[e].c         // ราคาไปไกลสุดก่อนรีเทสรอบนี้
        var peak = run              // ค่า run ตอนเติมครั้งล่าสุด
        var state = "รอผ่าน MSS"
        var safe = false
        var got1 = false
        var retested = false       // ต้องมีรีเทสก่อนกันหน้าทุน
        for (i in e + 1..m) {
            val b = bars[i]
            val best = if (bull) b.h else b.l
            if (i - 2 >= e) { val v = if (bull) bars[i - 2].h else bars[i - 2].l; if ((v - run) * d > 0) run = v }
            val stop = if (safe) entry else sl
            if ((far(b) - d * ask - stop) * d <= 0) {
                state = if (got1) "โดด: จบหลัง TP1" else if (safe) "โดด: ที่ทุน" else "โดด: แตะ SL"
                exitAt = i; exit = stop; break
            }
            if (i < m && (b.c - mss) * d > 0) passed = true
            if (i < m && !passed && (b.c - cut) * d < 0) { state = "โดด: MSS ไม่ผ่าน"; exitAt = i; exit = b.c; break }
            if ((best - tp2) * d >= 0) { state = "ถึง TP2"; break }
            if ((best - tp1) * d >= 0) got1 = true
            if (i < m && i - 1 > e && pivot(i - 1, 1) && (far(bars[i - 1]) - ext) * d > 0) {
                retested = true
                val p = far(bars[i - 1])
                // เติมครั้งถัดไปได้ต่อเมื่อราคาทำคลื่นใหม่ และรีเทสยกตัวกว่าครั้งก่อน
                if (adds.size < 3 && (adds.isEmpty() || ((p - lastPivot) * d > 0 && (run - peak) * d > 0))) {
                    adds.add(i to b.c); lastPivot = p; peak = run
                }
            }
            if (retested && (best - entry) * d >= BE) safe = true
            state = if (got1) "ถึง TP1 ถือต่อ" else if (safe) "เลื่อน SL มาที่ทุน" else if (passed) "MSS ผ่าน ถือยาว" else "รอผ่าน MSS"
        }
        return Setup(bull, 4, s, e, entry, sl, tp1, tp2, state, swept, ext, mss, cut, exitAt, exit, adds, passed, useZone)
    }
}
