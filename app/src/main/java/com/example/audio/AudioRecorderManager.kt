package com.example.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

class AudioRecorderManager(private val context: Context) {

    enum class State {
        IDLE, RECORDING, PAUSED
    }

    private var mediaRecorder: MediaRecorder? = null
    private var currentFile: File? = null

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _amplitudesList = MutableStateFlow<List<Float>>(emptyList())
    val amplitudesList: StateFlow<List<Float>> = _amplitudesList.asStateFlow()

    private var startTime = 0L
    private var totalPausedTime = 0L
    private var pauseStartTime = 0L

    private var trackerJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    fun startRecording(fileName: String): String? {
        if (_state.value != State.IDLE) return null

        val file = File(context.filesDir, "${fileName}.m4a")
        currentFile = file

        mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }.apply {
            try {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(128000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            } catch (e: Exception) {
                Log.e("AudioRecorder", "Recording initiation failed", e)
                return null
            }
        }

        startTime = System.currentTimeMillis()
        totalPausedTime = 0L
        _state.value = State.RECORDING
        _durationMs.value = 0L
        _amplitudesList.value = emptyList()

        startTracking()
        return file.absolutePath
    }

    fun pauseRecording() {
        if (_state.value != State.RECORDING) return
        try {
            mediaRecorder?.pause()
            pauseStartTime = System.currentTimeMillis()
            _state.value = State.PAUSED
            _amplitude.value = 0f
        } catch (e: Exception) {
            Log.e("AudioRecorder", "Failed to pause recording", e)
        }
    }

    fun resumeRecording() {
        if (_state.value != State.PAUSED) return
        try {
            mediaRecorder?.resume()
            totalPausedTime += System.currentTimeMillis() - pauseStartTime
            _state.value = State.RECORDING
        } catch (e: Exception) {
            Log.e("AudioRecorder", "Failed to resume recording", e)
        }
    }

    fun stopRecording(): RecordingResult? {
        if (_state.value == State.IDLE) return null

        trackerJob?.cancel()
        trackerJob = null

        val file = currentFile
        val recordedDuration = _durationMs.value

        try {
            mediaRecorder?.apply {
                stop()
                release()
            }
        } catch (e: Exception) {
            Log.e("AudioRecorder", "Failed to stop mediarecorder", e)
        } finally {
            mediaRecorder = null
            currentFile = null
            _state.value = State.IDLE
            _amplitude.value = 0f
        }

        return if (file != null && file.exists()) {
            RecordingResult(file.absolutePath, recordedDuration)
        } else {
            null
        }
    }

    private fun startTracking() {
        trackerJob?.cancel()
        trackerJob = scope.launch {
            while (true) {
                delay(100)
                if (_state.value == State.RECORDING) {
                    val now = System.currentTimeMillis()
                    _durationMs.value = now - startTime - totalPausedTime

                    val amp = try {
                        mediaRecorder?.maxAmplitude ?: 0
                    } catch (e: Exception) {
                        0
                    }
                    val normalized = (amp / 32768f).coerceIn(0f, 1f)
                    _amplitude.value = normalized

                    val currentList = _amplitudesList.value.toMutableList()
                    currentList.add(normalized)
                    if (currentList.size > 50) {
                        currentList.removeAt(0)
                    }
                    _amplitudesList.value = currentList
                }
            }
        }
    }

    data class RecordingResult(val filePath: String, val durationMs: Long)
}
