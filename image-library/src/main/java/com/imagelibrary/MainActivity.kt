package com.imagelibrary

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.common.ui.screen.PermissionScreen
import com.common.util.PermissionUtils
import com.imagelibrary.ui.screen.ImageListScreen
import com.imagelibrary.ui.theme.ImageLibraryTheme
import com.imagelibrary.ui.viewmodel.ImageListViewModel

import com.common.data.usb.UsbStorage
import com.common.ui.components.UsbStatusHost

class MainActivity : ComponentActivity() {

    private var permissionGranted = mutableStateOf(false)
    private lateinit var vm: ImageListViewModel

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        permissionGranted.value = isGranted
        if (isGranted) {
            vm.loadData()
            PermissionUtils.requestManageStorageIfNeeded(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[ImageListViewModel::class.java]
        permissionGranted.value = hasImagePermission()
        enableEdgeToEdge()
        setContent {
            ImageLibraryTheme(
                darkTheme = true,
                lockFontScale = true
            ) {
                val hasPermission by permissionGranted
                if (hasPermission) {
                    ImageListScreen(viewModel = vm)
                    UsbStatusHost()
                } else {
                    PermissionScreen(
                        iconRes = R.drawable.ic_launcher_foreground,
                        mediaLabel = "images",
                        onRequestPermission = { requestImagePermission() }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val hadPermission = permissionGranted.value
        permissionGranted.value = hasImagePermission()
        if (!hadPermission && permissionGranted.value) {
            vm.loadData()
        }
        UsbStorage.refresh(this)
    }

    override fun onStop() {
        super.onStop()
        if (::vm.isInitialized) vm.onAppBackground()
    }

    private fun hasImagePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestImagePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissionLauncher.launch(permission)
    }
}
