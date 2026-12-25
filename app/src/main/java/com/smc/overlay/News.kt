package com.smc.overlay

import android.content.SharedPreferences
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale

data class NewsLine(val text: String, val color: Int, val alertKey: String? = null)

/** ข่าว USD ผลกระทบสูง จากปฏิทิน Forex Factory (โหลดชั่วโมงละครั้ง แล้วจำไว้ในเครื่อง) */
object News {
    private const val FEED = "https://nfs.faireconomy.media/ff_calendar_thisweek.json"
    private const val MIN = 60_000L
    @Volatile private var events: List<Pair<Long, String>> = emptyList()
    @Volatile private var fetched = 0L
    @Volatile private var tried = 0L
    @Volatile private var loaded = false

    fun refresh(sp: SharedPreferences) {
        val now = System.currentTimeMillis()
        if (!loaded) {
            loaded = true
            sp.getString("news_json", null)?.let {
                try { events = parse(it); fetched = sp.getLong("news_at", 0L) } catch (e: Exception) { }
            }
        }
        // สำเร็จแล้วเว้น 1 ชม. ถ้าล้มเหลวลองใหม่ทุก 10 นาที (เซิร์ฟเวอร์จำกัดความถี่)
        if (now - fetched < 60 * MIN || now - tried < 10 * MIN) return
        tried = now
        Thread {
            try {
                val con = URL(FEED).openConnection() as HttpURLConnection
                val text = try {
                    con.connectTimeout = 15000; con.readTimeout = 15000
                    con.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) MT5Z")
                    check(con.responseCode == 200)
                    con.inputStream.bufferedReader().use { it.readText() }
                } finally { con.disconnect() }
                events = parse(text)
                fetched = System.currentTimeMillis()
                sp.edit().putString("news_json", text).putLong("news_at", fetched).apply()
            } catch (e: Exception) { }
        }.start()
    }

    private fun parse(text: String): List<Pair<Long, String>> {
        val a = JSONArray(text)
        val out = ArrayList<Pair<Long, String>>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.optString("country") != "USD" || o.optString("impact") != "High") continue
            val at = try { OffsetDateTime.parse(o.getString("date")).toInstant().toEpochMilli() } catch (e: Exception) { continue }
            out.add(at to o.optString("title").take(24))
        }
        return out.sortedBy { it.first }
    }

    /** ข่าวแดงดอลลาร์ สำหรับให้เลขาอ่าน */
    fun spoken(): String {
        val now = System.currentTimeMillis()
        if (now - fetched > 12 * 60 * MIN) return "กำลังโหลดข่าวค่ะ ถามหนูใหม่อีกครั้งในสักครู่นะคะ"
        val fmt = SimpleDateFormat("EEEE HH:mm", Locale("th", "TH"))
        val past = events.lastOrNull { it.first <= now && now - it.first <= 15 * MIN }
        val warn = if (past != null) "เพิ่งมีข่าว " + past.second + " ระวังสเปรดค่ะ " else ""
        val next = events.filter { it.first > now }.take(2)
        if (next.isEmpty()) return warn + "สัปดาห์นี้ไม่มีข่าวแดงดอลลาร์แล้วค่ะ"
        return warn + "ข่าวแดงถัดไป " + next.joinToString(" และ ") { fmt.format(Date(it.first)) + " น. " + it.second } + " ค่ะ"
    }

    fun status(): NewsLine {
        val now = System.currentTimeMillis()
        if (now - fetched > 12 * 60 * MIN) return NewsLine("ข่าว: โหลดไม่ได้ · เช็กเอง", 0xFFFBBF24.toInt())
        val next = events.firstOrNull { it.first > now }
        if (next != null && next.first - now <= 30 * MIN) {
            val left = (next.first - now + MIN - 1) / MIN
            return NewsLine("🔴 ${next.second} อีก $left นาที · งดเข้า", 0xFFFF6B81.toInt(), "${next.first}")
        }
        val past = events.lastOrNull { it.first <= now && now - it.first <= 15 * MIN }
        if (past != null) return NewsLine("⚠ ช่วงข่าว ${past.second} · ระวังสเปรด", 0xFFFBBF24.toInt())
        if (next == null) return NewsLine("ข่าวแดง USD: สัปดาห์นี้หมดแล้ว", 0xFFD7D7D7.toInt())
        val t = SimpleDateFormat("EEE HH:mm", Locale("th", "TH")).format(Date(next.first))
        return NewsLine("ข่าว $t ${next.second}", 0xFFD7D7D7.toInt())
    }
}
