package ru.involta.keyboard.settings

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import rkr.simplekeyboard.inputmethod.R

/**
 * Transparent trampoline: an InputMethodService cannot show the RECORD_AUDIO dialog itself.
 * Shows a short disclosure, asks, and finishes; the user taps «Диктовать» again.
 */
class MicPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            finish()
            return
        }
        if (savedInstanceState != null) return
        AlertDialog.Builder(this)
            .setMessage(R.string.ik_mic_rationale)
            .setPositiveButton(android.R.string.ok) { _, _ -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQ) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, R.string.ik_mic_granted, Toast.LENGTH_LONG).show()
            finish()
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            AlertDialog.Builder(this)
                .setMessage(R.string.ik_mic_denied)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    finish()
                }
                .setOnCancelListener { finish() }
                .show()
        } else {
            finish()
        }
    }

    companion object {
        private const val REQ = 1

        fun launch(context: Context) {
            context.startActivity(
                Intent(context, MicPermissionActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
