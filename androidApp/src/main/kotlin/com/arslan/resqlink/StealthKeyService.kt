package com.arslan.resqlink

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

class StealthKeyService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val tapTimestamps = mutableListOf<Long>()

    private var isHoldPending = false
    private var pendingTargetAgency = "15"
    private var keyDownTime = 0L

    private val tapWindowMs = 2200L
    private val maxTapDurationMs = 550L
    private val holdDurationMs = 3000L

    private val triggerRunnable = Runnable {
        if (isHoldPending) {
            isHoldPending = false
            tapTimestamps.clear()

            val isRescue1122 = pendingTargetAgency == "1122"
            triggerVibration(if (isRescue1122) 2 else 1)
            launchGraceCountdown(
                targetAgency = pendingTargetAgency,
                enableVoiceKeywordCheck = !isRescue1122
            )
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyEvent(event)
        }

        val now = System.currentTimeMillis()

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    keyDownTime = now
                    pruneOldTaps(now)

                    when (tapTimestamps.size) {
                        2 -> {
                            pendingTargetAgency = "1122"
                            isHoldPending = true
                            handler.removeCallbacks(triggerRunnable)
                            handler.postDelayed(triggerRunnable, holdDurationMs)
                        }

                        3 -> {
                            pendingTargetAgency = "15"
                            isHoldPending = true
                            handler.removeCallbacks(triggerRunnable)
                            handler.postDelayed(triggerRunnable, holdDurationMs)
                        }
                    }
                }
            }

            KeyEvent.ACTION_UP -> {
                val pressDuration = now - keyDownTime

                if (isHoldPending) {
                    isHoldPending = false
                    handler.removeCallbacks(triggerRunnable)
                }

                if (pressDuration <= maxTapDurationMs) {
                    pruneOldTaps(now)
                    tapTimestamps.add(now)
                } else {
                    tapTimestamps.clear()
                }
            }
        }

        return super.onKeyEvent(event)
    }

    private fun pruneOldTaps(now: Long) {
        tapTimestamps.removeAll { now - it > tapWindowMs }
    }

    private fun triggerVibration(pulses: Int) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val pattern = if (pulses == 2) {
                longArrayOf(0, 160, 120, 160)
            } else {
                longArrayOf(0, 320)
            }
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(320)
        }
    }

    private fun launchGraceCountdown(targetAgency: String, enableVoiceKeywordCheck: Boolean) {
        val graceSeconds = getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
            .getInt("stealth_grace_seconds", 8)

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra("EXTRA_STEALTH_PENDING", true)
            putExtra("EXTRA_TARGET_AGENCY", targetAgency)
            putExtra("EXTRA_VOICE_LISTEN", enableVoiceKeywordCheck)
            putExtra("EXTRA_GRACE_SECONDS", graceSeconds)
        }
        startActivity(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
        isHoldPending = false
        handler.removeCallbacks(triggerRunnable)
        tapTimestamps.clear()
    }

    override fun onDestroy() {
        super.onDestroy()
        isHoldPending = false
        handler.removeCallbacks(triggerRunnable)
        tapTimestamps.clear()
    }
}