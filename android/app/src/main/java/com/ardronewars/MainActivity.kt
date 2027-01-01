package com.ardronewars

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ardronewars.audio.Haptics
import com.ardronewars.audio.SoundEngine
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.ui.ArDroneWarsTheme
import com.ardronewars.ui.GameScreen

class MainActivity : ComponentActivity() {

    private lateinit var orientationTracker: OrientationTracker
    private lateinit var soundEngine: SoundEngine
    private lateinit var haptics: Haptics

    private var hasCameraPermission by mutableStateOf(false)
    private var permanentlyDenied by mutableStateOf(false)
    private var requestedOnce = false

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            permanentlyDenied = requestedOnce &&
                !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)
        } else {
            permanentlyDenied = false
            orientationTracker.start()
            soundEngine.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Immersive landscape fullscreen & keep screen awake.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        orientationTracker = OrientationTracker(this)
        soundEngine = SoundEngine()
        haptics = Haptics(this)
        val supportsGlEs3 = checkOpenGlEs3Support()

        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCameraPermission) {
            launchCameraPermissionPrompt()
        }

        setContent {
            ArDroneWarsTheme {
                GameScreen(
                    hasCameraPermission = hasCameraPermission,
                    permanentlyDenied = permanentlyDenied,
                    supportsGlEs3 = supportsGlEs3,
                    orientationTracker = orientationTracker,
                    soundEngine = soundEngine,
                    haptics = haptics,
                    onRetryPermission = { launchCameraPermissionPrompt() },
                    onOpenSettings = { openAppSettings() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        val grantedNow = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        hasCameraPermission = grantedNow
        if (grantedNow) {
            permanentlyDenied = false
            orientationTracker.start()
            soundEngine.start()
        }
    }

    override fun onPause() {
        soundEngine.pause()
        orientationTracker.stop()
        super.onPause()
    }

    override fun onDestroy() {
        soundEngine.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun launchCameraPermissionPrompt() {
        requestedOnce = true
        requestCameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun checkOpenGlEs3Support(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.deviceConfigurationInfo.reqGlEsVersion >= 0x00030000
    }
}
