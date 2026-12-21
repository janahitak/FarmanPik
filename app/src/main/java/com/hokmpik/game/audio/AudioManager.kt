package com.hokmpik.game.audio

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.ArrayDeque

/**
 * Offline Sequential Audio Player (v0.0.2).
 *
 * Plays all 93 bundled Persian MP3 files from:
 *     app/src/main/assets/audio/
 *
 * Keeps a safe No-Op fallback so a missing or unreadable asset NEVER crashes the app.
 */
class AudioManager(private val context: Context) {

    companion object {
        private const val TAG = "HokmAudioManager"
        const val AUDIO_ASSET_DIR = "audio"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val queue: ArrayDeque<String> = ArrayDeque()
    private var mediaPlayer: MediaPlayer? = null
    private var isPlaying = false

    /** Enqueues one or more MP3 filenames (relative to assets/audio/) for sequential playback. */
    fun playSequence(vararg fileNames: String) {
        if (fileNames.isEmpty()) return
        mainHandler.post {
            fileNames.forEach { queue.addLast(it) }
            if (!isPlaying) {
                playNext()
            }
        }
    }

    /** Clears pending clips and plays a single clip immediately (used for button/card selection). */
    fun speakImmediate(fileName: String) {
        mainHandler.post {
            stopAllInternal()
            queue.addLast(fileName)
            playNext()
        }
    }

    fun stopAll() {
        mainHandler.post { stopAllInternal() }
    }

    private fun stopAllInternal() {
        queue.clear()
        releasePlayer()
        isPlaying = false
    }

    private fun playNext() {
        val nextFile = queue.pollFirst()
        if (nextFile == null) {
            isPlaying = false
            return
        }

        val assetPath = "$AUDIO_ASSET_DIR/$nextFile"
        try {
            releasePlayer()
            isPlaying = true
            val player = MediaPlayer()
            mediaPlayer = player
            context.assets.openFd(assetPath).use { afd ->
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            player.setOnCompletionListener {
                releasePlayer()
                playNext()
            }
            player.setOnErrorListener { _, _, _ ->
                releasePlayer()
                playNext()
                true
            }
            player.prepare()
            player.start()
        } catch (e: Exception) {
            // Safe Fallback: missing or unreadable audio file must NEVER crash the app.
            Log.d(TAG, "[Audio Safe Fallback] Could not play asset: $assetPath (${e.message})")
            releasePlayer()
            isPlaying = false
            playNext()
        }
    }

    private fun releasePlayer() {
        val player = mediaPlayer
        mediaPlayer = null
        if (player != null) {
            try {
                if (player.isPlaying) player.stop()
            } catch (_: Exception) {
            }
            try {
                player.release()
            } catch (_: Exception) {
            }
        }
    }
}
