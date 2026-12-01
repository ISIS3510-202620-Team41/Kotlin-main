package com.group41.kotlinapp.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.group41.kotlinapp.analytics.Analytics
import com.group41.kotlinapp.model.FriendAvailabilityItem
import com.group41.kotlinapp.model.ScheduleConcurrencyEngine
import com.group41.kotlinapp.model.ScheduleMatrixResult
import com.group41.kotlinapp.model.SharedGap
import com.group41.kotlinapp.model.TimeInterval
import com.group41.kotlinapp.network.ApiClient
import com.group41.kotlinapp.network.FreeSlotDto
import com.group41.kotlinapp.network.FriendRequestDto
import com.group41.kotlinapp.network.UserDto
import com.group41.kotlinapp.network.userMessage
import com.group41.kotlinapp.repository.ApiFriendScheduleRepository
import com.group41.kotlinapp.repository.FriendScheduleRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun currentTodayString(): String {
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
}

data class FriendScheduleUiState(
    val selectedDate: String = currentTodayString(),
    val isLoading: Boolean = false,
    val isOffline: Boolean = false,
    val isFromLocalCache: Boolean = false,
    val lastSyncedMillis: Long = 0L,
    val friends: List<FriendAvailabilityItem> = emptyList(),
    val matrixResult: ScheduleMatrixResult? = null,
    val errorMessage: String? = null,
    val filterMinMinutes: Int = 0,
    val pendingRequests: List<FriendRequestDto> = emptyList(),
    val friendActionMessage: String? = null,
    val friendActionBusy: Boolean = false
)

class FriendScheduleViewModel internal constructor(
    application: Application,
    private val repository: FriendScheduleRepository,
    private val onlineProvider: () -> Boolean,
    private val currentUserIdProvider: () -> String?
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = ApiFriendScheduleRepository(application),
        onlineProvider = { runCatching { ApiClient.isOnline() }.getOrDefault(false) },
        currentUserIdProvider = { runCatching { ApiClient.tokens.userId }.getOrNull() }
    )

    private val _uiState = MutableStateFlow(
        FriendScheduleUiState(filterMinMinutes = repository.getPreferredMinMinutes())
    )
    val uiState: StateFlow<FriendScheduleUiState> = _uiState.asStateFlow()

    private var hasTrackedMatrixView = false
    private var lastObservedOnline: Boolean? = null

    private var myUser: UserDto = UserDto(
        id = currentUserIdProvider() ?: "current-user",
        email = "",
        name = "Yo",
        bio = null,
        avatarUrl = null
    )
    private var mySlots: List<FreeSlotDto> = emptyList()

    init {
        loadData(_uiState.value.selectedDate)
        loadPendingRequests()
    }

    fun onConnectivityChanged(online: Boolean) {
        val previous = lastObservedOnline
        lastObservedOnline = online
        _uiState.update { it.copy(isOffline = !online) }
        if (previous == false && online) {
            loadData(_uiState.value.selectedDate)
            loadPendingRequests()
        }
    }

    fun setDate(date: String) {
        if (_uiState.value.selectedDate != date) {
            _uiState.update { it.copy(selectedDate = date) }
            loadData(date)
        }
    }

    fun setMinDurationFilter(minMinutes: Int) {
        repository.savePreferredMinMinutes(minMinutes)
        _uiState.update { it.copy(filterMinMinutes = minMinutes) }
    }

    fun toggleFriendSelection(userId: String) {
        _uiState.update { state ->
            val updated = state.friends.map { item ->
                if (item.user.id == userId) {
                    item.copy(isSelected = !item.isSelected)
                } else {
                    item
                }
            }
            state.copy(friends = updated)
        }
        recalculateMatrix()
    }

    fun selectAllFriends(selectAll: Boolean) {
        _uiState.update { state ->
            val updated = state.friends.map { it.copy(isSelected = selectAll) }
            state.copy(friends = updated)
        }
        recalculateMatrix()
    }

    /**
     * Carga la matriz del día en `viewModelScope` (ligado al ciclo de vida del ViewModel).
     * Delego red, caché LRU y disco (`filesDir`) a `Dispatchers.IO` dentro de `repository.loadDayMatrix`,
     * y luego `recalculateMatrix` ejecuta el algoritmo de intersección $N$-way en `Dispatchers.Default`.
     */
    fun loadData(date: String) {
        val online = runCatching { onlineProvider() }.getOrDefault(false)
        val userKey = currentUserIdProvider()?.takeIf { it.isNotBlank() } ?: "default"
        _uiState.update { it.copy(isLoading = true, isOffline = !online, errorMessage = null) }

        viewModelScope.launch {
            try {
                val result = repository.loadDayMatrix(userKey, date, online)
                mySlots = result.mySlots

                val previousSelection = _uiState.value.friends.associate { it.user.id to it.isSelected }
                val friendItems = result.friendSchedules.map { dto ->
                    val parsedIntervals = dto.free.map { slot ->
                        TimeInterval(
                            startMinutes = TimeInterval.parseIsoToMinutes(slot.start),
                            endMinutes = TimeInterval.parseIsoToMinutes(slot.end)
                        )
                    }.filter { it.endMinutes > it.startMinutes }

                    FriendAvailabilityItem(
                        user = dto.friend,
                        isCurrentUser = false,
                        freeIntervals = parsedIntervals,
                        isSelected = previousSelection[dto.friend.id] ?: true
                    )
                }

                if (!hasTrackedMatrixView) {
                    hasTrackedMatrixView = true
                    runCatching {
                        Analytics.track(
                            "friend_availability_used",
                            mapOf("action" to "matrix_viewed")
                        )
                    }
                }

                val noLocalDataForDate = !online && friendItems.isEmpty() && mySlots.isEmpty()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isOffline = !online,
                        isFromLocalCache = result.fromLocalCache,
                        lastSyncedMillis = result.cachedAtMillis,
                        friends = friendItems,
                        errorMessage = if (noLocalDataForDate) {
                            "No hay horarios guardados localmente para esta fecha sin conexión."
                        } else {
                            null
                        }
                    )
                }
                recalculateMatrix()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isOffline = !online,
                        errorMessage = if (online) e.userMessage() else "No hay datos guardados para esta fecha."
                    )
                }
                recalculateMatrix()
            }
        }
    }

    fun loadPendingRequests() {
        val online = runCatching { onlineProvider() }.getOrDefault(false)
        if (!online) return
        viewModelScope.launch {
            runCatching { repository.getPendingFriendRequests() }
                .onSuccess { list ->
                    _uiState.update { it.copy(pendingRequests = list) }
                }
        }
    }

    fun sendFriendRequest(email: String) {
        val clean = email.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(friendActionMessage = "Escribe el correo de tu amigo") }
            return
        }
        val online = runCatching { onlineProvider() }.getOrDefault(false)
        if (!online) {
            _uiState.update {
                it.copy(friendActionMessage = "Sin conexión: conéctate a internet para enviar solicitudes de amistad")
            }
            return
        }
        _uiState.update { it.copy(friendActionBusy = true, friendActionMessage = null) }
        viewModelScope.launch {
            try {
                repository.sendFriendRequest(clean)
                _uiState.update {
                    it.copy(
                        friendActionBusy = false,
                        friendActionMessage = "Solicitud enviada a $clean"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(friendActionBusy = false, friendActionMessage = e.userMessage())
                }
            }
        }
    }

    fun respondFriendRequest(requestId: String, accept: Boolean) {
        val online = runCatching { onlineProvider() }.getOrDefault(false)
        if (!online) {
            _uiState.update {
                it.copy(friendActionMessage = "Sin conexión: conéctate para responder solicitudes")
            }
            return
        }
        _uiState.update { it.copy(friendActionBusy = true, friendActionMessage = null) }
        viewModelScope.launch {
            try {
                repository.respondFriendRequest(requestId, accept)
                _uiState.update { state ->
                    state.copy(
                        friendActionBusy = false,
                        pendingRequests = state.pendingRequests.filterNot { it.id == requestId },
                        friendActionMessage = if (accept) "Solicitud aceptada" else "Solicitud rechazada"
                    )
                }
                if (accept) {
                    loadData(_uiState.value.selectedDate)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(friendActionBusy = false, friendActionMessage = e.userMessage())
                }
            }
        }
    }

    fun clearFriendActionMessage() {
        _uiState.update { it.copy(friendActionMessage = null) }
    }

    private fun recalculateMatrix() {
        viewModelScope.launch {
            val currentFriends = _uiState.value.friends
            val result = ScheduleConcurrencyEngine.computeMatrix(
                myUser = myUser,
                mySlots = mySlots,
                friendItems = currentFriends
            )
            _uiState.update { it.copy(matrixResult = result) }
        }
    }

    fun onPlanFromGapClicked(gap: SharedGap) {
        // Emisión de evento para BQ-13 (Analytics Engine)
        runCatching {
            Analytics.track(
                "friend_availability_used",
                mapOf(
                    "action" to "create_plan",
                    "participants" to gap.totalParticipants,
                    "duration" to gap.durationMinutes
                )
            )
        }
    }

    companion object {
        fun currentDateFormatted(): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        }
    }
}
