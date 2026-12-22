package com.smc.overlay

data class Arrow(val bar: Bar, val bull: Boolean, val cisd: Boolean, val zone: String,
                 val sl: Double, val tp: Double, var result: Int = 0)  // 0 รอ, 1 TP, -1 SL

/** ลูกศรออกจากแท่งที่ปิดแล้วเท่านั้น และเมื่อออกแล้วจะไม่ถูกลบหรือย้าย */
object Arrows {
    val list = ArrayList<Arrow>()
    private var lastDir: Boolean? = null   // บังคับสลับ ขึ้น-ลง

    fun find(bars: List<Bar>, b: Bar, tol: Double) = bars.indexOfLast {
        Math.abs(it.o - b.o) <= tol && Math.abs(it.h - b.h) <= tol && Math.abs(it.l - b.l) <= tol && Math.abs(it.c - b.c) <= tol
    }

    private fun touch(b: Bar, z: Zone) = b.l <= z.top && b.h >= z.bottom

    /** CISD เข้ม: กวาด LQ ก่อน + ชุดสวนมีน้ำหนัก + แท่งยืนยันเนื้อ >= 60% */
    private fun strong(bars: List<Bar>, s: Signal): Boolean {
        val f = s.from; val i = s.to
        if (f < 10 || f >= i) return false
        val bull = s.bull
        val sweep = if (bull) (f..i).minOf { bars[it].l } < (f - 10 until f).minOf { bars[it].l }
            else (f..i).maxOf { bars[it].h } > (f - 10 until f).maxOf { bars[it].h }
        var count = 0
        while (f + count < i && (if (bull) bars[f + count].c < bars[f + count].o else bars[f + count].c > bars[f + count].o)) count++
        val avg = (maxOf(0, i - 14) until i).map { Math.abs(bars[it].c - bars[it].o) }.average()
        val weight = count >= 2 || Math.abs(bars[f].c - bars[f].o) >= avg * 1.2
        val b = bars[i]
        val body = if (bull) b.c - b.o else b.o - b.c
        return sweep && weight && body > 0 && body >= (b.h - b.l) * 0.6
    }

    /** htf: 0 = ไม่กรอง; คืนลูกศรใหม่ */
    fun scan(bars: List<Bar>, zones: List<Zone>, sigs: List<Signal>, htf: Int, pad: Double, tol: Double): List<Arrow> {
        val fresh = ArrayList<Arrow>()
        val m = bars.size - 1   // แท่งสุดท้ายยังไม่ปิด
        for (i in maxOf(3, m - 2) until m) {
            val b = bars[i]
            for (z in zones) {
                val bull = z.bull
                if (i < z.from + 3) continue
                val first = (z.from + 3 until i).firstOrNull { touch(bars[it], z) }  // แตะโซนครั้งแรก
                val cisd = sigs.any { it.type == "CISD" && it.bull == bull && it.to == i && strong(bars, it) } &&
                    (if (first == null) touch(b, z) else i - first <= 5)
                val range = b.h - b.l
                val wick = if (bull) minOf(b.o, b.c) - b.l else b.h - maxOf(b.o, b.c)
                val reject = first == null && touch(b, z) && range > 0 && wick >= range * 0.5 &&
                    (if (bull) b.c > z.top else b.c < z.bottom)
                if (!cisd && !reject) continue
                if (find(bars, b, tol).let { it != i } ) continue
                if (list.any { it.bull == bull && find(bars, it.bar, tol) == i }) continue
                var ext = if (bull) z.bottom else z.top
                for (k in maxOf(0, i - 2)..i) ext = if (bull) minOf(ext, bars[k].l) else maxOf(ext, bars[k].h)
                val sl = if (bull) ext - pad else ext + pad
                val risk = b.c - sl
                if (if (bull) risk <= 0 else risk >= 0) continue
                val a = Arrow(b, bull, cisd, z.kind, sl, b.c + risk * 2)
                if (lastDir == bull) continue   // ทิศเดิมซ้ำ ไม่ออกลูกศร
                lastDir = bull                  // นับแม้ถูกกรอง จะได้ไม่ค้าง
                if (htf != 0 && bull != (htf > 0)) continue
                list.add(a); fresh.add(a)
            }
        }
        while (list.size > 30) list.removeAt(0)
        return fresh
    }

    /** ตรวจผลจากแท่งที่ปิดแล้ว ถ้าแท่งเดียวโดนทั้งคู่ นับเป็น SL; คืนรายการที่เพิ่งจบ */
    fun settle(bars: List<Bar>, tol: Double): List<Arrow> {
        val done = ArrayList<Arrow>()
        for (a in list) {
            if (a.result != 0) continue
            val i = find(bars, a.bar, tol)
            if (i < 0) continue
            for (k in i + 1 until bars.size - 1) {
                val b = bars[k]
                val hitSl = if (a.bull) b.l <= a.sl else b.h >= a.sl
                val hitTp = if (a.bull) b.h >= a.tp else b.l <= a.tp
                if (hitSl || hitTp) { a.result = if (hitSl) -1 else 1; done.add(a); break }
            }
        }
        return done
    }
}

data class Mark(val x: Float, val y: Float, val bull: Boolean, val solid: Boolean, val label: String = "", val old: Boolean = false)
