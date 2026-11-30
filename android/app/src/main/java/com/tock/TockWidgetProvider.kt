package com.tock

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.RemoteViews
import java.util.Calendar

class TockWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val ACTION_TICK = "com.tock.action.WIDGET_TICK"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TockWidgetProvider::class.java))
            for (id in ids) updateWidget(context, manager, id)
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val use24Hour = TockPreferences.is24Hour(context)

            // Widget pixel dimensions from the launcher
            val opts = manager.getAppWidgetOptions(widgetId)
            val density = context.resources.displayMetrics.density
            val dpW = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 220)
            val dpH = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140)
            val pxW = (dpW * density).toInt().coerceAtLeast(220)
            val pxH = (dpH * density).toInt().coerceAtLeast(140)

            val bitmap = TockWidgetRenderer.render(context, pxW, pxH, use24Hour)

            val views = RemoteViews(context.packageName, R.layout.widget_layout)
            views.setImageViewBitmap(R.id.widget_clock_image, bitmap)

            // Tap the widget → open Tock
            val launch = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context, widgetId, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_clock_image, pi)

            manager.updateAppWidget(widgetId, views)
        }

        private fun renderClock(
            context: Context,
            width: Int,
            height: Int,
            use24Hour: Boolean
        ): Bitmap {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            val view = TockClockView(context).apply {
                isPreview = false
                mockTime = null
                set24Hour(use24Hour)
                setBurnInProtection(false)
            }

            val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            view.measure(wSpec, hSpec)
            view.layout(0, 0, width, height)
            view.draw(canvas)

            return bmp
        }

        // ── Minute-level scheduling ─────────────────────────────────
        private fun scheduleNextMinute(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = tickPendingIntent(context)

            val next = Calendar.getInstance().apply {
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.MINUTE, 1)
            }
            // RTC (not WAKEUP) — only fires when screen is on, saves battery
            alarm.set(AlarmManager.RTC, next.timeInMillis, pi)
        }

        private fun cancelSchedule(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.cancel(tickPendingIntent(context))
        }

        private fun tickPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, TockWidgetProvider::class.java).apply {
                action = ACTION_TICK
            }
            return PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    // ── AppWidgetProvider callbacks ──────────────────────────────

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) updateWidget(context, manager, id)
        scheduleNextMinute(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        opts: android.os.Bundle
    ) {
        // Re-render at the new size when the user resizes the widget
        updateWidget(context, manager, id)
    }

    override fun onEnabled(context: Context) {
        // First widget placed — start the tick loop
        scheduleNextMinute(context)
    }

    override fun onDisabled(context: Context) {
        // Last widget removed — stop ticking
        cancelSchedule(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TICK) {
            updateAllWidgets(context)
            scheduleNextMinute(context)
        }
    }
}
