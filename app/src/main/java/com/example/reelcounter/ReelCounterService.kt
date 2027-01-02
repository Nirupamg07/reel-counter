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
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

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
    private val FALLBACK_SWIPE_COOLDOWN_MS = 900L

    private var lastActivePkg: String? = null
    private var lastNonReelEventTime = 0L
    private val HIDE_GRACE_MS = 1200L

    private val SUPPORTED_PACKAGES = setOf(
        "com.instagram.android",
        "com.google.android.youtube",
        "com.facebook.katana"
    )

    private val ticker = object : Runnable {
        override fun run() {
            if (overlayView == null) {
                isTimerRunning = false
                return
            }

            checkDailyResetSummary()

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

        val now = System.currentTimeMillis()

        if (pkg !in SUPPORTED_PACKAGES) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                hideOverlay()
                lastReelIndex = -1
                lastActivePkg = null
            }
            return
        }

        val root = rootInActiveWindow
        val isReelsOrShorts = when (pkg) {
            "com.instagram.android" -> root != null && isInstagramReels(root)
            "com.google.android.youtube" -> isYouTubeShorts(root, event)
            "com.facebook.katana" -> isFacebookReels(root, event)
            else -> false
        }

        if (isReelsOrShorts) {
            lastActivePkg = pkg
            lastNonReelEventTime = 0L
            showOverlay()

            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                when (pkg) {
                    "com.google.android.youtube",
                    "com.facebook.katana" -> handleScrollWithFallback(event, now)
                    else -> handleIndexedScroll(event, now)
                }
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if ((lastActivePkg == "com.google.android.youtube" || lastActivePkg == "com.facebook.katana") &&
                pkg == lastActivePkg
            ) {
                if (lastNonReelEventTime == 0L) {
                    lastNonReelEventTime = now
                    return
                }
                if (now - lastNonReelEventTime < HIDE_GRACE_MS) {
                    return
                }
            }
            hideOverlay()
            lastReelIndex = -1
            lastActivePkg = null
        }
    }

    private fun handleIndexedScroll(event: AccessibilityEvent, now: Long) {
        val currentIndex = event.fromIndex
        if (currentIndex >= 0 && currentIndex != lastReelIndex && now - lastCountTime > SCROLL_COOLDOWN_MS) {
            if (lastReelIndex != -1) {
                val newCount = incrementCountToday()
                reelCountText?.text = "$newCount"
            }
            lastReelIndex = currentIndex
            lastCountTime = now
        }
    }

    private fun handleScrollWithFallback(event: AccessibilityEvent, now: Long) {
        val currentIndex = event.fromIndex
        if (currentIndex >= 0) {
            if (currentIndex != lastReelIndex && now - lastCountTime > SCROLL_COOLDOWN_MS) {
                if (lastReelIndex != -1) {
                    val newCount = incrementCountToday()
                    reelCountText?.text = "$newCount"
                }
                lastReelIndex = currentIndex
                lastCountTime = now
            }
            return
        }

        val deltaY = abs(event.scrollDeltaY)
        val hasMeaningfulScroll = deltaY >= 80 || (event.scrollDeltaY == 0 && event.toIndex >= 0)
        if (hasMeaningfulScroll && now - lastCountTime > FALLBACK_SWIPE_COOLDOWN_MS) {
            val newCount = incrementCountToday()
            reelCountText?.text = "$newCount"
            lastCountTime = now
        }
    }

    private fun isInstagramReels(root: AccessibilityNodeInfo): Boolean {
        val reelsIds = listOf("com.instagram.android:id/clips_viewer_view_pager")
        return reelsIds.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }
    }

    private fun isYouTubeShorts(root: AccessibilityNodeInfo?, event: AccessibilityEvent): Boolean {
        if (root != null) {
            val shortsIds = listOf(
                "com.google.android.youtube:id/reel_player_page_container",
                "com.google.android.youtube:id/reel_recycler",
                "com.google.android.youtube:id/shorts_pivot_button",
                "com.google.android.youtube:id/reel_watch_fragment_root"
            )
            if (shortsIds.any { root.findAccessibilityNodeInfosByViewId(it).isNotEmpty() }) {
                return true
            }
            if (hasKeywordsInNode(root, listOf("shorts", "remix"), 0)) {
                return true
            }
        }

        return overlayView != null &&
            lastActivePkg == "com.google.android.youtube" &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED
    }

    private fun isFacebookReels(root: AccessibilityNodeInfo?, event: AccessibilityEvent): Boolean {
        val className = event.className?.toString()?.lowercase(Locale.getDefault()) ?: ""
        if (className.contains("reels")) {
            return true
        }

        if (root != null) {
            if (hasKeywordsInNode(root, listOf("reels", "original audio", "follow"), 0)) {
                return true
            }
        }

        return overlayView != null &&
            lastActivePkg == "com.facebook.katana" &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED
    }

    private fun hasKeywordsInNode(node: AccessibilityNodeInfo, keywords: List<String>, depth: Int): Boolean {
        if (depth > 5) return false
        val desc = node.contentDescription?.toString()?.lowercase(Locale.getDefault())
        val text = node.text?.toString()?.lowercase(Locale.getDefault())
        if (desc != null && keywords.any { desc.contains(it) }) return true
        if (text != null && keywords.any { text.contains(it) }) return true

        val childCount = node.childCount.coerceAtMost(12)
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            val matched = hasKeywordsInNode(child, keywords, depth + 1)
            child.recycle()
            if (matched) return true
        }
        return false
    }

    private fun todayString(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    private fun timeKey(day: String = todayString()): String = "time_$day"
    private fun countKey(day: String = todayString()): String = "count_$day"

    private fun formatSummaryTime(totalSeconds: Long): String {
        val hours = totalSeconds / 3600L
        val mins = (totalSeconds % 3600L) / 60L
        val secs = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.getDefault(), "%dh %02dm %02ds", hours, mins, secs)
        } else {
            String.format(Locale.getDefault(), "%dm %02ds", mins, secs)
        }
    }

    private fun checkDailyResetSummary() {
        val prefs = getSharedPreferences("reel_stats", Context.MODE_PRIVATE)
        val today = todayString()
        val lastDay = prefs.getString("last_active_day", null)

        if (lastDay == null) {
            prefs.edit().putString("last_active_day", today).apply()
            return
        }

        if (lastDay != today) {
            val prevCount = prefs.getInt(countKey(lastDay), 0)
            val prevSeconds = prefs.getLong(timeKey(lastDay), 0L)
            val summary = "Yesterday ($lastDay): $prevCount reels • ${formatSummaryTime(prevSeconds)}"

            prefs.edit()
                .putString("last_active_day", today)
                .putString("last_summary_text", summary)
                .apply()

            if (prevCount > 0 || prevSeconds > 0L) {
                Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
            }

            reelCountText?.text = "${getCountToday()}"
            renderMood(getSecondsToday())
        }
    }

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
        checkDailyResetSummary()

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
