package net.mahnamahna.balboachimes

import android.Manifest
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.Menu
import android.view.MenuItem
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var settings: Settings
    private lateinit var enableSwitch: MaterialSwitch
    private lateinit var topSwitch: MaterialSwitch
    private lateinit var hourSwitch: MaterialSwitch
    private lateinit var halfSwitch: MaterialSwitch
    private lateinit var quarterSwitch: MaterialSwitch
    private lateinit var quietSwitch: MaterialSwitch
    private lateinit var homeSwitch: MaterialSwitch
    private lateinit var homeSsidLayout: TextInputLayout
    private lateinit var homeSsidInput: TextInputEditText
    private lateinit var quietStartLayout: TextInputLayout
    private lateinit var quietStartInput: TextInputEditText
    private lateinit var quietEndLayout: TextInputLayout
    private lateinit var quietEndInput: TextInputEditText
    private lateinit var testButton: Button
    private lateinit var nextLabel: TextView
    private lateinit var statusLabel: TextView

    private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
    private val nextChimeFormatter = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.getDefault())

    // Session-scoped tracker for the background-location permission staircase.
    // Set to true only when we navigate the user away from our activity to
    // system Settings via startActivity — the runtime-permission flow uses a
    // launcher and doesn't need this. Lets onResume tell "first time / fresh
    // upgrade" apart from "user returning after we sent them out".
    private var bgLocationStaircaseInFlight = false

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // No reaction needed: if the user denies, the in-flight notification
            // simply won't show — the chime itself still plays and the in-app
            // Stop button still works.
        }

    private val requestHomePermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.values.all { it }) {
                // Foreground perms in hand. The all-time-location step is
                // separate on API 30+ and runs in tryEnableHomeGating.
                tryEnableHomeGating()
            } else {
                revertHomeGating(R.string.home_needs_permission)
            }
        }

    private val requestBackgroundLocation =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            when {
                granted -> refresh()
                shouldShowRequestPermissionRationale(
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> {
                    // User saw the system Settings page and explicitly chose
                    // not to grant. Don't pester further.
                    revertHomeGating(R.string.bg_location_denied)
                }
                else -> {
                    // Silent denial: Android won't show the Settings page from
                    // the runtime API anymore. Redirect to the app's info
                    // screen so the user can flip the radio button manually.
                    openAppDetailsSettingsForManualGrant()
                }
            }
        }

    // Picks up master-toggle changes made by the QS tile while the activity
    // is in the foreground (the QS drawer doesn't reliably fire onResume).
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Settings.KEY_ENABLED) {
            enableSwitch.isChecked = settings.enabled
        }
    }

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.RINGER_MODE_CHANGED_ACTION) {
                updateStatusLabel()
            }
        }
    }

    /**
     * Re-evaluates the status label whenever the active network changes —
     * connecting to or disconnecting from Wi-Fi, switching SSID, etc.
     * Callbacks fire on a binder thread, so updates are hopped to the UI
     * thread via runOnUiThread.
     */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = runOnUiThread { updateStatusLabel() }
        override fun onLost(network: Network)      = runOnUiThread { updateStatusLabel() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            runOnUiThread { updateStatusLabel() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))
        settings = Settings(this)

        enableSwitch  = findViewById(R.id.switch_enable)
        topSwitch     = findViewById(R.id.switch_play_top)
        hourSwitch    = findViewById(R.id.switch_play_hour)
        halfSwitch    = findViewById(R.id.switch_play_half)
        quarterSwitch = findViewById(R.id.switch_play_quarter)
        quietSwitch   = findViewById(R.id.switch_quiet)
        homeSwitch    = findViewById(R.id.switch_home)
        homeSsidLayout = findViewById(R.id.input_home_ssid_layout)
        homeSsidInput = findViewById(R.id.input_home_ssid)
        quietStartLayout = findViewById(R.id.input_quiet_start_layout)
        quietStartInput  = findViewById(R.id.input_quiet_start)
        quietEndLayout   = findViewById(R.id.input_quiet_end_layout)
        quietEndInput    = findViewById(R.id.input_quiet_end)
        nextLabel     = findViewById(R.id.label_next)
        statusLabel   = findViewById(R.id.label_status)
        testButton    = findViewById(R.id.btn_test)

        enableSwitch.isChecked = settings.enabled
        enableSwitch.setOnCheckedChangeListener { _, on ->
            // Guard against re-entry when the QS tile flipped the setting and
            // our prefs listener echoed the change into isChecked.
            if (settings.enabled != on) {
                settings.enabled = on
                ChimeScheduler.scheduleNext(this)
            }
            refresh()
        }

        topSwitch.isChecked = settings.playTop
        topSwitch.setOnCheckedChangeListener { _, on -> settings.playTop = on; refresh() }

        hourSwitch.isChecked = settings.playHourToll
        hourSwitch.setOnCheckedChangeListener { _, on -> settings.playHourToll = on; refresh() }

        halfSwitch.isChecked = settings.playHalf
        halfSwitch.setOnCheckedChangeListener { _, on -> settings.playHalf = on; refresh() }

        quarterSwitch.isChecked = settings.playQuarter
        quarterSwitch.setOnCheckedChangeListener { _, on -> settings.playQuarter = on; refresh() }

        quietSwitch.isChecked = settings.quietEnabled
        quietSwitch.setOnCheckedChangeListener { _, on ->
            settings.quietEnabled = on
            refresh()
        }

        homeSwitch.isChecked = settings.onlyAtHome
        homeSwitch.setOnCheckedChangeListener { _, on ->
            // Guard against re-entry when we programmatically revert below —
            // a revert sets the switch back to the value already in settings.
            if (settings.onlyAtHome == on) return@setOnCheckedChangeListener
            // Eagerly persist the user's intent. The staircase below either
            // confirms it (no change) or reverts via revertHomeGating().
            // Without this, mid-staircase state (e.g. while the user is in
            // system Settings) is inconsistent between switch and prefs.
            settings.onlyAtHome = on
            if (on) tryEnableHomeGating()
            refresh()
        }

        homeSsidInput.setText(settings.homeSsid)
        homeSsidInput.doAfterTextChanged { editable ->
            settings.homeSsid = editable?.toString().orEmpty()
            updateStatusLabel()
        }

        // EditTexts are non-editable (focusable=false in XML) but still receive
        // clicks; the end-icon needs its own listener since it sits outside the
        // EditText's hit area.
        val pickStart = { pickTime(settings.quietStartMin) { settings.quietStartMin = it; refresh() } }
        val pickEnd   = { pickTime(settings.quietEndMin)   { settings.quietEndMin   = it; refresh() } }
        quietStartInput.setOnClickListener { pickStart() }
        quietEndInput.setOnClickListener   { pickEnd() }
        quietStartLayout.setEndIconOnClickListener { pickStart() }
        quietEndLayout.setEndIconOnClickListener   { pickEnd() }

        testButton.setOnClickListener {
            // Respect the home-Wi-Fi gate so the test surfaces the same
            // behavior a scheduled chime would. The status label above
            // already explains why playback was skipped.
            if (!HomeWifi.shouldPlay(this, settings)) return@setOnClickListener
            // Mirror a noon/midnight strike, and post the same playback
            // notification a scheduled chime would — so the test exercises
            // that path too. Stopping happens via the notification action.
            val testSequence = buildList {
                add(R.raw.top)
                repeat(12) { add(R.raw.ding) }
            }
            ChimePlayer.playSequence(this, testSequence, showNotification = true) { }
        }

        ensureExactAlarmPermission()
        ensureNotificationPermission()
        ChimeScheduler.scheduleNext(this)
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            ringerReceiver,
            IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        val cm = getSystemService(ConnectivityManager::class.java)
        cm?.registerDefaultNetworkCallback(networkCallback)
        settings.registerChangeListener(prefsListener)
        enableSwitch.isChecked = settings.enabled
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(ringerReceiver)
        val cm = getSystemService(ConnectivityManager::class.java)
        try { cm?.unregisterNetworkCallback(networkCallback) } catch (_: IllegalArgumentException) {}
        settings.unregisterChangeListener(prefsListener)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // If we sent the user to system Settings for an all-time location
        // grant, this fires on their return. Confirm grant or revert cleanly.
        if (bgLocationStaircaseInFlight) {
            bgLocationStaircaseInFlight = false
            val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            if (granted) refresh()
            else revertHomeGating(R.string.bg_location_denied)
            return
        }
        maybeUpgradeToBackgroundLocation()
    }

    private fun refresh() {
        quietStartInput.setText(fmt(settings.quietStartMin))
        quietEndInput.setText(fmt(settings.quietEndMin))
        quietStartLayout.isEnabled = settings.quietEnabled
        quietEndLayout.isEnabled   = settings.quietEnabled

        // Sub-controls under the master toggle are dimmed when chimes are
        // off — including the home-Wi-Fi gating, which is meaningless when
        // nothing is going to play in the first place. The SSID input needs
        // both the master AND the "only at home" switch on.
        val master = settings.enabled
        topSwitch.isEnabled     = master
        hourSwitch.isEnabled    = master
        halfSwitch.isEnabled    = master
        quarterSwitch.isEnabled = master
        homeSwitch.isEnabled    = master

        val homeFieldEnabled = master && settings.onlyAtHome
        homeSsidLayout.isEnabled = homeFieldEnabled
        homeSsidInput.isEnabled  = homeFieldEnabled

        val next = if (settings.enabled)
            ChimeScheduler.nextScheduledChime(LocalDateTime.now(), settings) else null
        nextLabel.text = if (next != null)
            getString(R.string.next_chime, next.format(nextChimeFormatter))
        else
            getString(R.string.chimes_off)

        updateStatusLabel()
    }

    /**
     * Walk the gates a scheduled chime would hit, in roughly the order they're
     * checked, and surface the first one that would prevent playback. Falls
     * through to "Chimes will play" if every gate passes.
     */
    private fun updateStatusLabel() {
        statusLabel.text = when {
            !settings.enabled               -> getString(R.string.chimes_off)
            isRingerSilent()                -> getString(R.string.status_silent)
            isRingerVibrate()               -> getString(R.string.status_vibrate)
            settings.isInQuietHours(LocalTime.now()) -> getString(R.string.status_quiet)
            !HomeWifi.shouldPlay(this, settings)     -> getString(R.string.status_not_home)
            else                                     -> getString(R.string.status_will_play)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return if (item.itemId == R.id.action_info) {
            startActivity(Intent(this, InfoActivity::class.java))
            true
        } else super.onOptionsItemSelected(item)
    }

    private fun ringerMode(): Int =
        (getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode

    private fun isRingerVibrate(): Boolean = ringerMode() == AudioManager.RINGER_MODE_VIBRATE
    private fun isRingerSilent(): Boolean  = ringerMode() == AudioManager.RINGER_MODE_SILENT

    private fun pickTime(currentMin: Int, onPicked: (Int) -> Unit) {
        val h = currentMin / 60
        val m = currentMin % 60
        TimePickerDialog(this, { _, hour, minute ->
            onPicked(hour * 60 + minute)
        }, h, m, false).show()
    }

    private fun fmt(min: Int): String =
        LocalTime.of(min / 60, min % 60).format(timeFormatter)

    /**
     * Drives the "Only at home" permission staircase. There are three steps,
     * each gated on the previous succeeding:
     *
     *   1. Android 13+ check (NEARBY_WIFI_DEVICES is a runtime perm there)
     *   2. Foreground perms: NEARBY_WIFI_DEVICES + ACCESS_FINE_LOCATION
     *      (requested as a multi-perm so the user sees one system dialog)
     *   3. All-time location: ACCESS_BACKGROUND_LOCATION, requested after the
     *      foreground ones are in hand. On API 30+ this redirects the user to
     *      the location-permission settings screen rather than showing a
     *      runtime dialog — by Android's design, not ours. We surface a
     *      Material rationale beforehand explaining what to pick.
     *
     * Any denial along the way reverts the toggle entirely with a Toast — we
     * don't keep the toggle on in a degraded "in-app only" state, because
     * that would be a confusing trap (scheduled chimes silently skipping).
     */
    private fun tryEnableHomeGating() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            revertHomeGating(R.string.home_needs_android_13)
            return
        }
        val foregroundNeeded = arrayOf(
            Manifest.permission.NEARBY_WIFI_DEVICES,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        val foregroundMissing = foregroundNeeded.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (foregroundMissing.isNotEmpty()) {
            requestHomePermissions.launch(foregroundMissing.toTypedArray())
            return
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            showBackgroundLocationRationale()
            return
        }
        settings.onlyAtHome = true
        refresh()
    }

    private fun showBackgroundLocationRationale() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bg_location_title)
            .setMessage(R.string.bg_location_message)
            .setCancelable(false)
            .setPositiveButton(R.string.bg_location_continue) { _, _ ->
                requestBackgroundLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
            .setNegativeButton(R.string.bg_location_cancel) { _, _ ->
                revertHomeGating(R.string.bg_location_denied)
            }
            .show()
    }

    /**
     * Fallback when Android silently denies a background-location request —
     * once the user has interacted with the system Settings page even once,
     * the runtime API skips re-showing it. Sends the user to the app's info
     * screen with a one-line dialog instructing them how to find the toggle.
     */
    private fun openAppDetailsSettingsForManualGrant() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bg_location_title)
            .setMessage(R.string.bg_location_open_app_settings)
            .setCancelable(false)
            .setPositiveButton(R.string.bg_location_open_settings_btn) { _, _ ->
                // We're now navigating away from our activity. Mark the
                // staircase as in flight so onResume verifies and reverts
                // cleanly when the user returns.
                bgLocationStaircaseInFlight = true
                val intent = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .apply { data = Uri.fromParts("package", packageName, null) }
                startActivity(intent)
            }
            .setNegativeButton(R.string.bg_location_cancel) { _, _ ->
                revertHomeGating(R.string.bg_location_denied)
            }
            .show()
    }

    private fun revertHomeGating(messageRes: Int) {
        settings.onlyAtHome = false
        // The setOnCheckedChangeListener uses the settings value as a guard,
        // so writing false above makes the upcoming isChecked = false a no-op
        // for the listener — no re-entry.
        homeSwitch.isChecked = false
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
        refresh()
    }

    /**
     * Detects the upgrade case: user has the "Only at home" toggle on from a
     * previous version (or revoked all-time location via system Settings),
     * but ACCESS_BACKGROUND_LOCATION isn't granted. Surfaces the rationale
     * dialog so the user can grant it without manually re-toggling.
     */
    private fun maybeUpgradeToBackgroundLocation() {
        if (!settings.onlyAtHome) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            == PackageManager.PERMISSION_GRANTED) return
        showBackgroundLocationRationale()
    }

    /**
     * POST_NOTIFICATIONS is runtime-prompted on Android 13+. We use it for the
     * "Balboa Chimes is playing — Stop chimes" notification. Denial is benign.
     */
    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED) return
        requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * On Android 12-12L the user must grant SCHEDULE_EXACT_ALARM via system
     * settings. On Android 13+ USE_EXACT_ALARM is granted automatically for
     * apps in the alarm/clock category and no prompt is needed.
     */
    private fun ensureExactAlarmPermission() {
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2) {
            val am = getSystemService(AlarmManager::class.java)
            if (am?.canScheduleExactAlarms() == false) {
                startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:$packageName")))
            }
        }
    }
}
