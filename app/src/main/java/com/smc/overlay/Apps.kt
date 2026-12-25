package com.smc.overlay

import android.content.Context
import android.content.Intent

/** สั่งเปิดแอปด้วยเสียง: อนุญาตเฉพาะ MT5 ส่วนเมนูใน MT5Z ระบบเดิมจัดการ */
object Apps {
    private val inside = listOf("เส้น", "โซน", "ตั้งค่า", "สมุด", "บันทึก", "สัญญาณ", "สแกน", "ข่าว", "เสียง", "ยังไง")
    private val mt5 = listOf("mt5", "metatrader5", "เอ็มที5", "เอ็มทีห้า", "เอ็มทีไฟ")

    /** คืน null ถ้าไม่ใช่คำสั่งเปิดแอป */
    fun open(ctx: Context, q: String): String? {
        if (!q.contains("เปิด") || inside.any { q.contains(it) }) return null
        val t = q.lowercase().replace(" ", "")
        // "เอ็มทีไฟว์ซี" คือแอปเราเอง ไม่ใช่ MT5
        if (t.contains("mt5z") || t.contains("เอ็มทีไฟว์ซี") || mt5.none { t.contains(it) })
            return "หนูเปิดได้แค่ MT5 กับเมนูในแอปนี้ค่ะ"
        val go = ctx.packageManager.getLaunchIntentForPackage("net.metaquotes.metatrader5")
            ?: return "หนูหา MT5 ในเครื่องไม่เจอค่ะ"
        return try {
            ctx.startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "เปิด MT5 ให้แล้วค่ะ"
        } catch (e: Throwable) { "เปิด MT5 ไม่ได้ค่ะ" }
    }
}
