package com.xingclass.app.keepalive

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.xingclass.app.core.LogEvents
import com.xingclass.app.core.Logger

/**
 * Minimal 1dp, non-touchable, non-focusable overlay in the top-left corner.
 *
 * It is intentionally invisible: its only purpose is to give the process a lightweight
 * system-managed window that makes background kills less likely. It never blocks the UI and is
 * removed immediately when the permission/setting disappears.
 */
class OverlayKeepAlive(
    private val context: Context,
    private val logger: Logger,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var view: View? = null

    fun canDraw(): Boolean = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    fun isVisible(): Boolean = view != null

    fun show() {
        if (!canDraw()) {
            logger.event(LogEvents.KEEP_ALIVE_PERMISSION_MISSING)
            return
        }
        mainHandler.post {
            if (view != null) return@post
            val windowManager = context.getSystemService(WindowManager::class.java) ?: return@post
            val overlay = FrameLayout(context).apply {
                alpha = 0.01f
                isClickable = false
                isFocusable = false
                setBackgroundColor(0x00000000)
            }
            val params = WindowManager.LayoutParams(
                SIZE_PX,
                SIZE_PX,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
            }
            try {
                windowManager.addView(overlay, params)
                view = overlay
                logger.event(LogEvents.KEEP_ALIVE_STARTED)
            } catch (e: Throwable) {
                logger.failure(LogEvents.KEEP_ALIVE_PERMISSION_MISSING, e)
                view = null
            }
        }
    }

    fun hide() {
        mainHandler.post {
            val current = view ?: return@post
            view = null
            runCatching {
                context.getSystemService(WindowManager::class.java)?.removeView(current)
            }
            logger.event(LogEvents.KEEP_ALIVE_STOPPED)
        }
    }

    private companion object {
        /** 1px is enough; this view is never meant to be seen. */
        const val SIZE_PX = 1
    }
}
