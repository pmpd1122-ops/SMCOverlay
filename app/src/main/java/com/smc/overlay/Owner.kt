package com.smc.overlay

import android.app.Activity
import android.app.AlertDialog
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.View
import android.widget.Toast

/** เจ้าของเครื่อง: ล็อกแอปด้วยลายนิ้วมือ/รหัสล็อกเครื่อง (แอปไม่ได้เห็นหรือเก็บลายนิ้วมือ) */
object Owner {
    private const val AUTH = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
    private var unlocked = false

    private fun usable(a: Activity) =
        a.getSystemService(BiometricManager::class.java).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS

    /** เรียกตอนเปิดแอป: ครั้งแรกชวนตั้งค่า ครั้งต่อไปให้สแกน */
    fun gate(a: Activity, firstSetup: () -> Unit) {
        val sp = a.getSharedPreferences("cfg", Activity.MODE_PRIVATE)
        if (!sp.getBoolean("owner_asked", false)) {
            AlertDialog.Builder(a).setTitle("จดจำเจ้าของเครื่อง")
                .setMessage("สแกนลายนิ้วมือเพื่อล็อกแอป แล้วสอนเสียงเรียก น้องเลขา")
                .setCancelable(false)
                .setPositiveButton("ตั้งค่า") { _, _ ->
                    sp.edit().putBoolean("owner_asked", true).apply()
                    if (usable(a)) scan(a) {
                        sp.edit().putBoolean("owner_lock", true).apply()
                        firstSetup()
                    } else {
                        Toast.makeText(a, "เครื่องยังไม่ได้ตั้งล็อกหน้าจอ จึงข้ามลายนิ้วมือ", Toast.LENGTH_LONG).show()
                        firstSetup()
                    }
                }
                .setNegativeButton("ไว้ก่อน") { _, _ -> sp.edit().putBoolean("owner_asked", true).apply() }
                .show()
        } else if (sp.getBoolean("owner_lock", false) && !unlocked && usable(a)) {
            scan(a) { }
        }
    }

    private fun scan(a: Activity, ok: () -> Unit) {
        val root: View = a.window.decorView
        root.visibility = View.INVISIBLE
        BiometricPrompt.Builder(a).setTitle("ยืนยันเจ้าของเครื่อง")
            .setAllowedAuthenticators(AUTH).build()
            .authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                    root.visibility = View.VISIBLE
                    ok()
                }
                override fun onAuthenticationError(code: Int, msg: CharSequence) { a.finish() }
            })
    }
}
