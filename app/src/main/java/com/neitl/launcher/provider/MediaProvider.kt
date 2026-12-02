package com.neitl.launcher.provider

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import com.neitl.launcher.data.MediaState
import com.neitl.launcher.service.NeitlNotificationService

class MediaProvider(
    private val context: Context,
    private val onStateChanged: (MediaState) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val listenerComponent = ComponentName(context, NeitlNotificationService::class.java)

    private var activeController: MediaController? = null
    private var observing = false

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindBestController(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            emitCurrentState()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            emitCurrentState()
        }

        override fun onSessionDestroyed() {
            unbindController()
            refreshOnce()
        }
    }

    fun start() {
        if (observing) return
        if (!NeitlNotificationService.isPermissionGranted(context) || manager == null) {
            onStateChanged(MediaState(active = false))
            return
        }
        try {
            manager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, mainHandler)
            observing = true
            refreshOnce()
        } catch (_: SecurityException) {
            onStateChanged(MediaState(active = false))
        }
    }

    fun stop() {
        if (observing && manager != null) {
            try {
                manager.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (_: Exception) {
            }
            observing = false
        }
        unbindController()
    }

    private fun refreshOnce() {
        if (manager == null || !NeitlNotificationService.isPermissionGranted(context)) {
            onStateChanged(MediaState(active = false))
            return
        }
        try {
            val controllers = manager.getActiveSessions(listenerComponent)
            bindBestController(controllers)
        } catch (_: Exception) {
            onStateChanged(MediaState(active = false))
        }
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull {
                val st = it.playbackState?.state
                st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_BUFFERING
            }
            ?: controllers.firstOrNull()

        if (chosen?.sessionToken != activeController?.sessionToken) {
            unbindController()
            activeController = chosen
            try {
                chosen?.registerCallback(controllerCallback, mainHandler)
            } catch (_: Exception) {
            }
        }
        emitCurrentState()
    }

    private fun unbindController() {
        try {
            activeController?.unregisterCallback(controllerCallback)
        } catch (_: Exception) {
        }
        activeController = null
    }

    private fun emitCurrentState() {
        val ctrl = activeController
        if (ctrl == null) {
            onStateChanged(MediaState(active = false))
            return
        }
        val meta = ctrl.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.trim().orEmpty()
        val playing = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING

        if (title.isEmpty() && artist.isEmpty() && !playing) {
            onStateChanged(MediaState(active = false))
            return
        }
        onStateChanged(
            MediaState(
                active = true,
                isPlaying = playing,
                title = title.ifEmpty { ctrl.packageName.substringAfterLast('.') },
                artist = artist,
                packageName = ctrl.packageName
            )
        )
    }

    fun playPause() {
        val ctrl = activeController ?: return
        val tc = ctrl.transportControls
        if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) {
            tc.pause()
        } else {
            tc.play()
        }
    }

    fun next() {
        activeController?.transportControls?.skipToNext()
    }

    fun previous() {
        activeController?.transportControls?.skipToPrevious()
    }

    fun openPlayer() {
        val pkg = activeController?.packageName ?: return
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }
}
