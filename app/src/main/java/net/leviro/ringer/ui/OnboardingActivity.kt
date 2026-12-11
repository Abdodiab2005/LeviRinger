package net.leviro.ringer.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ActivityOnboardingBinding
import net.leviro.ringer.util.OemAutostart
import net.leviro.ringer.util.PermissionHelper
import net.leviro.ringer.util.Prefs

/**
 * Walks the user through every permission/setting the app needs, one tap at a time, with a
 * live status tick on each row. Nothing here can be forced silently — Android requires the
 * user to grant each of these, so we make the path as short and clear as possible.
 */
class OnboardingActivity : BaseActivity() {

    private lateinit var binding: ActivityOnboardingBinding

    private val requestPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh() }

    private val genericResult = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.btnPerms.setOnClickListener {
            requestPerms.launch(PermissionHelper.runtimePermissions())
        }
        binding.btnRole.setOnClickListener {
            PermissionHelper.callScreeningRoleIntent(this)?.let { genericResult.launch(it) }
        }
        binding.btnBattery.setOnClickListener {
            // Required so the alert can start from the background during a call.
            genericResult.launch(PermissionHelper.batteryOptimizationIntent(this))
        }
        binding.btnOverlay.setOnClickListener {
            try {
                genericResult.launch(PermissionHelper.overlayPermissionIntent(this))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, R.string.setup_setting_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnFullscreen.setOnClickListener {
            genericResult.launch(PermissionHelper.fullScreenIntentSettings(this))
        }
        binding.btnAutostart.setOnClickListener {
            if (!OemAutostart.open(this)) {
                // Fall back to the app's system settings page.
                genericResult.launch(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }
        binding.btnDone.setOnClickListener {
            Prefs(this).onboardingDone = true
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        // 1) runtime permissions
        mark(binding.tickPerms, PermissionHelper.hasAllRuntime(this))

        // 2) call-screening role (API 29+ only)
        val roleAvailable = PermissionHelper.isCallScreeningRoleAvailable(this)
        val roleHeld = roleAvailable && PermissionHelper.isCallScreeningRoleHeld(this)
        binding.btnRole.visibility = if (roleAvailable && !roleHeld) View.VISIBLE else View.GONE
        binding.txtRoleReason.setText(if (roleAvailable) R.string.setup_role_reason else R.string.role_unavailable)
        mark(binding.tickRole, roleHeld)
        if (!roleAvailable) binding.tickRole.contentDescription = getString(R.string.role_unavailable)

        // 3) battery optimization
        mark(binding.tickBattery, PermissionHelper.isIgnoringBatteryOptimizations(this))

        mark(binding.tickOverlay, PermissionHelper.canDrawOverlays(this))

        // Full-screen intent (API 34+ only, optional)
        binding.rowFullscreen.visibility =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) View.VISIBLE else View.GONE
        mark(binding.tickFullscreen, PermissionHelper.canUseFullScreenIntent(this))

        // Autostart status must be checked in the device settings.
        binding.rowAutostart.visibility =
            if (OemAutostart.isLikelyAffected()) View.VISIBLE else View.GONE
    }

    private fun mark(view: ImageView, done: Boolean) {
        view.setImageResource(if (done) R.drawable.ic_check else R.drawable.ic_pending)
        val tint = if (done) MaterialR.attr.colorPrimary else MaterialR.attr.colorOnSurfaceVariant
        view.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(view, tint))
        view.contentDescription = getString(if (done) R.string.setup_status_granted else R.string.setup_status_pending)
    }
}
