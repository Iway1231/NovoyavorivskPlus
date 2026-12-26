package com.iway1231.novoyavorivskplus

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

/**
 * Google Play updates the app itself and does not allow another way, so this
 * build never looks for new versions. The GitHub build has the real check.
 */
@Suppress("UNUSED_PARAMETER")
internal object AppUpdate {
    fun check(preferences: SharedPreferences) = Unit
    fun versionToOffer(context: Context, preferences: SharedPreferences): String? = null
    fun hide(context: Context, preferences: SharedPreferences, version: String) = Unit
    fun notifyOnce(context: Context, preferences: SharedPreferences) = Unit
    fun releasePageIntent(): Intent? = null
}
