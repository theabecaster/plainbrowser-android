package com.plainbrowser.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import com.plainbrowser.core.browsercore.TestIsolation

/**
 * What UI tests need of Android and the browser cannot show yet: a question about a permission, until docs/plan/02's 7.18, and a dialog, until docs/plan/03's
 * P3-15. The shell alone may start it.
 */
class PermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        TestLaunch.begin(this, restored = savedInstanceState != null)
        super.onCreate(savedInstanceState)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(button(R.id.permissionAsk) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) })
            addView(button(R.id.permissionDialog) { AlertDialog.Builder(context).setView(button(R.id.permissionDialogNote) { TestIsolation.note("overlay") }).show() })
        })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) =
        Probes.set("permissionAnswer", if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) "granted" else "refused")

    private fun button(id: Int, act: () -> Unit): View = Button(this).apply {
        this.id = id
        setOnClickListener { act() }
    }
}
