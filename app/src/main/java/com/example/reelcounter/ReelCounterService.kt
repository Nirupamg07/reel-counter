package com.example.reelcounter

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.*

class ReelCounterService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var counterText: TextView? = null

    private var lastCountTime = 0L
    private val SCROLL_COOLDOWN_MS = 450L

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        val root = rootInActiveWindow ?: return

        val isReelsOrShorts = when (pkg) {
            "com.instagram.android" -> isInstagramReels(root)
            "com.google.android.youtube" -> isYouTubeShorts(root)
            else -> false
        }

        if (isReelsOrShorts) {
            showOverlay()
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                val now = System.currentTimeMillis()
                if (now - lastCountTime > SCROLL_COOLDOWN_MS) {
                    lastCountTime = now
                    incrementTodayCount()
                }
            }
        } else {
            hideOverlay()
        }
    }

    private fun isInstagramReels(root: AccessibilityNodeInfo): Boolean {
        val reelsIds = listOf("com.instagram.android:id/clips_viewer_view_pager")
        return reelsIds.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun isYouTubeShorts(root: AccessibilityNodeInfo): Boolean {
        val shortsIds = listOf("com.google.android.youtube:id/reel_player_page_container")
        return shortsIds.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun getTodayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    private fun incrementTodayCount() {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        val today = getTodayKey()
        val count = prefs.getInt(today, 0) + 1
        prefs.edit().putInt(today, count).apply()
        counterText?.text = "Reels: $count"
    }

    private fun showOverlay() {
        if (overlayView != null) return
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
        counterText = overlayView?.findViewById(R.id.counterText)

        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        counterText?.text = "Reels: ${prefs.getInt(getTodayKey(), 0)}"

        windowManager?.addView(overlayView, params)
    }

    private fun hideOverlay() {
        if (overlayView != null) {
            windowManager?.removeView(overlayView)
            overlayView = null
        }
    }

    override fun onInterrupt() {
        hideOverlay()
    }

    override fun onDestroy() {
        super.onDestroy()
        hideOverlay()
    }
}
