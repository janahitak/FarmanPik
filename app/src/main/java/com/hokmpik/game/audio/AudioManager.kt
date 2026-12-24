package com.hokmpik.game.audio

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.ArrayDeque

/**
 * Offline Sequential Audio Player (v0.1.0).
 *
 * Plays all 93 bundled Persian MP3 files from:
 *     app/src/main/assets/audio/
 *
 * Uses non-blocking prepareAsync() with generation guards so playback never blocks
 * the UI thread (zero ANR risk) and missing/unreadable assets NEVER crash the app.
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
    private var playbackGeneration = 0L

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
        playbackGeneration++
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
        val currentGen = ++playbackGeneration
        try {
            releasePlayer()
            isPlaying = true
            val player = MediaPlayer()
            mediaPlayer = player
            context.assets.openFd(assetPath).use { afd ->
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            player.setOnPreparedListener { prepared ->
                if (currentGen != playbackGeneration || mediaPlayer !== prepared) {
                    safeRelease(prepared)
                    return@setOnPreparedListener
                }
                try {
                    prepared.start()
                } catch (e: Exception) {
                    Log.d(TAG, "[Audio Safe Fallback] Start failed for $assetPath (${e.message})")
                    releasePlayer()
                    isPlaying = false
                    playNext()
                }
            }
            player.setOnCompletionListener { completed ->
                if (currentGen != playbackGeneration || mediaPlayer !== completed) {
                    safeRelease(completed)
                    return@setOnCompletionListener
                }
                releasePlayer()
                playNext()
            }
            player.setOnErrorListener { failed, _, _ ->
                if (currentGen != playbackGeneration || mediaPlayer !== failed) {
                    safeRelease(failed)
                    return@setOnErrorListener true
                }
                releasePlayer()
                playNext()
                true
            }
            player.prepareAsync()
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
            safeRelease(player)
        }
    }

    private fun safeRelease(player: MediaPlayer) {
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
