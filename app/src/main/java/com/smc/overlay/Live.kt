package com.smc.overlay

/** แผนเทรดที่คำนวณได้ล่าสุด (ค่าราคาถูกจัดรูปแบบเป็นข้อความแล้ว) */
data class PlanSnap(
    val dir: Int,            // 1 = ซื้อ, -1 = ขาย
    val entry: String,
    val sl: String,
    val tp: String,
    val rr: String,
    val grade: String,       // A / B / C / -
    val score: Int,
    val max: Int,
    val zone: String,        // เช่น OB▲
    val ok: List<String>,    // เงื่อนไขที่ผ่าน
    val no: List<String>     // เงื่อนไขที่ยังไม่ผ่าน
)

/** สถานะสดจาก CaptureService ให้หน้าจอหลักอ่าน (อ่านอย่างเดียว ไม่ส่งออกนอกเครื่อง) */
object Live {
    @Volatile var updatedAt = 0L
    @Volatile var trend = 0
    @Volatile var price = "--"
    @Volatile var last = "-"
    @Volatile var zones = 0
    @Volatile var signals = 0
    @Volatile var session = "-"
    @Volatile var bias = "-"
    @Volatile var plan: PlanSnap? = null

    fun clear() {
        updatedAt = 0L
        plan = null
    }
}
