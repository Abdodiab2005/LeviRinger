package net.leviro.ringer.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ItemVipBinding
import net.leviro.ringer.db.Vip
import net.leviro.ringer.util.PhotoStore
import java.util.Locale

class VipAdapter(
    private val onClick: (Vip) -> Unit,
    private val onToggle: (Vip, Boolean) -> Unit
) : ListAdapter<Vip, VipAdapter.VH>(DIFF) {

    inner class VH(val b: ItemVipBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemVipBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val vip = getItem(position)
        val context = holder.b.root.context
        val bidi = BidiFormatter.getInstance()

        holder.b.txtAvatar.text = initialsFor(vip.name)
        val paletteIndex = Math.floorMod(vip.name.trim().lowercase(Locale.ROOT).hashCode(), AVATAR_BGS.size)
        val bgColor = ContextCompat.getColor(context, AVATAR_BGS[paletteIndex])
        val fgColor = ContextCompat.getColor(context, AVATAR_FGS[paletteIndex])
        ViewCompat.setBackgroundTintList(holder.b.txtAvatar, ColorStateList.valueOf(bgColor))
        holder.b.txtAvatar.setTextColor(fgColor)
        val photo = PhotoStore.load(vip.photoPath, (AVATAR_DP * context.resources.displayMetrics.density).toInt())
        holder.b.imgAvatar.setImageBitmap(photo)
        holder.b.imgAvatar.visibility = if (photo != null) View.VISIBLE else View.GONE

        holder.b.txtName.text = vip.name
        holder.b.txtNumber.text = bidi.unicodeWrap(vip.number, TextDirectionHeuristicsCompat.LTR)

        val details = detailsLine(context, bidi, vip)
        holder.b.txtDetails.text = details
        holder.b.txtDetails.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE

        holder.b.contentGroup.alpha = if (vip.enabled) 1f else 0.55f

        val sw = holder.b.swEnabled
        sw.setOnCheckedChangeListener(null)
        if (sw.isChecked != vip.enabled) sw.isChecked = vip.enabled
        sw.contentDescription = vip.name
        sw.setOnCheckedChangeListener { _, checked -> onToggle(vip, checked) }

        holder.b.root.setOnClickListener { onClick(vip) }
    }

    /** Single summary line for vibrate-only, custom volume, custom delay, and per-contact time window. */
    private fun detailsLine(context: Context, bidi: BidiFormatter, vip: Vip): String {
        val parts = ArrayList<String>()
        if (vip.vibrateOnly) parts.add(context.getString(R.string.item_vibrate_only))
        vip.volumePercent?.let {
            val formatted = context.getString(R.string.item_volume_fmt, it)
            parts.add(formatted)
        }
        vip.delaySeconds?.let {
            val formatted = context.getString(R.string.item_delay_fmt, it)
            parts.add(formatted)
        }
        if (vip.startTime != null && vip.endTime != null) {
            val startLtr = bidi.unicodeWrap(vip.startTime, TextDirectionHeuristicsCompat.LTR)
            val endLtr = bidi.unicodeWrap(vip.endTime, TextDirectionHeuristicsCompat.LTR)
            parts.add(context.getString(R.string.item_window_fmt, startLtr, endLtr))
        }
        return parts.joinToString(" · ")
    }

    private companion object {
        /** Matches the 40dp avatar in item_vip.xml. */
        const val AVATAR_DP = 40
        val AVATAR_BGS = intArrayOf(
            R.color.avatar_bg_1,
            R.color.avatar_bg_2,
            R.color.avatar_bg_3,
            R.color.avatar_bg_4,
            R.color.avatar_bg_5,
            R.color.avatar_bg_6
        )

        val AVATAR_FGS = intArrayOf(
            R.color.avatar_fg_1,
            R.color.avatar_fg_2,
            R.color.avatar_fg_3,
            R.color.avatar_fg_4,
            R.color.avatar_fg_5,
            R.color.avatar_fg_6
        )

        val DIFF = object : DiffUtil.ItemCallback<Vip>() {
            override fun areItemsTheSame(oldItem: Vip, newItem: Vip) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: Vip, newItem: Vip) = oldItem == newItem
        }

        /**
         * Extracts up to 2 initials from [name], supporting Latin and Arabic scripts.
         * Arabic initials are separated by ZWNJ so adjacent letters remain distinct instead of joining.
         */
        fun initialsFor(name: String): String {
            val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return "?"
            val cps = ArrayList<Int>(2)
            for (word in words) {
                val cp = firstLetterOrDigit(word) ?: continue
                cps.add(cp)
                if (cps.size == 2) break
            }
            if (cps.isEmpty()) return "?"
            val first = String(Character.toChars(cps[0])).uppercase(Locale.getDefault())
            if (cps.size == 1) return first
            val second = String(Character.toChars(cps[1])).uppercase(Locale.getDefault())
            val needsBreak = isArabic(cps[0]) || isArabic(cps[1])
            return if (needsBreak) "$first\u200C$second" else "$first$second"
        }

        private fun firstLetterOrDigit(word: String): Int? {
            var i = 0
            while (i < word.length) {
                val cp = word.codePointAt(i)
                if (Character.isLetterOrDigit(cp)) return cp
                i += Character.charCount(cp)
            }
            return null
        }

        private fun isArabic(codePoint: Int): Boolean =
            Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.ARABIC
    }
}
