package com.example.mediapreview.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.util.Size
import android.widget.RemoteViews
import com.example.mediapreview.MainActivity
import com.example.mediapreview.R
import java.util.concurrent.Executors

class GalleryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        executor.execute {
            try {
                idsCopy.forEach { id ->
                    updateWidget(appContext, appWidgetManager, id)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor()

        fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_gallery)

            // Click on widget -> open app
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context, widgetId, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_preview_image, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_title, pendingIntent)

            // Load downsampled thumbnail off the main thread to avoid OOM / TransactionTooLargeException
            try {
                val cursor = context.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Images.Media._ID),
                    null, null,
                    "${MediaStore.Images.Media.DATE_ADDED} DESC"
                )
                cursor?.use {
                    if (it.moveToFirst()) {
                        val id = it.getLong(0)
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
                        )
                        val bitmap = context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
                        views.setImageViewBitmap(R.id.widget_preview_image, bitmap)
                    }
                }
            } catch (_: Exception) {
                // Fallback to default layout drawable
            }

            manager.updateAppWidget(widgetId, views)
        }

        fun refreshAll(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(
                ComponentName(appContext, GalleryWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            executor.execute {
                ids.forEach { updateWidget(appContext, manager, it) }
            }
        }
    }
}

