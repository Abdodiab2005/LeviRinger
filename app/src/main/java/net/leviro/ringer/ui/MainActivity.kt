package net.leviro.ringer.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ActivityMainBinding
import net.leviro.ringer.db.VipDao
import net.leviro.ringer.rules.GlobalSchedule
import net.leviro.ringer.rules.TimeWindow
import net.leviro.ringer.util.AlarmController
import net.leviro.ringer.util.Const
import net.leviro.ringer.util.PermissionHelper
import net.leviro.ringer.util.Prefs
import java.time.LocalDateTime

class MainActivity : BaseActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var dao: VipDao
    private lateinit var prefs: Prefs
    private lateinit var adapter: VipAdapter
    private var appBarOffset = 0

    // The test alert must start whatever the answer: Home carries its own Stop button.
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startTestAlarm() }

    // Every stop path (cap, notification, card, Stop here) broadcasts; the banner follows the controller.
    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refreshAlertBanner()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        dao = VipDao(this)
        prefs = Prefs(this)

        adapter = VipAdapter(
            onClick = { vip -> openEditor(vip.id) },
            onToggle = { vip, checked ->
                dao.setEnabled(vip.id, checked)
                AlarmController.onConfigChanged(this)
                refresh()
            }
        )
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter

        binding.swMaster.isChecked = prefs.masterEnabled
        binding.swMaster.setOnCheckedChangeListener { _, c ->
            prefs.masterEnabled = c
            refreshStatus()
            AlarmController.onConfigChanged(this)
        }
        binding.rowMaster.setOnClickListener { binding.swMaster.toggle() }

        binding.btnStopAlert.setOnClickListener {
            AlarmController.stop(this)
            refreshAlertBanner()
        }

        binding.fabAdd.setOnClickListener { openEditor(0) }
        binding.btnSetup.setOnClickListener {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }

        setupFabScrollBehavior()

        if (!prefs.onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
    }

    /** Shrinks the extended FAB while scrolling down and re-expands it at the top. */
    private fun setupFabScrollBehavior() {
        binding.appBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
            val prev = appBarOffset
            appBarOffset = verticalOffset
            if (verticalOffset == 0 && binding.scrollView.scrollY == 0) {
                binding.fabAdd.extend()
            } else if (verticalOffset < prev - 8) {
                binding.fabAdd.shrink()
            }
        })
        binding.scrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                if (scrollY <= 0 && appBarOffset == 0) {
                    binding.fabAdd.extend()
                } else if (scrollY > oldScrollY + 8) {
                    binding.fabAdd.shrink()
                } else if (scrollY < oldScrollY - 8) {
                    binding.fabAdd.extend()
                }
            }
        )
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, stopReceiver, IntentFilter(Const.ACTION_STOP_ALERT),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(stopReceiver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        refreshStatus()
        refreshAlertBanner()
    }

    private fun refreshAlertBanner() {
        binding.alertBanner.visibility = if (AlarmController.active) View.VISIBLE else View.GONE
    }

    private fun refresh() {
        val items = dao.getAll()
        adapter.submitList(items)
        val isEmpty = items.isEmpty()
        binding.empty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.txtCallersHeader.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    /** Hero card state: tinted by active / setup needed / paused, with missing items & schedule. */
    private fun refreshStatus() {
        val masterOn = prefs.masterEnabled
        if (binding.swMaster.isChecked != masterOn) binding.swMaster.isChecked = masterOn
        binding.txtStatus.setText(if (masterOn) R.string.status_active else R.string.status_paused)

        val roleAvailable = PermissionHelper.isCallScreeningRoleAvailable(this)
        val gaps = if (roleAvailable) PermissionHelper.missingSetupItems(this) else emptyList()

        if (!roleAvailable) {
            binding.txtReadiness.setText(R.string.status_role_unavailable)
        } else {
            binding.txtReadiness.text = if (gaps.isEmpty()) {
                getString(R.string.status_ready)
            } else {
                getString(R.string.status_needs, gaps.joinToString(", ") { getString(it) })
            }
        }

        val setupMissing = gaps.isNotEmpty()
        val needsSetupAttention = !roleAvailable || setupMissing
        binding.btnSetup.visibility = if (setupMissing) View.VISIBLE else View.GONE

        applyHeroCardTone(masterOn = masterOn, needsSetup = needsSetupAttention)

        val showSchedule = prefs.scheduleEnabled
        binding.rowScheduleState.visibility = if (showSchedule) View.VISIBLE else View.GONE
        if (showSchedule) {
            val schedule = GlobalSchedule(
                prefs.scheduleEnabled,
                TimeWindow.parse(prefs.scheduleStart, prefs.scheduleEnd),
                prefs.scheduleDays
            )
            binding.txtScheduleState.text = if (schedule.isActive(LocalDateTime.now())) {
                getString(R.string.schedule_active_now)
            } else {
                val bidi = BidiFormatter.getInstance()
                val startLtr = bidi.unicodeWrap(prefs.scheduleStart, TextDirectionHeuristicsCompat.LTR)
                val endLtr = bidi.unicodeWrap(prefs.scheduleEnd, TextDirectionHeuristicsCompat.LTR)
                getString(R.string.schedule_outside_hours, startLtr, endLtr)
            }
        }
    }

    private fun applyHeroCardTone(masterOn: Boolean, needsSetup: Boolean) {
        val card = binding.statusCard
        val bgAttr: Int
        val primaryFgAttr: Int
        val secondaryFgAttr: Int
        val secondaryAlpha: Float
        val iconRes: Int
        val btnBgAttr: Int
        val btnFgAttr: Int

        when {
            !masterOn -> {
                bgAttr = com.google.android.material.R.attr.colorSurfaceContainerHigh
                primaryFgAttr = com.google.android.material.R.attr.colorOnSurface
                secondaryFgAttr = com.google.android.material.R.attr.colorOnSurfaceVariant
                secondaryAlpha = 1f
                iconRes = R.drawable.ic_notifications_paused
                btnBgAttr = androidx.appcompat.R.attr.colorPrimary
                btnFgAttr = com.google.android.material.R.attr.colorOnPrimary
            }
            needsSetup -> {
                bgAttr = com.google.android.material.R.attr.colorErrorContainer
                primaryFgAttr = com.google.android.material.R.attr.colorOnErrorContainer
                secondaryFgAttr = com.google.android.material.R.attr.colorOnErrorContainer
                secondaryAlpha = 0.85f
                iconRes = R.drawable.ic_warning
                btnBgAttr = androidx.appcompat.R.attr.colorError
                btnFgAttr = com.google.android.material.R.attr.colorOnError
            }
            else -> {
                bgAttr = com.google.android.material.R.attr.colorPrimaryContainer
                primaryFgAttr = com.google.android.material.R.attr.colorOnPrimaryContainer
                secondaryFgAttr = com.google.android.material.R.attr.colorOnPrimaryContainer
                secondaryAlpha = 0.85f
                iconRes = R.drawable.ic_notifications_active
                btnBgAttr = androidx.appcompat.R.attr.colorPrimary
                btnFgAttr = com.google.android.material.R.attr.colorOnPrimary
            }
        }

        val bg = MaterialColors.getColor(card, bgAttr)
        val primaryFg = MaterialColors.getColor(card, primaryFgAttr)
        val secondaryFg = MaterialColors.getColor(card, secondaryFgAttr)

        card.setCardBackgroundColor(bg)
        binding.imgStatusIcon.setImageResource(iconRes)
        ImageViewCompat.setImageTintList(binding.imgStatusIcon, ColorStateList.valueOf(primaryFg))
        binding.txtStatus.setTextColor(primaryFg)
        binding.txtReadiness.setTextColor(secondaryFg)
        binding.txtReadiness.alpha = secondaryAlpha
        ImageViewCompat.setImageTintList(binding.imgScheduleIcon, ColorStateList.valueOf(secondaryFg))
        binding.imgScheduleIcon.alpha = secondaryAlpha
        binding.txtScheduleState.setTextColor(secondaryFg)
        binding.txtScheduleState.alpha = secondaryAlpha

        val btnBg = MaterialColors.getColor(card, btnBgAttr)
        val btnFg = MaterialColors.getColor(card, btnFgAttr)
        binding.btnSetup.backgroundTintList = ColorStateList.valueOf(btnBg)
        binding.btnSetup.setTextColor(btnFg)
    }

    private fun openEditor(id: Long) {
        startActivity(Intent(this, AddContactActivity::class.java).putExtra("id", id))
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java)); true
            }
            R.id.action_test -> {
                testAlarm(); true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    /** Fires the full alert with a fake caller so the user can verify sound + lock-screen behavior. */
    private fun testAlarm() {
        if (PermissionHelper.needsNotificationPermission(this)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startTestAlarm()
        }
    }

    private fun startTestAlarm() {
        AlarmController.triggerTest(this)
        refreshAlertBanner()
        val notificationsOn = NotificationManagerCompat.from(this).areNotificationsEnabled()
        Snackbar.make(binding.root,
            if (notificationsOn) R.string.test_started else R.string.test_no_notifications,
            Snackbar.LENGTH_LONG).show()
    }
}
