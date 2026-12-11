package com.bellatrixos.linux

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Asks for the system's screen-recording prompt for guest screen sharing
 * (Altair's Go Live full-screen source). With a yes it starts
 * [ScreenShareService] and closes; with a no it leaves `denied` in the
 * guest's status file so the guest can show why nothing is coming.
 */
class ScreenPermissionActivity : ComponentActivity() {
    private val projection =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, ScreenShareService::class.java)
                        .putExtra(ScreenShareService.EXTRA_CODE, result.resultCode)
                        .putExtra(ScreenShareService.EXTRA_DATA, data),
                )
            } else {
                runCatching { File(filesDir, "xdg/screen-status.txt").writeText("screen: denied\n") }
                Toast.makeText(this, "Screen sharing was not allowed", Toast.LENGTH_LONG).show()
            }
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent =
            if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
        projection.launch(intent)
    }
}
