package com.example.reelcounter

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReelCounterService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var catIcon: ImageView? = null
    private var counterText: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private var isTimerRunning = false
    private var isScreenReceiverRegistered = false
    private var lastTickTime = 0L

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                hideOverlay()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (overlayView == null) {
                isTimerRunning = false
                return
            }

            val now = System.currentTimeMillis()
            val elapsedSec = ((now - lastTickTime) / 1000L).coerceAtLeast(0L)
            lastTickTime = now

            if (elapsedSec > 0L) {
                val totalSec = addSecondsToday(elapsedSec)
                renderMood(totalSec)
            }

            handler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (!isScreenReceiverRegistered) {
            registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            isScreenReceiverRegistered = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        // Ignore System UI and our own overlay so it never blinks
        if (pkg == "com.android.systemui" || pkg == packageName) return

        // Hide immediately when switching to any other app or home screen
        if (pkg != "com.instagram.android" && pkg != "com.google.android.youtube") {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                hideOverlay()
            }
            return
        }

        val root = rootInActiveWindow ?: return
        val onReelsOrShorts = when (pkg) {
            "com.instagram.android" -> isInstagramReels(root)
            "com.google.android.youtube" -> isYouTubeShorts(root)
            else -> false
        }

        if (onReelsOrShorts) {
            showOverlay()
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            hideOverlay()
        }
    }

    private fun isInstagramReels(root: AccessibilityNodeInfo): Boolean {
        val ids = listOf("com.instagram.android:id/clips_viewer_view_pager")
        return ids.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun isYouTubeShorts(root: AccessibilityNodeInfo): Boolean {
        val ids = listOf("com.google.android.youtube:id/reel_player_page_container")
        return ids.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun todayKey(): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        return "time_$day"
    }

    private fun getSecondsToday(): Long {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        return prefs.getLong(todayKey(), 0L)
    }

    private fun addSecondsToday(seconds: Long): Long {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        val key = todayKey()
        val total = prefs.getLong(key, 0L) + seconds
        prefs.edit().putLong(key, total).apply()
        return total
    }

    private fun renderMood(totalSeconds: Long) {
        val fifteenMinBlocks = (totalSeconds / (15L * 60L)).toInt()
        val catDrawable = when {
            fifteenMinBlocks >= 3 -> R.drawable.cat_furious // 45+ min
            fifteenMinBlocks == 2 -> R.drawable.cat_mad     // 30–44 min
            fifteenMinBlocks == 1 -> R.drawable.cat_annoyed // 15–29 min
            else -> R.drawable.cat_calm                   // 0–14 min
        }
        catIcon?.setImageResource(catDrawable)

        val mins = totalSeconds / 60L
        val secs = totalSeconds % 60L
        counterText?.text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
    }

    private fun showOverlay() {
        if (overlayView == null) {
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 24
                y = 160
            }

            overlayView = LayoutInflater.from(this).inflate(R.layout.floating_counter, null)
            catIcon = overlayView?.findViewById(R.id.catIcon)
            counterText = overlayView?.findViewById(R.id.counterText)

            renderMood(getSecondsToday())
            windowManager?.addView(overlayView, params)
        }

        if (!isTimerRunning) {
            isTimerRunning = true
            lastTickTime = System.currentTimeMillis()
            handler.postDelayed(ticker, 1000L)
        }
    }

    private fun hideOverlay() {
        isTimerRunning = false
        handler.removeCallbacks(ticker)

        if (overlayView != null) {
            windowManager?.removeView(overlayView)
            overlayView = null
            catIcon = null
            counterText = null
        }
    }

    override fun onInterrupt() {
        hideOverlay()
    }

    override fun onDestroy() {
        super.onDestroy()
        hideOverlay()
        if (isScreenReceiverRegistered) {
            unregisterReceiver(screenOffReceiver)
            isScreenReceiverRegistered = false
        }
    }
}
