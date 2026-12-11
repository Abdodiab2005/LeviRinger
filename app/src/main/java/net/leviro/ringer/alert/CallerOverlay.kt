package net.leviro.ringer.alert

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import net.leviro.ringer.R
import net.leviro.ringer.databinding.ViewCallerCardBinding
import net.leviro.ringer.util.AlarmController
import net.leviro.ringer.util.LocaleHelper
import net.leviro.ringer.util.Prefs
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Owned by AlarmService. All window operations run on the controller's main looper. */
internal class CallerOverlay(private val service: Service) {
    private val displays by lazy { service.getSystemService(DisplayManager::class.java) }
    private val windowManager by lazy {
        val context = if (Build.VERSION.SDK_INT >= 30) {
            service.createDisplayContext(displays.getDisplay(Display.DEFAULT_DISPLAY))
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else {
            service
        }
        context.getSystemService(WindowManager::class.java)
    }
    private var attachedCard: CallerCard? = null
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) attachedCard?.relayout()
        }

        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    fun show(call: AlarmController.CallAlert): Boolean {
        hide()
        val themed = ContextThemeWrapper(LocaleHelper.wrap(service), R.style.Theme_LeviRinger_Caller)
        val binding = ViewCallerCardBinding.inflate(LayoutInflater.from(themed))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // Keeps the card over a call screen that covers the lock screen after the phone locks.
                @Suppress("DEPRECATION") WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT
        )
        val card = CallerCard(binding, windowManager, dismiss = ::hide) { placement ->
            placement.applyTo(params)
            if (binding.root.isAttachedToWindow) {
                changeWindow("move") { windowManager.updateViewLayout(binding.root, params) }
            }
        }
        card.bind(call.name, call.number, call.note, playing = true)
        binding.btnStop.setOnClickListener { AlarmController.stopGeneration(themed, call.generation) }
        card.relayout()
        if (!changeWindow("add") { windowManager.addView(card.view, params) }) return false
        attachedCard = card
        displays.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        card.animateIn()
        return true
    }

    fun hide() {
        val card = attachedCard ?: return
        attachedCard = null
        displays.unregisterDisplayListener(displayListener)
        card.stopAnimations()
        changeWindow("remove") { windowManager.removeViewImmediate(card.view) }
    }

    private inline fun changeWindow(action: String, change: () -> Unit): Boolean {
        try {
            change()
            return true
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "Caller overlay $action failed", e)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Caller overlay $action failed", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Caller overlay $action denied", e)
        }
        return false
    }

    private companion object { const val TAG = "LeviroRinger" }
}

internal data class CallerCardPlacement(val width: Int, val height: Int, val x: Int, val y: Int) {
    fun applyTo(params: WindowManager.LayoutParams) {
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.width = width
        params.height = height
        params.x = x
        params.y = y
        if (Build.VERSION.SDK_INT >= 30) params.fitInsetsTypes = 0
    }
}

/** Shared content, positioning and gestures for the overlay and the fallback window. */
internal class CallerCard(
    private val binding: ViewCallerCardBinding,
    private val windowManager: WindowManager,
    dismiss: () -> Unit,
    private val place: (CallerCardPlacement) -> Unit
) {
    val view: View get() = binding.root
    private val context = binding.root.context
    private val prefs = Prefs(context)
    private var topFraction = prefs.callerCardTopFraction
    private var displayWidth = 0
    private var displayHeight = 0
    private var minTop = 0
    private var maxTop = 0
    private var placement: CallerCardPlacement? = null
    private var legacyInsets: WindowInsetsCompat? = null
    private var legacyLeftGestureInset = 0
    private var legacyRightGestureInset = 0
    private var pulse: ValueAnimator? = null
    private var playing = false
    private var visible = false

    init {
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        view.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        binding.callerHeader.background = GradientDrawable(
            if (rtl) GradientDrawable.Orientation.RIGHT_LEFT else GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(context.getColor(R.color.caller_gradient_start), context.getColor(R.color.caller_gradient_end))
        )
        binding.btnClose.setOnClickListener { dismiss() }
        installGestures(dismiss)
        if (Build.VERSION.SDK_INT < 30) {
            ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
                // Android 10 reports overlap with this window. Keep the recovered display
                // inset after the card moves away from the gesture area.
                placement?.let { current ->
                    val gestures = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
                    val left = (displayWidth - current.width) / 2 + current.x
                    val right = displayWidth - left - current.width
                    if (gestures.left > 0) legacyLeftGestureInset = maxOf(legacyLeftGestureInset, left + gestures.left)
                    if (gestures.right > 0) legacyRightGestureInset = maxOf(legacyRightGestureInset, right + gestures.right)
                }
                legacyInsets = insets
                relayout()
                insets
            }
        }
    }

    fun bind(name: String, number: String, note: String?, playing: Boolean) {
        val isolatedNumber = "\u2066$number\u2069"
        binding.txtName.text = when {
            name.isNotBlank() -> name
            number.isNotBlank() -> isolatedNumber
            else -> context.getString(R.string.unknown_caller)
        }
        binding.txtInitials.text = name.trim().split(WORD_BREAK, limit = 3).take(2)
            .mapNotNull { word -> INITIAL.find(word)?.value }
            .joinToString("") { String(Character.toChars(Character.toUpperCase(it.codePointAt(0)))) }
            .ifEmpty { "?" }
        binding.txtNumber.text = isolatedNumber
        binding.txtNumber.isVisible = name.isNotBlank() && number.isNotBlank()
        binding.txtNote.text = note
        binding.txtNote.isVisible = !note.isNullOrBlank()
        setPlaying(playing)
    }

    fun setPlaying(playing: Boolean) {
        this.playing = playing
        binding.txtAlertStatus.setText(if (playing) R.string.caller_playing else R.string.caller_waiting)
        updatePulse()
    }

    @Suppress("DEPRECATION")
    fun relayout() {
        val width: Int
        val height: Int
        val insets: WindowInsetsCompat?
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            width = metrics.bounds.width()
            height = metrics.bounds.height()
            insets = WindowInsetsCompat.toWindowInsetsCompat(metrics.windowInsets)
        } else {
            val metrics = DisplayMetrics()
            windowManager.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels
            height = metrics.heightPixels
            if (width != displayWidth || height != displayHeight) {
                legacyInsets = null
                legacyLeftGestureInset = 0
                legacyRightGestureInset = 0
            }
            insets = legacyInsets
        }
        val safeTypes = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val safe = insets?.getInsetsIgnoringVisibility(if (Build.VERSION.SDK_INT >= 30) {
            safeTypes or WindowInsetsCompat.Type.systemGestures()
        } else {
            safeTypes
        })
        val left = maxOf(dp(12), safe?.left ?: 0, legacyLeftGestureInset)
        val right = maxOf(dp(12), safe?.right ?: 0, legacyRightGestureInset)
        val cardWidth = minOf(dp(420), (width - left - right).coerceAtLeast(1))
        displayWidth = width
        displayHeight = height
        minTop = maxOf(ceil(height * 0.12).toInt(), safe?.top ?: 0)
        val bottom = minOf((height * 0.72).toInt(), height - (safe?.bottom ?: 0))
        val maxHeight = (bottom - minTop).coerceAtLeast(1)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
        )
        val cardHeight = view.measuredHeight
        maxTop = minTop + maxHeight - cardHeight
        updatePlacement(CallerCardPlacement(cardWidth, cardHeight, (left - right) / 2,
            (topFraction * height).roundToInt().coerceIn(minTop, maxTop)))
    }

    private fun updatePlacement(next: CallerCardPlacement) {
        if (placement == next) return
        placement = next
        place(next)
    }

    // The listeners recognize movement only. Close and Stop are accessible click targets.
    @SuppressLint("ClickableViewAccessibility")
    private fun installGestures(dismiss: () -> Unit) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startTop = 0
        var gesture = Gesture.UNDECIDED
        val listener = View.OnTouchListener { target, event ->
            val current = placement ?: return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // On short screens the header strip still drags, and the rest can scroll.
                    if (target !== binding.dragHandle && (binding.cardScroll.canScrollVertically(1) ||
                            binding.cardScroll.canScrollVertically(-1))) return@OnTouchListener false
                    target.parent.requestDisallowInterceptTouchEvent(true)
                    downX = event.rawX
                    downY = event.rawY
                    startTop = current.y
                    gesture = Gesture.UNDECIDED
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (gesture == Gesture.UNDECIDED && maxOf(abs(dx), abs(dy)) > touchSlop) {
                        gesture = if (abs(dy) >= abs(dx)) Gesture.DRAG else Gesture.SWIPE
                    }
                    if (gesture == Gesture.DRAG) {
                        val y = (startTop + dy.roundToInt()).coerceIn(minTop, maxTop)
                        topFraction = y.toFloat() / displayHeight
                        updatePlacement(current.copy(y = y))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (gesture == Gesture.DRAG) prefs.callerCardTopFraction = topFraction
                    val swiped = gesture == Gesture.SWIPE && event.actionMasked == MotionEvent.ACTION_UP &&
                        abs(event.rawX - downX) >= maxOf(dp(48), current.width / 4)
                    gesture = Gesture.ENDED
                    if (swiped) dismiss()
                }
            }
            true
        }
        binding.dragHandle.setOnTouchListener(listener)
        binding.cardContent.setOnTouchListener(listener)
    }

    fun animateIn() {
        visible = true
        if (ValueAnimator.areAnimatorsEnabled()) {
            view.alpha = 0f
            view.translationY = dp(8).toFloat()
            view.animate().alpha(1f).translationY(0f).setDuration(160L).start()
        }
        updatePulse()
    }

    fun stopAnimations() {
        visible = false
        view.animate().cancel()
        view.alpha = 1f
        view.translationY = 0f
        updatePulse()
    }

    private fun updatePulse() {
        if (visible && playing && ValueAnimator.areAnimatorsEnabled()) {
            if (pulse != null) return
            pulse = ValueAnimator.ofFloat(1f, 1.16f).apply {
                duration = 650L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener {
                    val scale = it.animatedValue as Float
                    binding.imgRing.scaleX = scale
                    binding.imgRing.scaleY = scale
                }
                start()
            }
        } else {
            pulse?.cancel()
            pulse = null
            binding.imgRing.scaleX = 1f
            binding.imgRing.scaleY = 1f
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private enum class Gesture { UNDECIDED, DRAG, SWIPE, ENDED }

    private companion object {
        val WORD_BREAK = Regex("[\\s\\p{Z}]+")
        val INITIAL = Regex("\\p{L}")
    }
}
