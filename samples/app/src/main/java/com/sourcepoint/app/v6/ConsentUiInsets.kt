package com.sourcepoint.app.v6

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The SDK adds the consent UI to the Activity's `android.R.id.content`. With edge-to-edge (enforced
 * from target SDK 35) that view spans the whole window and the action bar floats over it, so a
 * full-screen consent UI (the Didomi preferences) draws under the status bar, the action bar and the
 * navigation bar. The insets that reach `android.R.id.content` already include the action bar, so
 * padding it by them keeps the consent UI between the bars, whatever the host layout does itself.
 *
 * Call it once after `setContentView` from every Activity that passes the consent UI to `showView`.
 */
fun AppCompatActivity.keepConsentUiBetweenSystemBars() {
    val content = findViewById<View>(android.R.id.content)
    ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
    ViewCompat.requestApplyInsets(content)
}
