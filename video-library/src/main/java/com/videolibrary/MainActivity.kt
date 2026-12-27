package com.videolibrary

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.common.ui.screen.PermissionScreen
import com.common.util.PermissionUtils
import com.videolibrary.ui.screen.VideoListScreen
import com.videolibrary.ui.theme.VideoLibraryTheme
import com.videolibrary.ui.viewmodel.VideoListViewModel

import com.common.data.usb.UsbStorage
import com.common.ui.components.UsbStatusHost

class MainActivity : ComponentActivity() {

    private val vm: VideoListViewModel by viewModels()
    private var permissionGranted = mutableStateOf(false)

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        permissionGranted.value = isGranted
        if (isGranted) {
            PermissionUtils.requestManageStorageIfNeeded(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionGranted.value = hasVideoPermission()
        enableEdgeToEdge()
        setContent {
            VideoLibraryTheme(
                darkTheme = true,
                lockFontScale = true
            ) {
                val hasPermission by permissionGranted
                if (hasPermission) {
                    val vm: VideoListViewModel = viewModel()
                    VideoListScreen(viewModel = vm)
                    UsbStatusHost()
                } else {
                    PermissionScreen(
                        iconRes = R.drawable.ic_launcher_foreground,
                        mediaLabel = "videos",
                        onRequestPermission = { requestVideoPermission() }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionGranted.value = hasVideoPermission()
        UsbStorage.refresh(this)
    }

    override fun onStop() {
        super.onStop()
        vm.onAppBackground()
    }

    private fun hasVideoPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestVideoPermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissionLauncher.launch(permission)
    }
}
