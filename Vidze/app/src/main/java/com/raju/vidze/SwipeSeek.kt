package com.raju.vidze

import android.annotation.SuppressLint
import android.text.format.DateUtils
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerView
import kotlin.math.abs

/** Swipe left or right on the picture to seek. A tap still shows or hides the controls. */
@SuppressLint("ClickableViewAccessibility")
fun PlayerView.enableSwipeSeek(player: ExoPlayer, onLabel: (String?) -> Unit) {
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var downX = 0f
    var downY = 0f
    var startMs = 0L
    var targetMs = 0L
    var seeking = false
    var moved = false

    setOnTouchListener { view, event ->
        val duration = player.duration
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                seeking = false
                moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!seeking && (abs(dx) > slop || abs(dy) > slop)) {
                    moved = true
                    if (abs(dx) > abs(dy) && duration > 0) {
                        seeking = true
                        downX = event.x
                        startMs = player.currentPosition
                        targetMs = startMs
                        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    }
                }
                if (seeking && duration > 0) {
                    // A full-width swipe covers a fifth of the video, at least 90 seconds
                    val span = maxOf(duration / 5, 90_000L).coerceAtMost(duration)
                    val shift = ((event.x - downX) / view.width * span).toLong()
                    targetMs = (startMs + shift).coerceIn(0L, duration)
                    player.seekTo(targetMs)
                    onLabel("${time(targetMs)} / ${time(duration)}")
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (seeking) {
                    player.setSeekParameters(SeekParameters.DEFAULT)
                    player.seekTo(targetMs)
                    onLabel(null)
                } else if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                    view.performClick()
                }
                seeking = false
            }
        }
        true
    }
}

private fun time(ms: Long): String = DateUtils.formatElapsedTime(ms / 1000)
