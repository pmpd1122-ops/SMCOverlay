package com.smc.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** แตะเฉพาะตัวหนังสือชื่อ TF ที่อ่านเจอเท่านั้น ไม่อ่านเนื้อหาแอปอื่น */
class AutoTf : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean { instance = null; return super.onUnbind(i) }

    fun tap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null)
    }

    companion object {
        @Volatile var instance: AutoTf? = null

        /** หาตำแหน่งคำที่ตรงเป๊ะในส่วนบนของจอ (part = สัดส่วนความสูง) */
        fun locate(full: Bitmap, word: String, part: Float): Pair<Float, Float>? = try {
            val img = Bitmap.createBitmap(full, 0, 0, full.width, (full.height * part).toInt())
            val res = Tasks.await(TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(InputImage.fromBitmap(img, 0)))
            res.textBlocks.flatMap { it.lines }.flatMap { it.elements }.firstOrNull { it.text == word }
                ?.boundingBox?.let { it.exactCenterX() to it.exactCenterY() }
        } catch (e: Throwable) { null }
    }
}
