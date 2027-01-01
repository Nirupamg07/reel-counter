package com.example.reelcounter

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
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
    private var overlayParams: WindowManager.LayoutParams? = null
    private var catIcon: ImageView? = null
    private var reelCountText: TextView? = null
    private var counterText: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private var isTimerRunning = false
    private var lastTickTime = 0L

    private var lastCountTime = 0L
    private var lastReelIndex = -1
    private val SCROLL_COOLDOWN_MS = 450L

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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        if (pkg == "com.android.systemui" || pkg == packageName) return

        if (pkg != "com.instagram.android" && pkg != "com.google.android.youtube") {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                hideOverlay()
                lastReelIndex = -1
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
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                val currentIndex = event.fromIndex
                val now = System.currentTimeMillis()

                if (currentIndex >= 0 && currentIndex != lastReelIndex && now - lastCountTime > SCROLL_COOLDOWN_MS) {
                    if (lastReelIndex != -1) {
                        val newCount = incrementCountToday()
                        reelCountText?.text = "$newCount"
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
        val ids = listOf("com.instagram.android:id/clips_viewer_view_pager")
        return ids.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun isYouTubeShorts(root: AccessibilityNodeInfo): Boolean {
        val ids = listOf("com.google.android.youtube:id/reel_player_page_container")
        return ids.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun todayString(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    private fun timeKey(): String = "time_${todayString()}"
    private fun countKey(): String = "count_${todayString()}"

    private fun getSecondsToday(): Long {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        return prefs.getLong(timeKey(), 0L)
    }

    private fun addSecondsToday(seconds: Long): Long {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        val key = timeKey()
        val total = prefs.getLong(key, 0L) + seconds
        prefs.edit().putLong(key, total).apply()
        return total
    }

    private fun getCountToday(): Int {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        return prefs.getInt(countKey(), 0)
    }

    private fun incrementCountToday(): Int {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        val key = countKey()
        val next = prefs.getInt(key, 0) + 1
        prefs.edit().putInt(key, next).apply()
        return next
    }

    private fun saveOverlayPosition(x: Int, y: Int) {
        getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
            .edit()
            .putInt("overlay_x", x)
            .putInt("overlay_y", y)
            .apply()
    }

    private fun renderMood(totalSeconds: Long) {
        val fifteenMinBlocks = (totalSeconds / (15L * 60L)).toInt()
        val catDrawable = when {
            fifteenMinBlocks >= 3 -> R.drawable.cat_furious
            fifteenMinBlocks == 2 -> R.drawable.cat_mad
            fifteenMinBlocks == 1 -> R.drawable.cat_annoyed
            else -> R.drawable.cat_calm
        }
        catIcon?.setImageResource(catDrawable)

        val mins = totalSeconds / 60L
        val secs = totalSeconds % 60L
        counterText?.text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
    }

    private fun attachDragListener(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    // Gravity.END means positive dx moves left toward the center
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    params.x = (initialX + dx).coerceAtLeast(0)
                    params.y = (initialY + dy).coerceAtLeast(0)
                    windowManager?.updateViewLayout(v, params)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveOverlayPosition(params.x, params.y)
                    true
                }
                else -> false
            }
        }
    }

    private fun showOverlay() {
        if (overlayView == null) {
            val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
            val savedX = prefs.getInt("overlay_x", 24)
            val savedY = prefs.getInt("overlay_y", 160)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = savedX
                y = savedY
            }

            val view = LayoutInflater.from(this).inflate(R.layout.floating_counter, null)
            catIcon = view.findViewById(R.id.catIcon)
            reelCountText = view.findViewById(R.id.reelCountText)
            counterText = view.findViewById(R.id.counterText)

            reelCountText?.text = "${getCountToday()}"
            renderMood(getSecondsToday())
            attachDragListener(view, params)

            overlayView = view
            overlayParams = params
            windowManager?.addView(view, params)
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
            overlayParams = null
            catIcon = null
            reelCountText = null
            counterText = null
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
