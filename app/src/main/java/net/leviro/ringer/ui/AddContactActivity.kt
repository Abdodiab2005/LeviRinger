package net.leviro.ringer.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ActivityAddContactBinding
import net.leviro.ringer.db.Vip
import net.leviro.ringer.db.VipDao
import net.leviro.ringer.util.AlarmController
import net.leviro.ringer.util.PhoneMatch
import net.leviro.ringer.util.PhotoStore
import net.leviro.ringer.util.Prefs
import net.leviro.ringer.util.RingtoneStore
import java.io.File
import java.util.Locale

class AddContactActivity : BaseActivity() {

    private lateinit var binding: ActivityAddContactBinding
    private lateinit var dao: VipDao
    private lateinit var prefs: Prefs
    private lateinit var preview: SoundPreview
    private var editingId: Long = 0
    private var existing: Vip? = null
    private var pickedRingtonePath: String? = null
    private var pickedPhotoPath: String? = null
    private var saved = false
    private var startTime: String? = null
    private var endTime: String? = null
    private var volumePercent: Int? = null
    private var delaySeconds: Int? = null
    private var overridesExpanded = false

    private val pickContact = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let(::readContact)
    }

    private val pickRingtone = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(::onRingtonePicked) }

    // The system photo picker needs no storage permission.
    private val pickPhoto = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(::onPhotoPicked) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAddContactBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }

        dao = VipDao(this)
        prefs = Prefs(this)
        preview = SoundPreview(this)
        editingId = intent.getLongExtra("id", 0)

        if (editingId != 0L) {
            existing = dao.getAll().firstOrNull { it.id == editingId }
            existing?.let { fill(it) }
            binding.toolbar.title = getString(R.string.edit_contact)
        } else {
            binding.toolbar.title = getString(R.string.add_contact)
            binding.swEnabled.isChecked = true
        }

        binding.toolbar.menu.findItem(R.id.action_delete)?.isVisible = (existing != null)
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_save -> {
                    save(); true
                }
                R.id.action_delete -> {
                    existing?.let(::confirmDelete); true
                }
                else -> false
            }
        }

        binding.editName.doAfterTextChanged { binding.tilName.error = null }
        binding.editNumber.doAfterTextChanged { binding.tilNumber.error = null }

        binding.rowEnabled.setOnClickListener { binding.swEnabled.toggle() }
        binding.rowVibrateOnly.setOnClickListener { binding.swVibrateOnly.toggle() }
        binding.rowCustomVolume.setOnClickListener { binding.swCustomVolume.toggle() }
        binding.rowCustomDelay.setOnClickListener { binding.swCustomDelay.toggle() }

        binding.rowOverridesHeader.setOnClickListener {
            overridesExpanded = !overridesExpanded
            binding.layoutOverridesContent.visibility =
                if (overridesExpanded) View.VISIBLE else View.GONE
            binding.imgOverridesChevron.animate()
                .rotation(if (overridesExpanded) 180f else 0f)
                .setDuration(180)
                .start()
        }

        refreshTimeButtons()
        setupOverrides(existing)

        if (savedInstanceState?.containsKey(STATE_PHOTO) == true) {
            pickedPhotoPath = savedInstanceState.getString(STATE_PHOTO)
        }
        showPhoto()
        binding.imgPhoto.setOnClickListener { launchPhotoPicker() }
        binding.btnPickPhoto.setOnClickListener { launchPhotoPicker() }
        binding.btnRemovePhoto.setOnClickListener { replacePhoto(null) }

        binding.btnPickContact.setOnClickListener {
            pickContact.launch(
                Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
            )
        }
        binding.btnPickRingtone.setOnClickListener {
            pickRingtone.launch(arrayOf("audio/*"))
        }
        binding.btnDefaultRingtone.setOnClickListener {
            RingtoneStore.deleteIfOwned(this, pickedRingtonePath?.takeIf { it != existing?.ringtonePath })
            pickedRingtonePath = null
            binding.txtRingtone.text = getString(R.string.ringtone_default)
        }
        binding.btnStartTime.setOnClickListener { pickTime(isStart = true) }
        binding.btnEndTime.setOnClickListener { pickTime(isStart = false) }
        binding.btnClearSchedule.setOnClickListener {
            startTime = null
            endTime = null
            refreshTimeButtons()
        }
    }

    private fun confirmDelete(vip: Vip) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_title, vip.name))
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.delete) { _, _ ->
                dao.delete(vip.id)
                PhotoStore.deleteIfOwned(this, vip.photoPath)
                AlarmController.onConfigChanged(this)
                finish()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun fill(vip: Vip) {
        binding.editName.setText(vip.name)
        binding.editNumber.setText(vip.number)
        binding.editNote.setText(vip.note ?: "")
        binding.swEnabled.isChecked = vip.enabled
        binding.swVibrateOnly.isChecked = vip.vibrateOnly
        startTime = vip.startTime
        endTime = vip.endTime
        pickedRingtonePath = vip.ringtonePath
        binding.txtRingtone.text = ringtoneLabel(vip.ringtonePath)
        pickedPhotoPath = vip.photoPath
    }

    /** Each override starts from the Settings value, so a contact only differs where the user chose it. */
    private fun setupOverrides(vip: Vip?) {
        volumePercent = vip?.volumePercent
        delaySeconds = vip?.delaySeconds
        binding.swCustomVolume.isChecked = volumePercent != null
        binding.sliderVolume.value = (volumePercent ?: prefs.alertVolumePercent).toFloat()
        binding.swCustomDelay.isChecked = delaySeconds != null
        binding.sliderDelay.value = (delaySeconds ?: prefs.alertDelaySeconds).toFloat()
        binding.toggleRingAlso.select(vip?.alertWhenRinging)
        binding.toggleShowCard.select(vip?.showCard)
        binding.toggleBoost.select(vip?.boostAlarmVolume)
        refreshOverrides()

        binding.swCustomVolume.setOnCheckedChangeListener { _, on ->
            volumePercent = if (on) binding.sliderVolume.value.toInt() else null
            refreshOverrides()
        }
        binding.sliderVolume.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            volumePercent = value.toInt()
            refreshOverrides()
            if (preview.isPlaying) preview.setGain(value.toInt())
        }
        binding.swCustomDelay.setOnCheckedChangeListener { _, on ->
            delaySeconds = if (on) binding.sliderDelay.value.toInt() else null
            refreshOverrides()
        }
        binding.sliderDelay.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            delaySeconds = value.toInt()
            refreshOverrides()
        }

        val toggleListener = MaterialButtonToggleGroup.OnButtonCheckedListener { _, _, isChecked ->
            if (isChecked) refreshOverridesSummary()
        }
        binding.toggleRingAlso.addOnButtonCheckedListener(toggleListener)
        binding.toggleShowCard.addOnButtonCheckedListener(toggleListener)
        binding.toggleBoost.addOnButtonCheckedListener(toggleListener)

        binding.btnPreview.setOnClickListener { togglePreview() }
    }

    private fun refreshOverrides() {
        val volume = volumePercent
        val delay = delaySeconds
        binding.layoutCustomVolume.visibility = if (volume != null) View.VISIBLE else View.GONE
        binding.layoutCustomDelay.visibility = if (delay != null) View.VISIBLE else View.GONE
        binding.txtVolumeLabel.text = getString(R.string.volume_label_fmt, volume ?: prefs.alertVolumePercent)
        binding.txtDelayLabel.text = getString(R.string.delay_label_fmt, delay ?: prefs.alertDelaySeconds)
        refreshOverridesSummary()
    }

    private fun refreshOverridesSummary() {
        var count = 0
        if (volumePercent != null) count++
        if (delaySeconds != null) count++
        if (binding.toggleRingAlso.override() != null) count++
        if (binding.toggleShowCard.override() != null) count++
        if (binding.toggleBoost.override() != null) count++
        binding.txtOverridesSummary.text = if (count == 0) {
            getString(R.string.overrides_none)
        } else {
            resources.getQuantityString(R.plurals.overrides_count, count, count)
        }
    }

    /** Plays this contact's sound at its own volume, so the level can be judged before saving. */
    private fun togglePreview() {
        if (preview.isPlaying) {
            stopPreview()
            return
        }
        val path = pickedRingtonePath ?: prefs.defaultRingtonePath
        preview.start(path?.let { Uri.fromFile(File(it)) } ?: RingtoneStore.defaultAlarmUri(),
            volumePercent ?: prefs.alertVolumePercent)
        binding.btnPreview.setText(R.string.preview_stop)
        binding.btnPreview.setIconResource(R.drawable.ic_stop)
    }

    private fun stopPreview() {
        preview.stop()
        binding.btnPreview.setText(R.string.preview)
        binding.btnPreview.setIconResource(R.drawable.ic_play_arrow)
    }

    override fun onStop() {
        stopPreview()
        super.onStop()
    }

    private fun MaterialButtonToggleGroup.select(value: Boolean?) =
        check(getChildAt(if (value == null) 0 else if (value) 1 else 2).id)

    private fun MaterialButtonToggleGroup.override(): Boolean? =
        when (indexOfChild(findViewById(checkedButtonId))) { 1 -> true; 2 -> false; else -> null }

    private fun readContact(uri: Uri) {
        try {
            contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.PHOTO_URI
                ),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val number = c.getString(0)
                    val name = c.getString(1)
                    if (!number.isNullOrBlank()) {
                        binding.editNumber.setText(number)
                        binding.tilNumber.error = null
                    }
                    if (!name.isNullOrBlank() && binding.editName.text.isNullOrBlank()) {
                        binding.editName.setText(name)
                        binding.tilName.error = null
                    }
                    // The phone contact's photo fills an empty photo, like the name.
                    val photo = c.getString(2)
                    if (photo != null && pickedPhotoPath == null) onPhotoPicked(Uri.parse(photo))
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, R.string.contact_read_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchPhotoPicker() =
        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    private fun onPhotoPicked(uri: Uri) {
        val path = PhotoStore.copyIn(this, uri)
        if (path == null) {
            Toast.makeText(this, R.string.photo_failed, Toast.LENGTH_SHORT).show()
            return
        }
        replacePhoto(path)
    }

    /** Swaps the shown photo. A replaced photo that the saved contact does not use is deleted. */
    private fun replacePhoto(path: String?) {
        if (pickedPhotoPath != existing?.photoPath) PhotoStore.deleteIfOwned(this, pickedPhotoPath)
        pickedPhotoPath = path
        showPhoto()
    }

    private fun showPhoto() {
        val photo = PhotoStore.load(pickedPhotoPath, binding.imgPhoto.layoutParams.width)
        if (photo != null) {
            binding.imgPhoto.imageTintList = null
            binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER_CROP
            binding.imgPhoto.setImageBitmap(photo)
        } else {
            binding.imgPhoto.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(
                binding.imgPhoto, MaterialR.attr.colorOnSecondaryContainer))
            binding.imgPhoto.scaleType = ImageView.ScaleType.CENTER
            binding.imgPhoto.setImageResource(R.drawable.ic_add_photo)
        }
        binding.btnPickPhoto.setText(if (photo != null) R.string.photo_change else R.string.photo_add)
        binding.btnRemovePhoto.visibility = if (photo != null) View.VISIBLE else View.GONE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PHOTO, pickedPhotoPath)
    }

    override fun onDestroy() {
        // Leaving without Save drops a newly picked photo; the saved contact keeps its own.
        if (isFinishing && !saved && pickedPhotoPath != existing?.photoPath) {
            PhotoStore.deleteIfOwned(this, pickedPhotoPath)
        }
        super.onDestroy()
    }

    private fun onRingtonePicked(uri: Uri) {
        val path = RingtoneStore.copyIn(this, uri)
        if (path == null) {
            Toast.makeText(this, R.string.ringtone_copy_failed, Toast.LENGTH_SHORT).show()
            return
        }
        // Remove a previously copied (non-original) file we are replacing.
        if (pickedRingtonePath != null && pickedRingtonePath != existing?.ringtonePath) {
            RingtoneStore.deleteIfOwned(this, pickedRingtonePath)
        }
        pickedRingtonePath = path
        binding.txtRingtone.text = ringtoneLabel(path)
    }

    private fun ringtoneLabel(path: String?): String =
        if (path == null) getString(R.string.ringtone_default)
        else File(path).name.substringAfterLast('.', "").let {
            getString(R.string.ringtone_custom)
        }

    /** 24-hour MaterialTimePicker. Unset start defaults to 00:00 and unset end to 23:59. */
    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) startTime else endTime
        val parts = current?.split(":")
        val defaultHour = if (isStart) 0 else 23
        val defaultMinute = if (isStart) 0 else 59
        val hour = (parts?.getOrNull(0)?.toIntOrNull() ?: defaultHour).coerceIn(0, 23)
        val minute = (parts?.getOrNull(1)?.toIntOrNull() ?: defaultMinute).coerceIn(0, 59)

        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(hour)
            .setMinute(minute)
            .setTitleText(if (isStart) R.string.start_time else R.string.end_time)
            .build()
        picker.addOnPositiveButtonClickListener {
            val value = String.format(Locale.US, "%02d:%02d", picker.hour, picker.minute)
            if (isStart) startTime = value else endTime = value
            refreshTimeButtons()
        }
        picker.show(supportFragmentManager, if (isStart) "contact_start_time" else "contact_end_time")
    }

    private fun refreshTimeButtons() {
        val bidi = BidiFormatter.getInstance()
        binding.btnStartTime.text = startTime?.let {
            bidi.unicodeWrap(it, TextDirectionHeuristicsCompat.LTR)
        } ?: getString(R.string.start_time)
        binding.btnEndTime.text = endTime?.let {
            bidi.unicodeWrap(it, TextDirectionHeuristicsCompat.LTR)
        } ?: getString(R.string.end_time)
        binding.btnClearSchedule.visibility =
            if (startTime != null || endTime != null) View.VISIBLE else View.GONE
    }

    private fun save() {
        binding.tilName.error = null
        binding.tilNumber.error = null

        val name = binding.editName.text?.toString()?.trim().orEmpty()
        val number = binding.editNumber.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) {
            binding.tilName.error = getString(R.string.required)
            binding.editName.requestFocus()
            return
        }
        if (number.isEmpty()) {
            binding.tilNumber.error = getString(R.string.required)
            binding.editNumber.requestFocus()
            return
        }
        if ((startTime == null) != (endTime == null)) {
            Toast.makeText(this, R.string.schedule_both_required, Toast.LENGTH_SHORT).show()
            return
        }
        val duplicate = dao.getAll().any {
            it.id != editingId && PhoneMatch.matches(number, it.number)
        }
        if (duplicate) {
            binding.tilNumber.error = getString(R.string.duplicate_number)
            binding.editNumber.requestFocus()
            return
        }

        val vip = Vip(
            id = editingId,
            name = name,
            number = number,
            normalizedNumber = PhoneMatch.normalize(number),
            ringtonePath = pickedRingtonePath,
            note = binding.editNote.text?.toString()?.trim()?.ifBlank { null },
            enabled = binding.swEnabled.isChecked,
            vibrateOnly = binding.swVibrateOnly.isChecked,
            startTime = startTime,
            endTime = endTime,
            volumePercent = volumePercent,
            delaySeconds = delaySeconds,
            alertWhenRinging = binding.toggleRingAlso.override(),
            showCard = binding.toggleShowCard.override(),
            boostAlarmVolume = binding.toggleBoost.override(),
            photoPath = pickedPhotoPath
        )

        if (editingId == 0L) {
            dao.insert(vip)
        } else {
            // If the original custom ringtone was swapped out, clean it up.
            val old = existing?.ringtonePath
            if (old != null && old != pickedRingtonePath) RingtoneStore.deleteIfOwned(this, old)
            val oldPhoto = existing?.photoPath
            if (oldPhoto != null && oldPhoto != pickedPhotoPath) PhotoStore.deleteIfOwned(this, oldPhoto)
            dao.update(vip)
        }
        saved = true
        AlarmController.onConfigChanged(this)
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    private companion object {
        const val STATE_PHOTO = "photo"
    }
}
