package net.leviro.ringer.util

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * The app language lives in [Prefs.language]. AppCompat applies it to every activity, sets the
 * right-to-left layout for Arabic and recreates open screens when it changes. Android 13 and
 * newer also store it in the system, which then localizes services and notifications too.
 */
object LocaleHelper {

    /** Call from attachBaseContext: Android 12 and older need the stored language before onCreate. */
    fun beforeCreate(context: Context) {
        if (Build.VERSION.SDK_INT < 33) sync(context)
    }

    /** Call after super.onCreate: Android 13 and newer accept the language only from a created activity. */
    fun afterCreate(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 33) sync(activity)
    }

    /** Saves the choice ("" follows the system) and relocalizes every open screen. */
    fun change(context: Context, language: String) {
        Prefs(context).language = language
        sync(context)
    }

    private fun sync(context: Context) {
        val language = Prefs(context).language
        if (AppCompatDelegate.getApplicationLocales().toLanguageTags() != language) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language))
        }
    }

    /** Localizes a non-activity context (application, service, caller overlay) on every Android version. */
    fun wrap(context: Context): Context {
        val lang = Prefs(context).language
        if (lang.isBlank()) return context // follow system
        val locale = Locale(lang)
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }
}
