package com.example.audio

import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AudioPlayerManager {

    enum class State {
        IDLE, PLAYING, PAUSED
    }

    private var mediaPlayer: MediaPlayer? = null

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _playingFilePath = MutableStateFlow<String?>(null)
    val playingFilePath: StateFlow<String?> = _playingFilePath.asStateFlow()

    private var updatesJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    fun play(filePath: String) {
        // If playing the same file, resume if paused, otherwise do nothing
        if (_playingFilePath.value == filePath) {
            if (_state.value == State.PAUSED) {
                resume()
                return
            } else if (_state.value == State.PLAYING) {
                return
            }
        }

        // Stop current playing
        stop()

        mediaPlayer = MediaPlayer().apply {
            try {
                setDataSource(filePath)
                prepare()
                setOnCompletionListener {
                    stop()
                }
                start()
                _playingFilePath.value = filePath
                _durationMs.value = duration.toLong()
                _state.value = State.PLAYING
                startUpdates()
            } catch (e: Exception) {
                Log.e("AudioPlayer", "Failed to start playback for $filePath", e)
                stop()
            }
        }
    }

    fun pause() {
        if (_state.value != State.PLAYING) return
        try {
            mediaPlayer?.pause()
            _state.value = State.PAUSED
        } catch (e: Exception) {
            Log.e("AudioPlayer", "Failed to pause playback", e)
        }
    }

    fun resume() {
        if (_state.value != State.PAUSED) return
        try {
            mediaPlayer?.start()
            _state.value = State.PLAYING
        } catch (e: Exception) {
            Log.e("AudioPlayer", "Failed to resume playback", e)
        }
    }

    fun stop() {
        updatesJob?.cancel()
        updatesJob = null

        try {
            mediaPlayer?.apply {
                if (isPlaying) {
                    stop()
                }
                release()
            }
        } catch (e: Exception) {
            Log.e("AudioPlayer", "Failed to stop/release media player", e)
        } finally {
            mediaPlayer = null
            _state.value = State.IDLE
            _playingFilePath.value = null
            _currentPositionMs.value = 0L
            _durationMs.value = 0L
        }
    }

    fun seekTo(positionMs: Long) {
        try {
            mediaPlayer?.seekTo(positionMs.toInt())
            _currentPositionMs.value = positionMs
        } catch (e: Exception) {
            Log.e("AudioPlayer", "Failed to seek playback", e)
        }
    }

    private fun startUpdates() {
        updatesJob?.cancel()
        updatesJob = scope.launch {
            while (true) {
                delay(100)
                if (_state.value == State.PLAYING) {
                    try {
                        mediaPlayer?.let {
                            _currentPositionMs.value = it.currentPosition.toLong()
                        }
                    } catch (e: Exception) {
                        // ignore if media player state is invalid
                    }
                }
            }
        }
    }
}
