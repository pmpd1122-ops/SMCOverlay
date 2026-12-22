package com.smc.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** โปรไฟล์ผูกกับเครื่อง ไม่ใช้อีเมล (เรียก register/update/stillValid จาก background thread) */
object Auth {
    private const val BASE = "https://rnmyvetaezivneqnodno.supabase.co/rest/v1/rpc/"
    private const val KEY = "sb_publishable_eCFf8-tpS0wWja1ImcvzRQ_c-4_sPTz"  // คีย์สาธารณะ ใส่ในแอปได้

    private fun sp(c: Context) = c.getSharedPreferences("auth", Context.MODE_PRIVATE)
    private fun token(c: Context) = sp(c).getString("token", null)
    fun loggedIn(c: Context) = token(c) != null
    fun name(c: Context) = sp(c).getString("name", "") ?: ""
    fun avatar(c: Context): Bitmap? = sp(c).getString("avatar", null)?.let {
        val b = Base64.decode(it, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(b, 0, b.size)
    }
    fun forget(c: Context) { sp(c).edit().clear().apply() }

    fun encode(bmp: Bitmap): String {
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun rpc(fn: String, body: JSONObject): Pair<Int, String> {
        val con = URL(BASE + fn).openConnection() as HttpURLConnection
        return try {
            con.requestMethod = "POST"; con.doOutput = true
            con.connectTimeout = 15000; con.readTimeout = 15000
            con.setRequestProperty("apikey", KEY)
            con.setRequestProperty("Content-Type", "application/json")
            con.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = con.responseCode
            val text = (if (code < 400) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            code to text.trim()
        } finally { con.disconnect() }
    }

    /** สมัครใหม่หรือแก้โปรไฟล์ คืน null เมื่อสำเร็จ; avatar = null คือไม่มีรูป */
    fun save(c: Context, name: String, avatar: String?): String? = try {
        val old = token(c)
        val body = JSONObject().put("p_name", name).put("p_avatar", avatar ?: JSONObject.NULL)
        if (old != null) body.put("p_token", old)
        val (code, text) = rpc(if (old == null) "register_profile" else "update_profile", body)
        if (code != 200 || text == "false") "บันทึกไม่สำเร็จ (" + code + ")"
        else {
            val e = sp(c).edit().putString("name", name).putString("avatar", avatar)
            if (old == null) e.putString("token", text.trim('"'))
            e.apply()
            null
        }
    } catch (e: Exception) { "เชื่อมต่อไม่ได้ กรุณาเช็กอินเทอร์เน็ต" }

    /** false = โปรไฟล์ถูกลบจากระบบแล้ว (ออฟไลน์ถือว่ายังใช้ได้) */
    fun stillValid(c: Context): Boolean = try {
        val (code, text) = rpc("profile_exists", JSONObject().put("p_token", token(c)))
        !(code == 200 && text == "false")
    } catch (e: Exception) { true }
}
