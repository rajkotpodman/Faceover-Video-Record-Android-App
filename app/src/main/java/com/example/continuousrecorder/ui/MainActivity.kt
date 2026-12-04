package com.example.continuousrecorder.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.continuousrecorder.R
import com.example.continuousrecorder.databinding.ActivityMainBinding
import com.example.continuousrecorder.service.RecordingService
import com.example.continuousrecorder.service.RecordingService.RecordingUiState
import com.example.continuousrecorder.util.PermissionHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Main camera screen hosting [androidx.camera.view.PreviewView] and coordinating with
 * [RecordingService] for continuous background/screen-off recording.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private var recordingService: RecordingService? = null
    private var isBound = false
    private var uiStateJob: Job? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? RecordingService.LocalBinder ?: return
            val boundService = binder.getService()
            recordingService = boundService
            isBound = true

            // Attach PreviewView surface while MainActivity is in the foreground
            boundService.attachPreviewSurfaceProvider(binding.previewView.surfaceProvider)
            observeServiceState(boundService)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            uiStateJob?.cancel()
            uiStateJob = null
            recordingService = null
            isBound = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (PermissionHelper.hasAllPermissions(this)) {
            onAllPermissionsGranted()
        } else {
            showPermissionsRequiredState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.grantPermissionsButton.setOnClickListener {
            requestMissingPermissions()
        }

        binding.stopRecordingButton.setOnClickListener {
            stopRecordingFromUi()
        }

        binding.restartRecordingButton.setOnClickListener {
            startAndBindRecordingService()
        }

        if (PermissionHelper.hasAllPermissions(this)) {
            onAllPermissionsGranted()
        } else {
            requestMissingPermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        if (PermissionHelper.hasAllPermissions(this)) {
            bindToRecordingService()
            recordingService?.attachPreviewSurfaceProvider(binding.previewView.surfaceProvider)
        }
    }

    override fun onStop() {
        // Detach Preview surface so VideoCapture continues uninterrupted in RecordingService
        recordingService?.attachPreviewSurfaceProvider(null)
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        uiStateJob?.cancel()
        uiStateJob = null
        super.onStop()
    }

    private fun requestMissingPermissions() {
        val missing = PermissionHelper.missingPermissions(this)
        if (missing.isEmpty()) {
            onAllPermissionsGranted()
        } else {
            permissionLauncher.launch(missing)
        }
    }

    private fun showPermissionsRequiredState() {
        binding.statusText.text = getString(R.string.status_permissions_required)
        binding.segmentTimerText.text = getString(R.string.segment_timer_default)
        binding.grantPermissionsButton.visibility = View.VISIBLE
        binding.stopRecordingButton.visibility = View.GONE
        binding.restartRecordingButton.visibility = View.GONE
    }

    private fun onAllPermissionsGranted() {
        binding.grantPermissionsButton.visibility = View.GONE
        startAndBindRecordingService()
    }

    private fun startAndBindRecordingService() {
        val startIntent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START_RECORDING
        }
        ContextCompat.startForegroundService(this, startIntent)
        bindToRecordingService()
    }

    private fun bindToRecordingService() {
        if (isBound) return
        val bindIntent = Intent(this, RecordingService::class.java)
        bindService(bindIntent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun stopRecordingFromUi() {
        val service = recordingService
        if (service != null) {
            service.stopRecordingAndService()
        } else {
            val stopIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_STOP_RECORDING
            }
            startService(stopIntent)
        }
    }

    private fun observeServiceState(service: RecordingService) {
        uiStateJob?.cancel()
        uiStateJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                service.uiState.collect { state ->
                    renderUiState(state)
                }
            }
        }
    }

    private fun renderUiState(state: RecordingUiState) {
        when (state) {
            RecordingUiState.Idle,
            RecordingUiState.Initializing -> {
                binding.statusText.text = getString(R.string.status_initializing_camera)
                binding.segmentTimerText.text = getString(R.string.segment_timer_default)
                binding.stopRecordingButton.visibility = View.VISIBLE
                binding.restartRecordingButton.visibility = View.GONE
            }

            is RecordingUiState.Recording -> {
                binding.statusText.text = getString(R.string.status_recording_active, state.partNumber)
                binding.segmentTimerText.text = getString(
                    R.string.segment_timer_format,
                    formatDuration(state.elapsedSeconds)
                )
                binding.stopRecordingButton.visibility = View.VISIBLE
                binding.restartRecordingButton.visibility = View.GONE
            }

            RecordingUiState.Stopped -> {
                binding.statusText.text = getString(R.string.status_recording_stopped)
                binding.segmentTimerText.text = getString(R.string.segment_timer_default)
                binding.stopRecordingButton.visibility = View.GONE
                binding.restartRecordingButton.visibility = View.VISIBLE
            }

            is RecordingUiState.Error -> {
                binding.statusText.text = getString(R.string.status_recording_error, state.message)
                binding.stopRecordingButton.visibility = View.GONE
                binding.restartRecordingButton.visibility = View.VISIBLE
            }
        }
    }

    private fun formatDuration(totalSeconds: Long): String {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
