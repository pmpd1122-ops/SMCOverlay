package com.smc.overlay

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** สมองในเครื่อง: ไม่ใช้เน็ต ไม่ใช้คีย์ AI คิดคำตอบจากกฎ + ข้อมูลสดของแอป */
object Chat {
    fun handle(ctx: Context, q: String, done: (Reply) -> Unit) {
        Cloud.sync(ctx)
        Apps.open(ctx, q)?.let { done(Reply(it)); return }
        val local = Brain.reply(q)
        val rule = if (local.cmd == "secret") null else remember(ctx, q) ?: think(q)
        val other = local.cmd != "ai" || local.text.isNotEmpty() || rule != null
        Teach.handle(ctx, q, other)?.let { done(Reply(it)); return }
        if (local.cmd == "secret") { done(local); return }
        val smart = rule ?: if (local.cmd == "ai") Teach.recall(ctx, q) ?: More.answer(q) else null
        done(if (smart != null) Reply(smart) else if (local.cmd != "ai") local else Reply(Teach.ask(q)))
    }

    private fun has(q: String, vararg w: String) = w.any { q.contains(it, ignoreCase = true) }
    private var lastTopic = ""

    private fun num(t: String) = t.replace(",", "").trim().toDoubleOrNull()
    private fun numbers(q: String) = Regex("\\d+(\\.\\d+)?").findAll(q.replace(",", "")).map { it.value.toDouble() }.toList()

    /** ส่วนที่ต้องจำ: ทุน ความเสี่ยง และเรื่องที่คุยค้างไว้ */
    private fun remember(ctx: Context, q: String): String? {
        val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val capital = sp.getFloat("my_capital", 0f).toDouble()
        val pct = sp.getFloat("my_risk", 1f).toDouble()
        val n = numbers(q)

        if (has(q, "ทุน") && n.isNotEmpty()) {
            val e = sp.edit().putFloat("my_capital", n[0].toFloat())
            if (n.size > 1 && n[1] <= 100) e.putFloat("my_risk", n[1].toFloat())
            e.apply()
            val r = if (n.size > 1 && n[1] <= 100) n[1] else pct
            return "จำไว้แล้วค่ะ ทุน ${money(n[0])} เสี่ยงไม้ละ ${money(r)} เปอร์เซ็นต์ คือไม่เกิน ${money(n[0] * r / 100)} ค่ะ"
        }

        // ล็อตจากแผนจริงบนกราฟ
        if (has(q, "ล็อต", "lot") && n.size < 2) {
            lastTopic = "lot"
            val p = Live.plan ?: return if (n.isEmpty()) "ตอนนี้ยังไม่มีแผนบนกราฟค่ะ บอกหนูว่า คำนวณล็อต เสี่ยง 20 ระยะ 5 ก็ได้นะคะ" else null
            if (capital <= 0 && n.isEmpty()) return "บอกทุนหนูก่อนนะคะ เช่น ทุน 1000 เสี่ยง 2"
            val entry = num(p.entry); val sl = num(p.sl)
            if (entry == null || sl == null || entry == sl) return null
            val symbol = Mtf.symbol.uppercase()
            if (!symbol.contains("XAU") && !symbol.contains("GOLD")) return "หนูคิดล็อตอัตโนมัติได้เฉพาะทองคำค่ะ"
            val risk = if (n.isNotEmpty()) n[0] else capital * pct / 100
            return "ตามแผนตอนนี้ " + lot(listOf(risk, Math.abs(entry - sl)))
        }

        if (has(q, "ทำไม", "เพราะอะไร", "เหตุผล")) {
            val p = Live.plan ?: return "ตอนนี้ยังไม่มีแผนค่ะ เลยยังไม่มีเหตุผลให้อธิบายนะคะ"
            val pass = if (p.ok.isEmpty()) "" else "ข้อที่ผ่านคือ " + p.ok.take(3).joinToString(" ") + " "
            val fail = if (p.no.isEmpty()) "ครบทุกข้อค่ะ" else "ข้อที่ยังไม่ผ่านคือ " + p.no.take(3).joinToString(" ")
            return "คะแนน ${p.score} จาก ${p.max} ค่ะ " + pass + fail
        }

        if (has(q, "เทรนด์", "ขาขึ้นหรือ", "ทิศทาง")) return when {
            !CaptureService.active -> "กดเริ่มสแกนก่อนนะคะ หนูจะดูเทรนด์ให้"
            Live.trend == 1 -> "ตอนนี้เป็นขาขึ้นค่ะ มองหาจังหวะบายที่โซนดีกว่าสวนนะคะ"
            Live.trend == -1 -> "ตอนนี้เป็นขาลงค่ะ มองหาจังหวะเซลที่โซนดีกว่าสวนนะคะ"
            else -> "ตอนนี้ออกข้างค่ะ รอให้เลือกทางก่อนดีกว่านะคะ"
        }
        if (has(q, "ราคาเท่า", "ราคาตอนนี้")) return if (CaptureService.active) "ราคาที่อ่านได้คือ ${Live.price} ค่ะ" else "กดเริ่มสแกนก่อนนะคะ"
        if (has(q, "เอาคืน", "ออลอิน", "all in", "ทบไม้", "เบิ้ลล็อต")) return "อย่านะคะ การทบหรือเอาคืนตอนอารมณ์ร้อนทำให้พอร์ตแตกเร็วที่สุดค่ะ พักก่อนนะคะ"
        if (has(q, "รวยเร็ว", "การันตี", "กำไรแน่นอน")) return "ไม่มีอะไรการันตีกำไรได้ค่ะ ใครรับประกันให้สงสัยไว้ก่อนเลยนะคะ"
        if (has(q, "มือใหม่", "เริ่มเทรด")) return "เริ่มจากบัญชีทดลองก่อนนะคะ ฝึกตั้งสต็อปลอสทุกไม้ เสี่ยงไม้ละหนึ่งเปอร์เซ็นต์ และจดบันทึกทุกครั้งค่ะ"
        if (has(q, "แล้วไง", "ต่อไป", "อีกที")) {
            return if (lastTopic == "lot") remember(ctx, "ล็อต") else advise()
        }
        return null
    }

    private fun think(q: String): String? {
        val nums = Regex("\\d+(\\.\\d+)?").findAll(q.replace(",", "")).map { it.value.toDouble() }.toList()
        return when {
            has(q, "อยากตาย", "ฆ่าตัวตาย", "ไม่อยากอยู่") ->
                "หนูเป็นห่วงคุณมากนะคะ โทรหาสายด่วนสุขภาพจิต 1323 ได้ตลอดยี่สิบสี่ชั่วโมง และบอกคนใกล้ตัวตอนนี้เลยนะคะ ถ้ากำลังอันตรายโทร 1669 ค่ะ"
            has(q, "ล็อต", "lot") -> lot(nums)
            has(q, "เสี่ยง", "ทุน", "มันนี่") && !has(q, "กองทุน", "กันทุน", "ขาดทุน") -> risk(nums)
            has(q, "ช่วยวางแผน", "แนะนำ", "เข้าได้ไหม", "เข้าดีไหม", "ทำยังไงดี", "ควรเข้า", "วิเคราะห์") -> advise()
            has(q, "ขาดทุน", "พอร์ตแตก", "ติดลบ", "โดน sl", "เสียเงิน") ->
                "เข้าใจเลยค่ะ เสียแล้วรู้สึกแย่เป็นธรรมดา พักก่อนนะคะ อย่าเพิ่งรีบเอาคืน แล้วค่อยจดว่าไม้นั้นเข้าเพราะอะไรค่ะ"
            has(q, "เครียด", "เหนื่อย", "ท้อ") -> "พักสักนิดนะคะ ตลาดเปิดอีกหลายรอบ ดื่มน้ำ ลุกเดินหน่อย แล้วค่อยกลับมาดูค่ะ"
            has(q, "bos") -> "บีโอเอส คือราคาทะลุโครงสร้างไปตามเทรนด์เดิมค่ะ แปลว่าเทรนด์ยังแข็งแรง"
            has(q, "choch", "mss") -> "เอ็มเอสเอส หรือชอค คือราคาทะลุสวนเทรนด์ครั้งแรก เป็นสัญญาณว่าอาจกลับตัวค่ะ"
            has(q, "fvg") -> "เอฟวีจี คือช่องว่างราคาจากแท่งที่วิ่งแรง ราคามักย้อนมาเติมก่อนไปต่อค่ะ"
            has(q, "order block", "ออเดอร์บล็อก", "ob คือ") -> "ออเดอร์บล็อก คือแท่งสุดท้ายก่อนราคาวิ่งแรง ใช้เป็นโซนรอเข้าค่ะ"
            has(q, "สต็อปลอส", "sl คือ") -> "สต็อปลอส คือจุดยอมแพ้ค่ะ วางหลังโซนที่ถ้าทะลุแปลว่าเราคิดผิด และห้ามเลื่อนหนีนะคะ"
            has(q, "กี่โมง", "เวลาเท่าไร", "วันอะไร") ->
                "ตอนนี้ " + SimpleDateFormat("EEEE d MMMM เวลา HH:mm", Locale("th", "TH")).format(Date()) + " น. ค่ะ"
            has(q, "สบายดี", "เป็นไง", "ทำอะไรอยู่") -> "หนูสบายดีค่ะ กำลังรอช่วยคุณอยู่เลย วันนี้เทรดเป็นยังไงบ้างคะ"
            has(q, "ขอบคุณ") -> "ยินดีค่ะ อยู่เป็นเพื่อนเสมอนะคะ"
            has(q, "ชื่ออะไร", "เป็นใคร") -> "หนูเป็นเลขาส่วนตัวของคุณในแอปเอ็มทีไฟว์ซีค่ะ"
            has(q, "น่ารัก", "สวย", "เก่ง") -> arrayOf(
                "เอ๊ะ ชมกันแบบนี้ หนูเขินนะคะ",
                "อย่าชมเยอะสิคะ หนูทำตัวไม่ถูกเลย",
                "แหม ปากหวานแบบนี้ เมื่อกี้แอบกำไรมาใช่ไหมคะ"
            ).random()
            has(q, "ตลก", "มุก", "เบื่อ") -> More.joke()
            else -> null
        }
    }

    /** ช่วยวางแผนจากข้อมูลสดที่แอปอ่านได้ */
    private fun advise(): String {
        if (!CaptureService.active) return "กดเริ่มสแกนก่อนนะคะ หนูจะได้ดูกราฟให้ ระหว่างนี้ " + News.spoken()
        val news = News.status()
        if (news.alertKey != null) return "ใกล้ข่าวแรงแล้วค่ะ แนะนำให้งดเข้าและรอข่าวผ่านก่อนนะคะ"
        val trend = when (Live.trend) { 1 -> "เทรนด์เป็นขาขึ้น"; -1 -> "เทรนด์เป็นขาลง"; else -> "ตลาดยังออกข้าง" }
        val p = Live.plan ?: return trend + " ยังไม่มีจุดเข้าที่ครบเงื่อนไขค่ะ รอให้ราคาเข้าโซนก่อนดีกว่านะคะ"
        val side = if (p.dir > 0) "บาย" else "เซล"
        val missing = if (p.no.isEmpty()) "เงื่อนไขครบค่ะ" else "ยังขาด " + p.no.take(2).joinToString(" และ ")
        val verdict = when (p.grade) {
            "A" -> "ถือว่าน่าสนใจ"
            "B" -> "พอได้ แต่ลดล็อตลงนะคะ"
            else -> "ยังอ่อน แนะนำให้รอ"
        }
        return "$trend มีแผน$side เข้า ${p.entry} สต็อป ${p.sl} เป้า ${p.tp} เกรด ${p.grade} $verdict $missing ตัดสินใจเองอีกครั้งนะคะ"
    }

    private fun money(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

    /** "ทุน 1000 เสี่ยง 2" */
    private fun risk(n: List<Double>): String {
        if (n.isEmpty()) return "บอกทุนกับเปอร์เซ็นต์ที่ยอมเสี่ยงได้เลยค่ะ เช่น ทุน 1000 เสี่ยง 2"
        val pct = if (n.size > 1) n[1] else 1.0
        return "ทุน ${money(n[0])} เสี่ยง ${money(pct)} เปอร์เซ็นต์ เสียได้ไม่เกินไม้ละ ${money(n[0] * pct / 100)} ค่ะ"
    }

    /** ทองคำ: 1 ล็อต = 100 ออนซ์ "คำนวณล็อต เสี่ยง 20 ระยะ 5" */
    private fun lot(n: List<Double>): String {
        if (n.size < 2 || n[1] <= 0) return "บอกเงินที่ยอมเสีย กับระยะสต็อปเป็นราคาทองค่ะ เช่น คำนวณล็อต เสี่ยง 20 ระยะ 5"
        val v = Math.floor(n[0] / (n[1] * 100) * 100) / 100
        if (v < 0.01) return "ระยะสต็อปนี้ แม้ล็อตเล็กสุดก็เสี่ยงเกินที่ตั้งไว้ค่ะ แนะนำให้ข้ามไม้นี้นะคะ"
        return "สำหรับทองคำ ใช้ประมาณ ${money(v)} ล็อตค่ะ เช็กขนาดสัญญาของโบรกด้วยนะคะ"
    }

    private val lines = arrayOf(
        "หนูอยู่ตรงนี้นะคะ อยากให้ช่วยวางแผนก็บอกได้เลยค่ะ",
        "รอจังหวะดี ๆ ไม่ต้องรีบเข้านะคะ",
        "อย่าลืมตั้งสต็อปลอสทุกไม้นะคะ",
        "พักสายตาบ้างนะคะ ดื่มน้ำด้วยค่ะ",
        "แอบดูอยู่นะคะ ว่าจะไล่ราคาหรือเปล่า",
        "เงียบจังเลย ลืมหนูไปแล้วหรือกำลังลุ้นกราฟคะ",
        "อยากรู้ว่าควรใช้กี่ล็อต ถามหนูได้นะคะ",
        "ว่างๆ มาเป่ายิ้งฉุบกับหนูไหมคะ",
        "วันนี้จดบันทึกเทรดหรือยังคะ",
        "ยืดเส้นหน่อยไหมคะ นั่งนานแล้วนะ",
        "ไม่มีจุดเข้า ก็ไม่ต้องเข้านะคะ"
    )
    fun idleLine() = lines.random()

    private var taps = 0
    /** แตะตัวน้อง: เขินก่อน แตะบ่อย ๆ จะเริ่มหยอก */
    fun tapLine(): String {
        val shy = arrayOf("ว้าย ตกใจหมดเลยค่ะ", "อ๊ะ มองหนูอยู่เหรอคะ เขินนะ", "หนูอยู่นี่ค่ะ มีอะไรให้ช่วยคะ", "จั๊กจี้ค่ะ", "เรียกหนูเหรอคะ")
        val tease = arrayOf("จิ้มอีกแล้ว กราฟอยู่ทางโน้นนะคะ", "ว่างขนาดนี้ แปลว่ายังไม่มีจุดเข้าใช่ไหมคะ", "จิ้มบ่อยแบบนี้ หนูคิดค่าจิ้มเป็นการตั้งสต็อปลอสนะคะ")
        taps++
        return if (taps % 4 == 0) tease.random() else shy.random()
    }
}
