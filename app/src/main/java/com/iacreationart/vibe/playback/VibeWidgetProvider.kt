package com.iacreationart.vibe.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import com.iacreationart.vibe.R

class VibeWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "com.iacreationart.vibe.WIDGET_TOGGLE"
        const val ACTION_NEXT = "com.iacreationart.vibe.WIDGET_NEXT"
        const val ACTION_PREV = "com.iacreationart.vibe.WIDGET_PREV"
        const val ACTION_VOL_UP = "com.iacreationart.vibe.WIDGET_VOL_UP"
        const val ACTION_VOL_DOWN = "com.iacreationart.vibe.WIDGET_VOL_DOWN"

        private var lastArtworkKey: String? = null
        private var lastArtwork: Bitmap? = null

        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, VibeWidgetProvider::class.java),
            )
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.vibe_widget)
            views.setTextViewText(
                R.id.widget_title,
                PlayerUiState.title.ifEmpty { context.getString(R.string.app_name) },
            )
            views.setTextViewText(R.id.widget_artist, PlayerUiState.artist)
            val artwork = loadArtwork(context, PlayerUiState.artworkUri)
            if (artwork != null) {
                views.setImageViewBitmap(R.id.widget_cover, artwork)
            } else {
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_music_note)
            }
            views.setImageViewResource(
                R.id.widget_play,
                if (PlayerUiState.playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
            )
            if (PlayerUiState.durationMs > 0) {
                views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
                views.setProgressBar(
                    R.id.widget_progress,
                    PlayerUiState.durationMs,
                    PlayerUiState.progressMs,
                    false,
                )
            } else {
                views.setViewVisibility(R.id.widget_progress, View.GONE)
            }
            views.setOnClickPendingIntent(R.id.widget_prev, pending(context, ACTION_PREV, 1))
            views.setOnClickPendingIntent(R.id.widget_play, pending(context, ACTION_TOGGLE, 2))
            views.setOnClickPendingIntent(R.id.widget_next, pending(context, ACTION_NEXT, 3))
            views.setOnClickPendingIntent(R.id.widget_vol_up, pending(context, ACTION_VOL_UP, 4))
            views.setOnClickPendingIntent(R.id.widget_vol_down, pending(context, ACTION_VOL_DOWN, 5))
            manager.updateAppWidget(ids, views)
        }

        private const val MAX_WIDGET_ART_SIZE = 256

        private fun loadArtwork(context: Context, uriString: String): Bitmap? {
            if (uriString.isBlank()) return null
            if (uriString == lastArtworkKey) return lastArtwork
            val bitmap = runCatching {
                context.contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, bounds)
                    var sample = 1
                    while (
                        bounds.outWidth / (sample * 2) >= MAX_WIDGET_ART_SIZE &&
                        bounds.outHeight / (sample * 2) >= MAX_WIDGET_ART_SIZE
                    ) {
                        sample *= 2
                    }
                    context.contentResolver.openInputStream(Uri.parse(uriString))?.use { raw ->
                        BitmapFactory.decodeStream(
                            raw,
                            null,
                            BitmapFactory.Options().apply { inSampleSize = sample },
                        )
                    }
                }
            }.getOrNull()
            if (bitmap != null) {
                lastArtworkKey = uriString
                lastArtwork = bitmap
            }
            return bitmap
        }

        private fun pending(context: Context, action: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, VibeWidgetProvider::class.java).setAction(action)
            val immutable = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or immutable,
            )
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        update(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE, ACTION_NEXT, ACTION_PREV -> {
                try {
                    context.startService(Intent(context, PlaybackService::class.java).setAction(intent.action))
                } catch (_: Throwable) {
                }
            }
            ACTION_VOL_UP, ACTION_VOL_DOWN -> {
                try {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    audio?.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        if (intent.action == ACTION_VOL_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                        AudioManager.FLAG_SHOW_UI,
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }
}
