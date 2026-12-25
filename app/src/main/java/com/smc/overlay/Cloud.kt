package com.smc.overlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** คลังคำกลาง: ส่งคำที่สอนไปรออนุมัติ และโหลดเฉพาะคำใหม่ */
object Cloud {
    private const val BASE = "https://uneuyhdbhqzuakkpluww.supabase.co/rest/v1/rpc/"
    private const val KEY = "sb_publishable_7W48ViAV9B8-3cOq7R-21Q__zAAI6a2"  // คีย์สาธารณะ
    private const val EVERY = 6 * 60 * 60 * 1000L
    @Volatile private var syncing = false

    private fun sp(ctx: Context) = ctx.getSharedPreferences("taught_cloud", Context.MODE_PRIVATE)

    fun find(ctx: Context, key: String): String? = sp(ctx).getString("q:$key", null)

    fun send(q: String, a: String) {
        thread { post("teach_nong", JSONObject().put("p_q", q).put("p_a", a)) }
    }

    /** เรียกได้บ่อย จะโหลดจริงไม่เกินทุก 6 ชั่วโมง */
    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        val p = sp(app)
        val now = System.currentTimeMillis()
        if (syncing || now - p.getLong("synced_at", 0L) < EVERY) return
        syncing = true
        thread {
            try {
                val since = p.getString("since", null) ?: "1970-01-01T00:00:00Z"
                val text = post("sync_nong", JSONObject().put("p_since", since)) ?: return@thread
                val rows = JSONArray(text)
                val e = p.edit()
                for (i in 0 until rows.length()) {
                    val o = rows.getJSONObject(i)
                    val k = "q:" + o.getString("q")
                    if (o.getString("status") == "ok") e.putString(k, o.getString("a")) else e.remove(k)
                    e.putString("since", o.getString("updated_at"))
                }
                // ถ้าได้เต็มชุด ให้โหลดต่อในครั้งถัดไปทันที
                if (rows.length() < 500) e.putLong("synced_at", now)
                e.apply()
            } catch (e: Exception) {
            } finally {
                syncing = false
            }
        }
    }

    /** คืนข้อความตอบกลับ หรือ null ถ้าไม่สำเร็จ */
    private fun post(fn: String, body: JSONObject): String? = try {
        val c = URL(BASE + fn).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 10000
            c.readTimeout = 10000
            c.setRequestProperty("apikey", KEY)
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        null
    }
}
