package com.smc.overlay

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** คีย์ใช้งาน (1 คีย์ต่อ 1 เครื่อง) และแจ้งอัปเดต */
object Lic {
    private const val BASE = "https://rnmyvetaezivneqnodno.supabase.co/rest/v1/rpc/"
    private const val KEY = "sb_publishable_eCFf8-tpS0wWja1ImcvzRQ_c-4_sPTz"
    private var showing = false

    private fun sp(c: Context) = c.getSharedPreferences("license", Context.MODE_PRIVATE)
    fun key(c: Context) = sp(c).getString("key", null)

    private fun rpc(fn: String, body: JSONObject): String {
        val con = URL(BASE + fn).openConnection() as HttpURLConnection
        return try {
            con.requestMethod = "POST"; con.doOutput = true
            con.connectTimeout = 15000; con.readTimeout = 15000
            con.setRequestProperty("apikey", KEY)
            con.setRequestProperty("Content-Type", "application/json")
            con.outputStream.use { it.write(body.toString().toByteArray()) }
            check(con.responseCode == 200)
            con.inputStream.bufferedReader().use { it.readText() }.trim()
        } finally { con.disconnect() }
    }

    /** ok / invalid / used / expired / off / net (เรียกจากเธรดเบื้องหลัง) */
    fun check(c: Context, k: String): String = try {
        val id = Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID)
        val r = rpc("check_key", JSONObject().put("p_key", k).put("p_device", id)).trim('"')
        if (r == "ok") sp(c).edit().putString("key", k).apply()
        r
    } catch (e: Exception) { "net" }

    fun message(r: String) = when (r) {
        "used" -> "คีย์นี้ถูกใช้กับเครื่องอื่นแล้ว"
        "expired" -> "คีย์หมดอายุแล้ว"
        "off" -> "คีย์นี้ถูกปิดใช้งาน"
        "net" -> "เชื่อมต่อไม่ได้ กรุณาเช็กอินเทอร์เน็ต"
        else -> "คีย์ไม่ถูกต้อง"
    }

    /** ตรวจคีย์ซ้ำและเช็กเวอร์ชันใหม่ (ออฟไลน์ถือว่ายังใช้ได้) */
    fun guard(a: Activity) {
        Thread {
            val k = key(a)
            val r = if (k == null) "invalid" else check(a, k)
            if (r != "ok" && r != "net") a.runOnUiThread {
                sp(a).edit().clear().apply()
                Toast.makeText(a, message(r), Toast.LENGTH_LONG).show()
                a.stopService(Intent(a, CaptureService::class.java))
                a.startActivity(Intent(a, AuthActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            } else update(a)
        }.start()
    }

    private fun update(a: Activity) {
        try {
            val j = JSONObject(rpc("latest_release", JSONObject()))
            val mine = a.packageManager.getPackageInfo(a.packageName, 0).longVersionCode
            if (j.getLong("version_code") <= mine) return
            val force = j.optBoolean("force")
            a.runOnUiThread {
                if (showing || a.isFinishing || a.isDestroyed) return@runOnUiThread
                showing = true
                val d = AlertDialog.Builder(a)
                    .setTitle("มีเวอร์ชันใหม่ " + j.getString("version_name"))
                    .setMessage(j.optString("note"))
                    .setCancelable(!force)
                    .setPositiveButton("อัปเดต", null)
                    .apply { if (!force) setNegativeButton("ภายหลัง", null) }
                    .create()
                d.setOnDismissListener { showing = false }
                d.show()
                // ตั้งปุ่มเอง กล่องแบบบังคับจะไม่ปิดเมื่อกดอัปเดต
                d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(j.getString("apk_url")))) }
                    catch (e: Exception) { Toast.makeText(a, "เปิดลิงก์ไม่ได้", Toast.LENGTH_SHORT).show() }
                    if (!force) d.dismiss()
                }
            }
        } catch (e: Exception) { }   // ยังไม่มีรุ่นใหม่ หรือออฟไลน์
    }
}
