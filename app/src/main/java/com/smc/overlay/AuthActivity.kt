package com.smc.overlay

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.*

class AuthActivity : Activity() {
    private var avatar: String? = null
    private lateinit var photo: ImageView
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun row(h: Int = -2, bottom: Int = 12) = LinearLayout.LayoutParams(-1, h).apply { setMargins(0, 0, 0, dp(bottom)) }
    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        typeface = if (bold) Fonts.bold(context) else Fonts.regular(context)
    }

    override fun onResume() { super.onResume(); Lic.checkUpdate(this) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val editing = intent.getBooleanExtra("edit", false)
        if (Lic.key(this) == null) { askKey(); return }
        if (Auth.loggedIn(this) && !editing) { enter(); return }
        window.statusBarColor = 0xFF071024.toInt(); window.navigationBarColor = 0xFF03040A.toInt()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(32))
        }
        box.addView(text("MT5Z", 40f, -1, true).apply { letterSpacing = 0.25f; setShadowLayer(28f, 0f, 0f, 0xFF00E5FF.toInt()) }, row(bottom = 4))
        box.addView(text(if (editing) "แก้ไขโปรไฟล์" else "สร้างโปรไฟล์ของคุณ", 14f, 0xFF00E5FF.toInt()), row(bottom = 24))

        photo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF0C1628.toInt()) }
            foreground = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(3), 0xFF00E5FF.toInt()) }
            clipToOutline = true
            val old = if (editing) Auth.avatar(context) else null
            if (old != null) { setImageBitmap(old); avatar = Auth.encode(old) } else setImageResource(R.drawable.mt5z_icon)
            setOnClickListener { choose() }
        }
        box.addView(photo, LinearLayout.LayoutParams(dp(128), dp(128)))
        box.addView(text("แตะเพื่อเลือกรูปโปรไฟล์", 13f, 0xFF6F86A6.toInt()).apply {
            setPadding(0, dp(8), 0, dp(8)); setOnClickListener { choose() }
        }, row(bottom = 16))

        val name = EditText(this).apply {
            hint = "ตั้งชื่อของคุณ"; inputType = InputType.TYPE_CLASS_TEXT; textSize = 17f; gravity = Gravity.CENTER
            filters = arrayOf(android.text.InputFilter.LengthFilter(30))
            setTextColor(-1); setHintTextColor(0xFF6F86A6.toInt()); typeface = Fonts.regular(context)
            background = CutDrawable(0xE60C1628.toInt(), dp(12).toFloat(), 0xFF1E4A6E.toInt(), dp(1).toFloat())
            if (editing) setText(Auth.name(context))
        }
        box.addView(name, row(dp(56)))

        val msg = text("", 13f, 0xFFFFC857.toInt())
        box.addView(msg, row())
        val go = text(if (editing) "บันทึก" else "เริ่มใช้งาน", 18f, -1, true).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF00B8D9.toInt(), 0xFF7C5CFF.toInt()))
                .apply { cornerRadius = dp(6).toFloat() }
        }
        box.addView(go, row(dp(56), 16))
        go.setOnClickListener {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { msg.text = "กรุณาตั้งชื่อก่อน"; return@setOnClickListener }
            go.isEnabled = false; msg.text = "กำลังบันทึก…"
            val pic = avatar
            Thread {
                val err = Auth.save(applicationContext, n, pic)
                runOnUiThread {
                    go.isEnabled = true
                    if (err != null) msg.text = err else if (editing) finish() else enter()
                }
            }.start()
        }

        box.addView(text("เข้าร่วม MT5Z OFFICIAL COMMUNITY", 13f, 0xFF3DDC84.toInt(), true).apply {
            setPadding(0, dp(12), 0, dp(12))
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Links.LINE))) }
                catch (e: Exception) { msg.text = "เปิดลิงก์ไม่ได้" }
            }
        }, row())

        setContentView(ScrollView(this).apply {
            isFillViewport = true; background = CyberBg(resources.displayMetrics.density); addView(box)
        })
    }

    private fun askKey() {
        window.statusBarColor = 0xFF071024.toInt(); window.navigationBarColor = 0xFF03040A.toInt()
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun lp(h: Int = -2) = LinearLayout.LayoutParams(-1, h).apply { bottomMargin = px(16) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(px(28), px(32), px(28), px(32))
        }
        fun label(t: String, size: Float, color: Int) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER; typeface = Fonts.bold(context)
        }
        box.addView(label("MT5Z", 40f, -1), lp())
        box.addView(label("ใส่คีย์เพื่อเริ่มใช้งาน", 15f, 0xFF00E5FF.toInt()), lp())
        val input = EditText(this).apply {
            hint = "MT5Z-XXXX-XXXX-XXXX"; gravity = Gravity.CENTER; textSize = 17f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(-1); setHintTextColor(0xFF6F86A6.toInt())
            background = CutDrawable(0xE60C1628.toInt(), px(12).toFloat(), 0xFF1E4A6E.toInt(), d)
        }
        box.addView(input, lp(px(56)))
        val msg = label("", 13f, 0xFFFFC857.toInt())
        box.addView(msg, lp())
        val go = Button(this).apply { text = "ยืนยันคีย์" }
        box.addView(go, lp(px(56)))
        go.setOnClickListener {
            val k = input.text.toString().trim().uppercase()
            if (k.isEmpty()) { msg.text = "กรุณาใส่คีย์"; return@setOnClickListener }
            go.isEnabled = false; msg.text = "กำลังตรวจสอบ…"
            Thread {
                val r = Lic.check(applicationContext, k)
                runOnUiThread { go.isEnabled = true; if (r == "ok") recreate() else msg.text = Lic.message(r) }
            }.start()
        }
        setContentView(ScrollView(this).apply { isFillViewport = true; background = CyberBg(d); addView(box) })
    }

    private fun choose() {
        try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 7) }
        catch (e: Exception) { Toast.makeText(this, "เปิดคลังรูปไม่ได้", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (req != 7 || res != RESULT_OK || uri == null) return
        try {
            // ImageDecoder หมุนภาพตาม EXIF ให้ แล้วครอปกลางเป็นจัตุรัส 256px
            val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = 256f / minOf(info.size.width, info.size.height)
                if (k < 1f) d.setTargetSize(Math.round(info.size.width * k), Math.round(info.size.height * k))
            }
            val side = minOf(src.width, src.height)
            val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            photo.setImageBitmap(sq); avatar = Auth.encode(sq)
        } catch (e: Exception) { Toast.makeText(this, "อ่านรูปนี้ไม่ได้", Toast.LENGTH_SHORT).show() }
    }

    private fun enter() {
        startActivity(Intent(this, MainActivity::class.java)); finish()
    }
}

object Links {
    const val LINE = "https://line.me/ti/g2/_M2TbHqryYuFvSYnxAHUTi5cAztKlSeihxWZfg?utm_source=invitation&utm_medium=link_copy&utm_campaign=default"
}
