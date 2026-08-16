package net.mahnamahna.balboachimes

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.alexvasilkov.gestures.GestureController
import com.alexvasilkov.gestures.views.GestureImageView
import com.google.android.material.appbar.MaterialToolbar

class InfoActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_info)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        // Single source of truth for the version is build.gradle.kts; read it
        // back out of the installed package rather than duplicating it in a
        // string resource. Picks up the debug build's "-debug" suffix too.
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.version_text).text =
            getString(R.string.info_version, version)

        val thumbnail = findViewById<ImageView>(R.id.image_tower)
        thumbnail.setOnClickListener { showFullImage(thumbnail) }

        // License text is hidden by default; the toggle reveals/hides it.
        val licenseToggle = findViewById<TextView>(R.id.license_toggle)
        val licenseText = findViewById<TextView>(R.id.license_text)
        licenseToggle.setOnClickListener {
            val show = licenseText.visibility != View.VISIBLE
            licenseText.visibility = if (show) View.VISIBLE else View.GONE
            licenseToggle.setText(
                if (show) R.string.info_license_hide else R.string.info_license_show
            )
        }
    }

    /**
     * Lightbox-style full-screen viewer for the tower photo. Uses GestureViews'
     * ViewPositionAnimator to zoom out from the thumbnail's on-screen position
     * into a fullscreen GestureImageView (pinch-zoom, double-tap, pan, fling
     * for free) and zoom back into the thumbnail on dismiss. A confirmed
     * single tap or the back button triggers the exit animation; the dialog
     * is dismissed only when the animation settles back at the thumbnail.
     *
     * The dialog itself uses a translucent theme so we can fade in a black
     * background drawable in sync with the position animator's 0..1 progress,
     * matching the zoom in/out visually.
     */
    private fun showFullImage(thumbnail: ImageView) {
        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val container = FrameLayout(this).apply {
            background = ColorDrawable(Color.BLACK).apply { alpha = 0 }
        }
        val image = GestureImageView(this).apply {
            setImageResource(R.drawable.california_tower)
            contentDescription = getString(R.string.info_image_desc)
            controller.settings.maxZoom = 8f
        }
        container.addView(
            image,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val animator = image.positionAnimator
        animator.addPositionUpdateListener { position, isLeaving ->
            // Fade dim in/out alongside the zoom (0 = at thumbnail, 1 = fullscreen).
            container.background.alpha = (position * 255).toInt()
            // Once the exit animation has fully returned to the thumbnail's
            // position, restore the real thumbnail and tear down the dialog.
            if (isLeaving && position == 0f) {
                thumbnail.visibility = View.VISIBLE
                dialog.dismiss()
            }
        }

        image.controller.setOnGesturesListener(object : GestureController.OnGestureListener {
            override fun onDown(event: MotionEvent) {}
            override fun onUpOrCancel(event: MotionEvent) {}
            override fun onSingleTapUp(event: MotionEvent): Boolean = false
            override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                animator.exit(true)
                return true
            }
            override fun onLongPress(event: MotionEvent) {}
            override fun onDoubleTap(event: MotionEvent): Boolean = false
        })

        dialog.setContentView(container)
        // Intercept back so it triggers the same exit animation, not an
        // immediate dismiss that would skip the zoom-out.
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                animator.exit(true)
                true
            } else false
        }
        // Hide the underlying thumbnail while the lightbox is up so it
        // doesn't peek through during the animation.
        thumbnail.visibility = View.INVISIBLE
        dialog.setOnCancelListener { thumbnail.visibility = View.VISIBLE }

        dialog.show()
        // enter() needs the GestureImageView attached to a window to measure;
        // post so it runs after the dialog's first layout pass.
        image.post { animator.enter(thumbnail, true) }
    }
}
