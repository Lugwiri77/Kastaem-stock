package com.kastaem.stock.ui

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A beep and a buzz for every scan, so someone looking at the shelf, not the screen, knows
 * it took: one short beep when it's counted or found, a low double one when it isn't.
 */
@Singleton
class Feedback @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }.getOrNull() }
    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    }

    fun ok() {
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
        buzz(40)
    }

    fun bad() {
        tone?.startTone(ToneGenerator.TONE_PROP_NACK, 300)
        buzz(250)
    }

    private fun buzz(ms: Long) {
        val v = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(ms)
        }
    }
}
