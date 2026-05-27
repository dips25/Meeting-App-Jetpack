package com.example.ui.viewmodel

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioPlayerManager
import com.example.audio.AudioRecorderManager
import com.example.data.local.MeetingDatabase
import com.example.data.model.Meeting
import com.example.data.repository.MeetingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MeetingViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: MeetingRepository
    private val recorderManager = AudioRecorderManager(application)
    private val playerManager = AudioPlayerManager()

    // Database fields
    val allMeetings: StateFlow<List<Meeting>>

    // Recorder fields
    val recorderState = recorderManager.state
    val recorderDurationMs = recorderManager.durationMs
    val recorderAmplitude = recorderManager.amplitude
    val recorderAmplitudesList = recorderManager.amplitudesList

    // Player fields
    val playerState = playerManager.state
    val playerPositionMs = playerManager.currentPositionMs
    val playerDurationMs = playerManager.durationMs
    val playerPlayingFilePath = playerManager.playingFilePath

    // UI Search & Filter States
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    // Filtered meetings list
    private val _filteredMeetings = MutableStateFlow<List<Meeting>>(emptyList())
    val filteredMeetings: StateFlow<List<Meeting>> = _filteredMeetings.asStateFlow()

    // Save Recording Dialog state
    private val _showSaveDialog = MutableStateFlow(false)
    val showSaveDialog: StateFlow<Boolean> = _showSaveDialog.asStateFlow()

    private val _tempRecordingResult = MutableStateFlow<AudioRecorderManager.RecordingResult?>(null)
    val tempRecordingResult: StateFlow<AudioRecorderManager.RecordingResult?> = _tempRecordingResult.asStateFlow()

    // Edit Notes Dialog state
    private val _editingMeeting = MutableStateFlow<Meeting?>(null)
    val editingMeeting: StateFlow<Meeting?> = _editingMeeting.asStateFlow()

    init {
        val database = MeetingDatabase.getDatabase(application)
        repository = MeetingRepository(database.meetingDao)

        allMeetings = repository.allMeetings.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        // Combine all meetings list with search queries and filter categories
        viewModelScope.launch {
            combine(allMeetings, _searchQuery, _selectedCategory) { meetings, query, category ->
                meetings.filter { meeting ->
                    val matchesQuery = meeting.title.contains(query, ignoreCase = true) ||
                            meeting.note.contains(query, ignoreCase = true) ||
                            meeting.category.contains(query, ignoreCase = true)
                    val matchesCategory = category == "All" || meeting.category.equals(category, ignoreCase = true)
                    matchesQuery && matchesCategory
                }
            }.collect {
                _filteredMeetings.value = it
            }
        }
    }

    // Recorder Actions
    fun startRecording() {
        if (recorderState.value != AudioRecorderManager.State.IDLE) return
        val timestamp = System.currentTimeMillis()
        val formattedDate = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date(timestamp))
        val fileName = "Meeting_Record_$formattedDate"
        
        // Stop playing before recording
        stopPlaying()
        
        recorderManager.startRecording(fileName)
    }

    fun pauseRecording() {
        recorderManager.pauseRecording()
    }

    fun resumeRecording() {
        recorderManager.resumeRecording()
    }

    fun stopRecording() {
        val result = recorderManager.stopRecording()
        if (result != null) {
            _tempRecordingResult.value = result
            _showSaveDialog.value = true
        }
    }

    fun saveMeeting(title: String, category: String, note: String) {
        val result = _tempRecordingResult.value ?: return
        viewModelScope.launch {
            val meeting = Meeting(
                title = title.ifEmpty { "Meeting Recording" },
                filePath = result.filePath,
                timestamp = System.currentTimeMillis() - result.durationMs,
                duration = result.durationMs,
                note = note,
                category = category
            )
            repository.insertMeeting(meeting)
            closeSaveDialog()
        }
    }

    fun discardTempRecording() {
        val result = _tempRecordingResult.value ?: return
        try {
            val file = File(result.filePath)
            if (file.exists()) {
                file.delete()
            }
        } catch (e: Exception) {
            Log.e("MeetingViewModel", "Failed to delete temporary recording file", e)
        }
        closeSaveDialog()
    }

    private fun closeSaveDialog() {
        _showSaveDialog.value = false
        _tempRecordingResult.value = null
    }

    // Player Actions
    fun playMeeting(meeting: Meeting) {
        playerManager.play(meeting.filePath)
    }

    fun pausePlaying() {
        playerManager.pause()
    }

    fun resumePlaying() {
        playerManager.resume()
    }

    fun stopPlaying() {
        playerManager.stop()
    }

    fun seekPlayer(positionMs: Long) {
        playerManager.seekTo(positionMs)
    }

    // Database operations
    fun updateMeetingNotes(meeting: Meeting, updatedNotes: String) {
        viewModelScope.launch {
            repository.updateMeeting(meeting.copy(note = updatedNotes))
        }
    }

    fun updateMeetingDetails(meeting: Meeting, updatedTitle: String, updatedCategory: String, updatedNotes: String) {
        viewModelScope.launch {
            repository.updateMeeting(
                meeting.copy(
                    title = updatedTitle,
                    category = updatedCategory,
                    note = updatedNotes
                )
            )
        }
    }

    fun deleteMeeting(meeting: Meeting) {
        viewModelScope.launch {
            // If the player is currently playing this file, stop it first!
            if (playerPlayingFilePath.value == meeting.filePath) {
                stopPlaying()
            }
            // Delete file from disk
            try {
                val file = File(meeting.filePath)
                if (file.exists()) {
                    file.delete()
                }
            } catch (e: Exception) {
                Log.e("MeetingViewModel", "Failed to delete audio file: ${meeting.filePath}", e)
            }
            // Delete entity from database
            repository.deleteMeeting(meeting)
        }
    }

    // Search and Filter setters
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSelectedCategory(category: String) {
        _selectedCategory.value = category
    }

    fun startEditingMeeting(meeting: Meeting) {
        _editingMeeting.value = meeting
    }

    fun stopEditingMeeting() {
        _editingMeeting.value = null
    }

    override fun onCleared() {
        super.onCleared()
        recorderManager.stopRecording()
        playerManager.stop()
    }
}
