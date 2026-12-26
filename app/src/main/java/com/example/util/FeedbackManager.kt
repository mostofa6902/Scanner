package com.example.util

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

class FeedbackManager(private val context: Context) {

    private var lastBeepMs: Long = 0L

    fun triggerScanFeedback(vibrate: Boolean, beep: Boolean) {
        if (vibrate) vibrateSuccess()
        if (beep) playBeep()
    }

    @Suppress("DEPRECATION")
    private fun vibrateSuccess() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(70L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                vibrator.vibrate(70L)
            }
        }
    }

    @Synchronized
    private fun playBeep() {
        val now = System.currentTimeMillis()
        if (now - lastBeepMs < 350L) return
        lastBeepMs = now
        runCatching {
            val toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 65)
            toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 110)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                runCatching { toneGen.release() }
            }, 260L)
        }
    }
}
