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
    private var lastReelIndex = -1
    private val SCROLL_COOLDOWN_MS = 450L

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        // Ignore System UI (status bar, network speed, volume) and our own overlay
        if (pkg == "com.android.systemui" || pkg == packageName) return

        // If another real app or home screen takes focus, hide immediately
        if (pkg != "com.instagram.android" && pkg != "com.google.android.youtube") {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                hideOverlay()
                lastReelIndex = -1
            }
            return
        }

        val root = rootInActiveWindow ?: return
        val isReelsOrShorts = when (pkg) {
            "com.instagram.android" -> isInstagramReels(root)
            "com.google.android.youtube" -> isYouTubeShorts(root)
            else -> false
        }

        if (isReelsOrShorts) {
            showOverlay()
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                val currentIndex = event.fromIndex
                val now = System.currentTimeMillis()

                // Only count if the list actually moved to a different item index
                if (currentIndex >= 0 && currentIndex != lastReelIndex && now - lastCountTime > SCROLL_COOLDOWN_MS) {
                    // Don't count the very first Reel index captured when opening the tab
                    if (lastReelIndex != -1) {
                        incrementTodayCount()
                    }
                    lastReelIndex = currentIndex
                    lastCountTime = now
                }
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            hideOverlay()
            lastReelIndex = -1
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
