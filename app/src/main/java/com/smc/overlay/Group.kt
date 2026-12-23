package com.smc.overlay

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** สัญญาณกลุ่ม: ส่งเฉพาะคู่เงิน TF ทิศ และราคา (ไม่ส่งภาพ) แล้วนับว่ากี่เครื่องเห็นตรงกัน */
object Group {
    private const val URL_ = "https://rnmyvetaezivneqnodno.supabase.co/rest/v1/rpc/sync_signal"
    private const val KEY = "sb_publishable_eCFf8-tpS0wWja1ImcvzRQ_c-4_sPTz"

    private data class Sig(val id: Long, val tf: String, val dir: Int, val entry: Double, val sl: Double,
                           val tp1: Double, val age: Int, val votes: Int, val mine: Boolean)

    @Volatile private var list: List<Sig> = emptyList()
    @Volatile private var listSym = ""
    @Volatile private var fetched = 0L
    @Volatile private var tried = 0L

    private fun window(tf: String) = if (tf == "M1") 180 else 720

    /** เรียกได้ทุกรอบ จะดึงจริงทุก 30 วินาที */
    fun poll(c: Context, symbol: String) {
        if (symbol.isEmpty() || System.currentTimeMillis() - tried < 30_000L) return
        call(c, symbol, null, null)
    }

    fun report(c: Context, sp: SharedPreferences, symbol: String, tf: String, bull: Boolean, entry: Double, sl: Double, tp1: Double) {
        if (symbol.isEmpty() || (tf != "M5" && tf != "M1")) return
        val id = symbol + tf + bull + Math.round(entry / (entry * 0.0004))
        val now = System.currentTimeMillis()
        if (id == sp.getString("group_sent", "") && now - sp.getLong("group_sent_at", 0L) < window(tf) * 1000L) return
        val body = JSONObject().put("tf", tf).put("dir", if (bull) 1 else -1).put("entry", entry).put("sl", sl).put("tp1", tp1)
        call(c, symbol, body) { sp.edit().putString("group_sent", id).putLong("group_sent_at", now).apply() }
    }

    private fun call(c: Context, symbol: String, rep: JSONObject?, onOk: (() -> Unit)?) {
        val key = Lic.key(c) ?: return
        tried = System.currentTimeMillis()
        Thread {
            try {
                val device = Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID)
                val body = JSONObject().put("p_key", key).put("p_device", device).put("p_symbol", symbol)
                if (rep != null) body.put("p_report", rep)
                val con = URL(URL_).openConnection() as HttpURLConnection
                val text = try {
                    con.requestMethod = "POST"; con.doOutput = true
                    con.connectTimeout = 10000; con.readTimeout = 10000
                    con.setRequestProperty("apikey", KEY)
                    con.setRequestProperty("Content-Type", "application/json")
                    con.outputStream.use { it.write(body.toString().toByteArray()) }
                    check(con.responseCode == 200)
                    con.inputStream.bufferedReader().use { it.readText() }
                } finally { con.disconnect() }
                val a = JSONArray(text)
                list = (0 until a.length()).map {
                    val o = a.getJSONObject(it)
                    Sig(o.getLong("id"), o.getString("tf"), o.getInt("dir"), o.getDouble("entry"), o.getDouble("sl"),
                        o.getDouble("tp1"), o.getInt("age"), o.getInt("votes"), o.getBoolean("mine"))
                }
                listSym = symbol; fetched = System.currentTimeMillis()
                onOk?.invoke()
            } catch (e: Exception) { }
        }.start()
    }

    private fun f(v: Double) = String.format(Locale.US, if (v > 20) "%.2f" else "%.5f", v)
    private fun age(s: Sig) = s.age + ((System.currentTimeMillis() - fetched) / 1000).toInt()

    /** บรรทัดสำหรับแดชบอร์ด; alertKey มีเมื่อเป็นจุดใหม่จากเครื่องอื่น */
    fun lines(symbol: String): List<NewsLine> {
        if (symbol.isEmpty() || symbol != listSym) return emptyList()
        if (System.currentTimeMillis() - fetched > 120_000L) return listOf(NewsLine("กลุ่ม: เชื่อมต่อไม่ได้", 0xFF9CA3AF.toInt()))
        val s = list.firstOrNull { age(it) < 30 * 60 } ?: return emptyList()
        val clash = list.any { it.tf == s.tf && it.dir != s.dir && Math.abs(it.age - s.age) < window(s.tf) }
        val side = if (s.dir > 0) "BUY" else "SELL"
        val head = when {
            clash -> "⚠ กลุ่มขัดแย้ง ${s.tf}"
            s.votes >= 2 -> "✅ กลุ่มยืนยัน ${s.votes} เครื่อง"
            else -> "⏳ กลุ่มรอยืนยัน"
        }
        val color = when { clash -> 0xFFFBBF24.toInt(); s.votes >= 2 -> 0xFF22C55E.toInt(); else -> 0xFFD7D7D7.toInt() }
        val alert = if (!s.mine && age(s) < window(s.tf)) "${s.id}" else null
        return listOf(
            NewsLine("$head · ${s.tf} $side ${f(s.entry)} · ${age(s) / 60} น.ก่อน", color, alert),
            NewsLine("กลุ่ม SL ${f(s.sl)} · TP ${f(s.tp1)}", color)
        )
    }
}
