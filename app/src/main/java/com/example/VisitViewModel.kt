package com.example

import android.annotation.SuppressLint
import android.app.Application
import android.location.Geocoder
import android.os.Build
import android.util.Patterns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class VisitFormState(
    val officerName: String = "",
    val epfNumber: String = "",
    val visitDate: Date = Calendar.getInstance().time,
    val visitType: String = Config.VISIT_TYPES.firstOrNull() ?: "Other",
    val clientName: String = "",
    val reference: String = "",
    val clientContact: String = "",
    
    // Location states
    val latitude: Double? = null,
    val longitude: Double? = null,
    val readableAddress: String? = null,
    val isFetchingLocation: Boolean = false,
    val locationError: String? = null,
    val hasLocationPermission: Boolean = false,
    
    // Status
    val isSubmitted: Boolean = false
) {
    // Determine if form is completely valid to enable submit button
    val isValid: Boolean
        get() = officerName.isNotBlank() &&
                epfNumber.isNotBlank() &&
                clientName.isNotBlank() &&
                reference.isNotBlank() &&
                latitude != null &&
                longitude != null &&
                (clientContact.isBlank() || isContactValid)

    // Optional phone validation: should contain at least 7 digits if provided
    val isContactValid: Boolean
        get() = clientContact.isBlank() || Patterns.PHONE.matcher(clientContact).matches()
}

class VisitViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(VisitFormState())
    val uiState: StateFlow<VisitFormState> = _uiState.asStateFlow()

    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(application)
    private var locationCancellationTokenSource: CancellationTokenSource? = null

    init {
        // Initialize with default visit type from config
        val defaultType = Config.VISIT_TYPES.firstOrNull() ?: "Other"
        _uiState.update { it.copy(visitType = defaultType) }
    }

    fun onOfficerNameChanged(name: String) {
        _uiState.update { it.copy(officerName = name) }
    }

    fun onEpfNumberChanged(epf: String) {
        // Keep numeric digits only
        val digits = epf.filter { it.isDigit() }
        _uiState.update { it.copy(epfNumber = digits) }
    }

    fun onVisitDateChanged(date: Date) {
        _uiState.update { it.copy(visitDate = date) }
    }

    fun onVisitTypeChanged(type: String) {
        _uiState.update { it.copy(visitType = type) }
    }

    fun onClientNameChanged(name: String) {
        _uiState.update { it.copy(clientName = name) }
    }

    fun onReferenceChanged(ref: String) {
        _uiState.update { it.copy(reference = ref) }
    }

    fun onClientContactChanged(contact: String) {
        _uiState.update { it.copy(clientContact = contact) }
    }

    fun onPermissionStatusChanged(granted: Boolean) {
        _uiState.update { it.copy(hasLocationPermission = granted) }
        if (granted && _uiState.value.latitude == null) {
            fetchCurrentLocation()
        }
    }

    @SuppressLint("MissingPermission")
    fun fetchCurrentLocation() {
        if (!_uiState.value.hasLocationPermission) {
            _uiState.update { 
                it.copy(
                    locationError = "Location permission is not granted. Please allow permissions.",
                    isFetchingLocation = false
                ) 
            }
            return
        }

        _uiState.update { 
            it.copy(
                isFetchingLocation = true,
                locationError = null,
                readableAddress = "Detecting current coordinates..."
            ) 
        }

        // Cancel previous request if any
        locationCancellationTokenSource?.cancel()
        locationCancellationTokenSource = CancellationTokenSource()

        val token = locationCancellationTokenSource!!.token

        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, token)
            .addOnSuccessListener { location ->
                if (location != null) {
                    processLocationResult(location.latitude, location.longitude)
                } else {
                    // Try last known location as a fallback
                    fusedLocationClient.lastLocation
                        .addOnSuccessListener { fallback ->
                            if (fallback != null) {
                                processLocationResult(fallback.latitude, fallback.longitude)
                            } else {
                                _uiState.update { 
                                    it.copy(
                                        locationError = "Could not retrieve GPS coordinates. Ensure GPS is enabled.",
                                        readableAddress = null,
                                        isFetchingLocation = false
                                    ) 
                                }
                            }
                        }
                        .addOnFailureListener { e ->
                            _uiState.update { 
                                it.copy(
                                    locationError = "Location retrieval failed: ${e.localizedMessage}",
                                    readableAddress = null,
                                    isFetchingLocation = false
                                ) 
                            }
                        }
                }
            }
            .addOnFailureListener { e ->
                _uiState.update { 
                    it.copy(
                        locationError = "Location lookup error: ${e.localizedMessage}",
                        readableAddress = null,
                        isFetchingLocation = false
                    ) 
                }
            }
    }

    private fun processLocationResult(lat: Double, lng: Double) {
        _uiState.update { 
            it.copy(
                latitude = lat,
                longitude = lng,
                readableAddress = "Coordinates captured. Resolving address..."
            ) 
        }
        
        // Reverse-geocode in helper coroutine
        viewModelScope.launch {
            val address = reverseGeocodeLatLng(lat, lng)
            _uiState.update { 
                it.copy(
                    readableAddress = address ?: "Coordinates captured. Address offline / unavailable.",
                    isFetchingLocation = false,
                    locationError = null
                ) 
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun reverseGeocodeLatLng(lat: Double, lng: Double): String? {
        return withContext(Dispatchers.IO) {
            try {
                val geocoder = Geocoder(getApplication(), Locale.getDefault())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // Modern non-blocking API although geocoder can still block internally
                    var resultStr: String? = null
                    val latch = java.util.concurrent.CountDownLatch(1)
                    geocoder.getFromLocation(lat, lng, 1) { addresses ->
                        if (!addresses.isNullOrEmpty()) {
                            val addr = addresses[0]
                            val lines = mutableListOf<String>()
                            for (i in 0..addr.maxAddressLineIndex) {
                                lines.add(addr.getAddressLine(i))
                            }
                            resultStr = lines.joinToString(", ")
                        }
                        latch.countDown()
                    }
                    latch.await(3000, java.util.concurrent.TimeUnit.MILLISECONDS)
                    resultStr
                } else {
                    val addresses = geocoder.getFromLocation(lat, lng, 1)
                    if (!addresses.isNullOrEmpty()) {
                        val addr = addresses[0]
                        val lines = mutableListOf<String>()
                        for (i in 0..addr.maxAddressLineIndex) {
                            lines.add(addr.getAddressLine(i))
                        }
                        lines.joinToString(", ")
                    } else null
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }
    }

    fun submitLog() {
        if (_uiState.value.isValid) {
            _uiState.update { it.copy(isSubmitted = true) }
        }
    }

    fun resetSubmissionStatus() {
        _uiState.update { it.copy(isSubmitted = false) }
    }

    fun resetForm() {
        val defaultType = Config.VISIT_TYPES.firstOrNull() ?: "Other"
        _uiState.update {
            VisitFormState(
                visitType = defaultType,
                hasLocationPermission = it.hasLocationPermission // persist permission status
            )
        }
        fetchCurrentLocation()
    }

    override fun onCleared() {
        super.onCleared()
        locationCancellationTokenSource?.cancel()
    }

    // Helper functions to generate email body & subjects
    fun getEmailSubject(): String {
        val state = _uiState.value
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val formattedDate = dateFormat.format(state.visitDate)
        return "Field Visit Log – ${state.officerName} – $formattedDate"
    }

    fun getEmailBody(): String {
        val state = _uiState.value
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val systemTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        
        val formattedDate = dateFormat.format(state.visitDate)
        val timestamp = systemTimeFormat.format(Date())

        return buildString {
            appendLine("==========================================")
            appendLine("           FIELD VISIT SUMMARY            ")
            appendLine("==========================================")
            appendLine()
            appendLine("Officer Profile:")
            appendLine("  - Officer Name : ${state.officerName}")
            appendLine("  - EPF Number   : ${state.epfNumber}")
            appendLine()
            appendLine("Visit Specifications:")
            appendLine("  - Visit Date   : $formattedDate")
            appendLine("  - Visit Type   : ${state.visitType}")
            appendLine("  - Client Name  : ${state.clientName}")
            appendLine("  - Reference    : ${state.reference}")
            if (state.clientContact.isNotBlank()) {
                appendLine("  - Client Phone : ${state.clientContact}")
            } else {
                appendLine("  - Client Phone : Not Provided")
            }
            appendLine()
            appendLine("Geographic Footprint:")
            appendLine("  - Latitude     : ${state.latitude}")
            appendLine("  - Longitude    : ${state.longitude}")
            if (state.readableAddress != null) {
                appendLine("  - Address      : ${state.readableAddress}")
            }
            appendLine()
            appendLine("Metadata:")
            appendLine("  - Submit Time  : $timestamp (Device Time)")
            appendLine()
            appendLine("==========================================")
            appendLine("Generated by Field Visit Log Mobile Client")
            appendLine("==========================================")
        }
    }
}
