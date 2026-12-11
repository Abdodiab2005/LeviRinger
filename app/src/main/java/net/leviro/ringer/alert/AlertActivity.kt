package net.leviro.ringer.alert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ActivityAlertBinding
import net.leviro.ringer.util.AlarmController
import net.leviro.ringer.util.Const
import net.leviro.ringer.util.LocaleHelper

/** A small non-modal card leaves the system's Answer and Decline controls usable. */
class AlertActivity : AppCompatActivity() {
    private lateinit var card: CallerCard
    private var generation = -1L
    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Const.ACTION_STOP_ALERT &&
                intent.getLongExtra(Const.EXTRA_GENERATION, -1) == generation) finish()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        LocaleHelper.beforeCreate(newBase)
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocaleHelper.afterCreate(this)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setVolumeControlStream(AudioManager.STREAM_ALARM)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val themed = ContextThemeWrapper(this, R.style.Theme_LeviRinger_Caller)
        val binding = ActivityAlertBinding.inflate(layoutInflater.cloneInContext(themed))
        setContentView(binding.root)
        card = CallerCard(binding.callerCard, windowManager, dismiss = ::finish) { placement ->
            window.attributes = window.attributes.apply { placement.applyTo(this) }
        }
        binding.callerCard.btnStop.setOnClickListener { stopAlert() }
        showCaller()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showCaller()
    }

    private fun showCaller() {
        generation = intent.getLongExtra(Const.EXTRA_GENERATION, -1)
        card.bind(
            intent.getStringExtra(Const.EXTRA_NAME).orEmpty(),
            intent.getStringExtra(Const.EXTRA_NUMBER).orEmpty(),
            intent.getStringExtra(Const.EXTRA_NOTE),
            intent.getStringExtra(Const.EXTRA_PHOTO),
            playing = AlarmController.playbackAllowed(generation)
        )
        card.relayout()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, stopReceiver, IntentFilter(Const.ACTION_STOP_ALERT),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        card.animateIn()
    }

    override fun onPostResume() {
        super.onPostResume()
        Log.i(TAG, "generation=$generation card resumed")
        if (AlarmController.resumeFromCard(this, generation)) {
            card.setPlaying(AlarmController.playbackAllowed(generation))
        } else {
            finish()
        }
    }

    override fun onStop() {
        card.stopAnimations()
        unregisterReceiver(stopReceiver)
        super.onStop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode in intArrayOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE)) {
            Log.i(TAG, "generation=$generation card key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action}")
            if (event.action == KeyEvent.ACTION_DOWN) stopAlert()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun stopAlert() {
        AlarmController.stopGeneration(this, generation)
        finish()
    }

    private companion object { const val TAG = "LeviroRinger" }
}
