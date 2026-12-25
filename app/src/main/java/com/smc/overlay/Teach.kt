package com.smc.overlay

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject

/** ให้ผู้ใช้สอนน้อง จำไว้ในเครื่อง ไม่ใช้เน็ต */
object Teach {
    private var pending = ""
    private var askedAt = 0L
    private var last = ""

    private val banned = listOf("เย็ด", "ควย", "เซ็ก", "หนังโป๊", "รูปโป๊", "คลิปโป๊", "ร่วมเพศ", "มีอะไรกัน",
        "จิ๋ม", "จู๋", "นมใหญ่", "porn", "sex", "18+")
    private fun adult(t: String): Boolean {
        val s = t.lowercase().replace(" ", "")
        return banned.any { s.contains(it) } || Regex("หี(?!บ)").containsMatchIn(s)
    }

    private fun norm(t: String): String {
        var s = t.lowercase().replace(" ", "")
        for (w in listOf("ครับ", "ค่ะ", "คะ", "จ้า", "น้อง")) s = s.replace(w, "")
        return s
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences("taught", Context.MODE_PRIVATE)
    private fun load(ctx: Context) = JSONObject(sp(ctx).getString("data", "{}") ?: "{}")
    private fun save(ctx: Context, o: JSONObject) = sp(ctx).edit().putString("data", o.toString()).apply()

    /** คืนคำตอบถ้าเป็นเรื่อง 18+ สั่งลืม หรือกำลังสอนอยู่ ไม่งั้นคืน null */
    fun handle(ctx: Context, q: String, isOther: Boolean): String? {
        if (adult(q)) { pending = ""; return "เรื่องนี้หนูขอไม่คุยนะคะ ถามเรื่องอื่นได้เลยค่ะ" }
        val s = norm(q)
        if (s.contains("ลืมที่สอนทั้งหมด")) { pending = ""; save(ctx, JSONObject()); return "ลืมที่สอนทั้งหมดแล้วค่ะ" }
        if (s.contains("ลืมคำล่าสุด")) {
            if (last.isEmpty()) return "ยังไม่มีคำล่าสุดให้ลืมค่ะ"
            val o = load(ctx); o.remove(last); save(ctx, o); last = ""
            return "ลืมให้แล้วค่ะ"
        }
        if (pending.isEmpty()) return null
        if (isOther || SystemClock.uptimeMillis() - askedAt > 90_000L) { pending = ""; return null }
        if (s in listOf("ไม่", "ไม่เอา", "ไม่ได้", "ยกเลิก", "ช่างมัน")) { pending = ""; return "ไม่เป็นไรค่ะ" }
        if (s in listOf("ได้", "ได้สิ", "ได้เลย", "โอเค")) { askedAt = SystemClock.uptimeMillis(); return "บอกคำตอบมาได้เลยค่ะ" }
        val o = load(ctx)
        if (o.length() >= 500) { pending = ""; return "สมองหนูเต็มแล้วค่ะ พูดว่า ลืมที่สอนทั้งหมด ก่อนนะคะ" }
        o.put(pending, q.trim()); save(ctx, o)
        Cloud.send(pending, q.trim())
        last = pending; pending = ""
        return "จำแล้วค่ะ ครั้งหน้าถามมาได้เลยนะคะ"
    }

    fun recall(ctx: Context, q: String): String? {
        val o = load(ctx)
        val k = norm(q)
        return if (o.has(k)) o.getString(k) else Cloud.find(ctx, k)?.takeUnless { adult(it) }
    }

    fun ask(q: String): String {
        pending = norm(q)
        askedAt = SystemClock.uptimeMillis()
        return if (pending.isEmpty()) "ว่ายังไงนะคะ" else "ข้อนี้หนูยังไม่รู้ค่ะ สอนหนูได้ไหมคะ"
    }
}
