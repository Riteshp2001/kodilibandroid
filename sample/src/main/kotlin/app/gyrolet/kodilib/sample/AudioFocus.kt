package app.gyrolet.kodilib.sample

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import app.gyrolet.kodilib.KodiLib

/**
 * The application owns the audio focus (Kodi doesn't request it in engine mode): it takes the
 * focus when playback starts and pauses Kodi when another app takes it.
 */
class AudioFocus(
    context: Context,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var held = false
    private var pausedByLoss = false

    private val listener =
        AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    pausedByLoss = KodiLib.player.currentState.isPlaying
                    KodiLib.player.pause()
                    if (change == AudioManager.AUDIOFOCUS_LOSS) held = false
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (pausedByLoss) KodiLib.player.play()
                    pausedByLoss = false
                }
            }
        }

    private val request: AudioFocusRequest? =
        if (Build.VERSION.SDK_INT >= 26) {
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                ).setOnAudioFocusChangeListener(listener)
                .build()
        } else {
            null
        }

    fun acquire() {
        if (held) return
        val result =
            if (Build.VERSION.SDK_INT >= 26) {
                audioManager.requestAudioFocus(request!!)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun release() {
        if (!held) return
        held = false
        if (Build.VERSION.SDK_INT >= 26) {
            audioManager.abandonAudioFocusRequest(request!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(listener)
        }
    }
}
