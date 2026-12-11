package net.leviro.ringer.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ActivitySettingsBinding
import net.leviro.ringer.util.AlarmController
import net.leviro.ringer.util.LocaleHelper
import net.leviro.ringer.util.Prefs
import net.leviro.ringer.util.RingtoneStore
import java.io.File
import java.util.Locale

class SettingsActivity : BaseActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: Prefs
    private lateinit var preview: SoundPreview
    private var limitsExpanded = false
    private val dayChips by lazy {
        listOf(
            binding.chipMon, binding.chipTue, binding.chipWed,
            binding.chipThu, binding.chipFri, binding.chipSat, binding.chipSun
        )
    }

    private val pickRingtone = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(::onRingtonePicked) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }

        prefs = Prefs(this)
        preview = SoundPreview(this)
        binding.txtDefaultRingtone.text =
            if (prefs.defaultRingtonePath == null) getString(R.string.ringtone_default)
            else getString(R.string.ringtone_custom)

        binding.btnDefaultRingtone.setOnClickListener { pickRingtone.launch(arrayOf("audio/*")) }
        binding.btnResetRingtone.setOnClickListener {
            RingtoneStore.deleteIfOwned(this, prefs.defaultRingtonePath)
            prefs.defaultRingtonePath = null
            binding.txtDefaultRingtone.text = getString(R.string.ringtone_default)
        }

        // Alert volume: 0..100 percent, saved immediately and applied to a running preview.
        binding.sliderVolume.value = prefs.alertVolumePercent.toFloat()
        refreshVolumeLabel()
        binding.sliderVolume.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            prefs.alertVolumePercent = value.toInt()
            refreshVolumeLabel()
            if (preview.isPlaying) preview.setGain(prefs.alertVolumePercent)
            AlarmController.onConfigChanged(this)
        }
        binding.btnPreview.setOnClickListener { togglePreview() }

        // Delay before the alert sounds, 0..30 seconds.
        binding.sliderDelay.value = prefs.alertDelaySeconds.toFloat()
        refreshDelayLabel()
        binding.sliderDelay.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            prefs.alertDelaySeconds = value.toInt()
            refreshDelayLabel()
            AlarmController.onConfigChanged(this)
        }

        bindSwitch(binding.rowGlobalVibrate, binding.swGlobalVibrate,
            { prefs.defaultVibrateOnly }, { prefs.defaultVibrateOnly = it })
        bindSwitch(binding.rowRingAlso, binding.swRingAlso,
            { prefs.alertWhenRinging }, { prefs.alertWhenRinging = it })
        bindSwitch(binding.rowShowCard, binding.swShowCard,
            { prefs.showAlertCard }, { prefs.showAlertCard = it })
        bindSwitch(binding.rowBoostVolume, binding.swBoostVolume,
            { prefs.boostAlarmVolume }, { prefs.boostAlarmVolume = it })

        setupSchedule()
        setupLanguage()

        binding.btnSetup.setOnClickListener {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }

        binding.rowLimitsHeader.setOnClickListener {
            limitsExpanded = !limitsExpanded
            binding.layoutLimitsContent.visibility =
                if (limitsExpanded) View.VISIBLE else View.GONE
            binding.imgLimitsChevron.animate()
                .rotation(if (limitsExpanded) 180f else 0f)
                .setDuration(180)
                .start()
        }
    }

    private fun setupLanguage() {
        val checkedId = when (prefs.language) {
            "en" -> R.id.btnLangEn
            "ar" -> R.id.btnLangAr
            else -> R.id.btnLangSystem
        }
        binding.toggleLang.check(checkedId)
        binding.toggleLang.addOnButtonCheckedListener { _, id, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val chosen = when (id) {
                R.id.btnLangEn -> "en"
                R.id.btnLangAr -> "ar"
                else -> ""
            }
            // AppCompat recreates every open screen, Home included, in the new language.
            if (chosen != prefs.language) LocaleHelper.change(this, chosen)
        }
    }

    private fun bindSwitch(
        row: View,
        view: MaterialSwitch,
        get: () -> Boolean,
        set: (Boolean) -> Unit
    ) {
        view.isChecked = get()
        view.setOnCheckedChangeListener { _, checked ->
            set(checked)
            AlarmController.onConfigChanged(this)
        }
        row.setOnClickListener { view.toggle() }
    }

    private fun refreshVolumeLabel() {
        binding.txtVolumeLabel.text = getString(R.string.volume_label_fmt, prefs.alertVolumePercent)
        binding.txtVolumeZeroHint.visibility =
            if (prefs.alertVolumePercent == 0) View.VISIBLE else View.GONE
    }

    private fun refreshDelayLabel() {
        binding.txtDelayLabel.text = getString(R.string.delay_label_fmt, prefs.alertDelaySeconds)
    }

    /** Plays or stops the looped default alarm sound through the alarm stream. */
    private fun togglePreview() {
        if (preview.isPlaying) {
            stopPreview()
            refreshSystemAlarmVolume()
            return
        }
        val uri = prefs.defaultRingtonePath?.let { Uri.fromFile(File(it)) }
            ?: RingtoneStore.defaultAlarmUri()
        preview.start(uri, prefs.alertVolumePercent)
        binding.btnPreview.setText(R.string.preview_stop)
        binding.btnPreview.setIconResource(R.drawable.ic_stop)
        refreshSystemAlarmVolume()
    }

    private fun stopPreview() {
        preview.stop()
        binding.btnPreview.setText(R.string.preview)
        binding.btnPreview.setIconResource(R.drawable.ic_play_arrow)
    }

    private fun refreshSystemAlarmVolume() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val current = am.getStreamVolume(AudioManager.STREAM_ALARM)
        val percent = if (max <= 0) 0 else current * 100 / max
        binding.txtAlarmVolume.text = getString(R.string.alarm_volume_percent, percent)
        binding.cardAlarmVolumeWarning.visibility =
            if (percent == 0) View.VISIBLE else View.GONE
    }

    private fun setupSchedule() {
        binding.swScheduleEnabled.isChecked = prefs.scheduleEnabled
        binding.layoutSchedule.visibility =
            if (prefs.scheduleEnabled) View.VISIBLE else View.GONE
        binding.swScheduleEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.scheduleEnabled = checked
            binding.layoutSchedule.visibility =
                if (checked) View.VISIBLE else View.GONE
            AlarmController.onConfigChanged(this)
        }
        binding.rowScheduleEnabled.setOnClickListener { binding.swScheduleEnabled.toggle() }

        refreshScheduleButtons()
        binding.btnScheduleStart.setOnClickListener { pickScheduleTime(isStart = true) }
        binding.btnScheduleEnd.setOnClickListener { pickScheduleTime(isStart = false) }

        dayChips.forEachIndexed { i, chip ->
            chip.isChecked = prefs.scheduleDays and (1 shl i) != 0
            chip.setOnCheckedChangeListener { button, checked ->
                var days = prefs.scheduleDays
                days = if (checked) days or (1 shl i) else days and (1 shl i).inv()
                if (days and Prefs.ALL_DAYS == 0) {
                    // Refuse to clear the last selected day.
                    button.isChecked = true
                } else {
                    prefs.scheduleDays = days
                    AlarmController.onConfigChanged(this)
                }
            }
        }
    }

    private fun refreshScheduleButtons() {
        val bidi = BidiFormatter.getInstance()
        binding.btnScheduleStart.text = bidi.unicodeWrap(prefs.scheduleStart, TextDirectionHeuristicsCompat.LTR)
        binding.btnScheduleEnd.text = bidi.unicodeWrap(prefs.scheduleEnd, TextDirectionHeuristicsCompat.LTR)
    }

    /** 24-hour MaterialTimePicker seeded from the stored "HH:mm" value (22:00 start / 07:00 end defaults). */
    private fun pickScheduleTime(isStart: Boolean) {
        val value = if (isStart) prefs.scheduleStart else prefs.scheduleEnd
        val parts = value.split(":")
        val hour = (parts.getOrNull(0)?.toIntOrNull() ?: 0).coerceIn(0, 23)
        val minute = (parts.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59)

        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(hour)
            .setMinute(minute)
            .setTitleText(if (isStart) R.string.start_time else R.string.end_time)
            .build()
        picker.addOnPositiveButtonClickListener {
            val picked = String.format(Locale.US, "%02d:%02d", picker.hour, picker.minute)
            if (isStart) prefs.scheduleStart = picked else prefs.scheduleEnd = picked
            refreshScheduleButtons()
            AlarmController.onConfigChanged(this)
        }
        picker.show(supportFragmentManager, if (isStart) "schedule_start_time" else "schedule_end_time")
    }

    private fun onRingtonePicked(uri: Uri) {
        val path = RingtoneStore.copyIn(this, uri)
        if (path == null) {
            Toast.makeText(this, R.string.ringtone_copy_failed, Toast.LENGTH_SHORT).show()
            return
        }
        RingtoneStore.deleteIfOwned(this, prefs.defaultRingtonePath)
        prefs.defaultRingtonePath = path
        binding.txtDefaultRingtone.text = getString(R.string.ringtone_custom)
    }

    override fun onResume() {
        super.onResume()
        refreshSystemAlarmVolume()
    }

    override fun onStop() {
        super.onStop()
        stopPreview()
    }

    override fun onDestroy() {
        preview.stop()
        super.onDestroy()
    }
}
