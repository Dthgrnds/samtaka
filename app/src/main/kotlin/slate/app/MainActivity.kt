package slate.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.*

class MainActivity : ComponentActivity() {
    private val slate: Slate by viewModels()
    private val permissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) slate.scan() else slate.message = t("Allow Nearby devices in Android settings to connect to the recorder.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            LaunchedEffect(slate.open) {
                val bars = WindowInsetsControllerCompat(window, window.decorView)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (slate.open) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
                window.attributes = window.attributes.apply { screenBrightness = if (slate.open) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            }
            val still = slate.open && slate.frozen != null
            LaunchedEffect(still) { requestedOrientation = if (still) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            SlateApp(slate, onScan = {
                if (permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) slate.scan() else ask.launch(permissions)
            }, onShare = { startActivity(slate.shareLog()) }, onShareDrift = { startActivity(slate.shareDrift()) })
        }
    }

    override fun onStart() { super.onStart(); if (!slate.open) slate.updates.daily() }

    /** On the slate the volume keys clap, so it also works without looking. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (slate.open && (e.keyCode == KeyEvent.KEYCODE_VOLUME_UP || e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) slate.clap()
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}
