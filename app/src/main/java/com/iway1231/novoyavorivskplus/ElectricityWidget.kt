package com.iway1231.novoyavorivskplus

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Home screen widget with the electricity of one saved address. It only reads
 * the cache: [BackgroundRefreshReceiver] and the app load the data and then
 * call [updateAll].
 */
class ElectricityWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REDRAW) updateAll(context) else super.onReceive(context, intent)
    }

    override fun onEnabled(context: Context) = BackgroundRefreshReceiver.schedule(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAll(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        updateAll(context)

    override fun onDeleted(context: Context, ids: IntArray) {
        val editor = settings(context).edit()
        ids.forEach { editor.remove(addressKey(it)) }
        editor.apply()
    }

    override fun onDisabled(context: Context) = alarmManager(context).cancel(redrawIntent(context))

    /** The settings are restored from the backup, but the widgets get new ids. */
    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) {
        val preferences = settings(context)
        val chosen = oldIds.map { preferences.getString(addressKey(it), null) }
        val editor = preferences.edit()
        oldIds.forEach { editor.remove(addressKey(it)) }
        newIds.zip(chosen).forEach { (id, address) -> address?.let { editor.putString(addressKey(id), it) } }
        editor.apply()
    }

    companion object {
        private const val ACTION_REDRAW = "com.iway1231.novoyavorivskplus.REDRAW_WIDGET"
        // Android 12+ makes a shorter window this long anyway.
        private const val REDRAW_WINDOW_MS = 10 * 60 * 1000L
        private const val NAME_MIN_HEIGHT_DP = 72
        private const val UPDATED_MIN_HEIGHT_DP = 100
        private const val ICON_MIN_WIDTH_DP = 160
        private const val LARGE_MIN_WIDTH_DP = 130
        private const val LARGE_MIN_HEIGHT_DP = 148

        internal fun settings(context: Context): SharedPreferences =
            context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        private fun addressKey(widgetId: Int) = "widget_address_$widgetId"

        internal fun chooseAddress(context: Context, widgetId: Int, location: SavedLocation) {
            settings(context).edit().putString(addressKey(widgetId), location.address).apply()
            updateAll(context)
        }

        /** Draws every widget from the cache and plans the next redraw. */
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ElectricityWidget::class.java))
            if (ids.isEmpty()) return
            val preferences = settings(context)
            val strings = context.inAppLanguage().strings
            val locations = loadSavedLocations(preferences)
            val now = LocalDateTime.now(KYIV_ZONE)
            val validUntil = ids.map { id ->
                val chosen = preferences.getString(addressKey(id), null)
                // Another address must not silently take the place of a removed one.
                val location = if (chosen == null) locations.firstOrNull() else locations.firstOrNull { it.address == chosen }
                if (location == null) {
                    manager.updateAppWidget(id, noAddressViews(context, strings, id, hasAddresses = locations.isNotEmpty()))
                    null
                } else {
                    val state = locationState(strings, preferences, location, now)
                    val updated = updatedText(strings, preferences, location, now)
                    manager.updateAppWidget(id, sizedViews(
                        context, manager.getAppWidgetOptions(id),
                        compact = { width, height -> compactViews(context, strings, location, state, updated, width, height) },
                        large = { largeViews(context, strings, location, state, updated) }
                    ))
                    state.validUntil
                }
            }.filterNotNull().minOrNull()
            if (validUntil == null) alarmManager(context).cancel(redrawIntent(context))
            else planRedraw(context, validUntil.atZone(KYIV_ZONE).toInstant().toEpochMilli())
        }

        /**
         * Android 12+ allows an exact alarm only with the permission offered in
         * the menu, or to apps free of battery optimization, which the app asks
         * for at its first start.
         * The alarm does not wake the phone: nobody looks at the widget while it sleeps.
         */
        @SuppressLint("ScheduleExactAlarm", "MissingPermission")
        private fun planRedraw(context: Context, atMillis: Long) {
            val alarm = alarmManager(context)
            try {
                alarm.setExact(AlarmManager.RTC, atMillis, redrawIntent(context))
            } catch (_: SecurityException) {
                alarm.setWindow(AlarmManager.RTC, atMillis, REDRAW_WINDOW_MS, redrawIntent(context))
            }
        }

        private fun locationState(strings: Strings, preferences: SharedPreferences, location: SavedLocation, now: LocalDateTime): WidgetState {
            val home = cachedJson(preferences, "cache_home_${homeCacheId(location.groupId, location.address)}")
            val card = electricitySection(home)?.let {
                addressSpecificElectricity(strings, it, cachedJson(preferences, "cache_power"), location.address, location.groupId, now)
            }
            return widgetState(card, now)
        }

        /** Android 12+ picks the view by the real size, older versions report the portrait size. */
        private fun sizedViews(
            context: Context, options: Bundle, compact: (width: Int, height: Int) -> RemoteViews, large: () -> RemoteViews
        ): RemoteViews {
            // A larger font needs more room for the same lines.
            val largeHeight = (LARGE_MIN_HEIGHT_DP * context.resources.configuration.fontScale.coerceAtLeast(1f)).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val widths = listOf(1, ICON_MIN_WIDTH_DP)
                val heights = listOf(1, NAME_MIN_HEIGHT_DP, UPDATED_MIN_HEIGHT_DP)
                val views = widths.flatMap { width ->
                    heights.map { height -> SizeF(width.toFloat(), height.toFloat()) to compact(width, height) }
                }
                return RemoteViews(views.toMap() + (SizeF(LARGE_MIN_WIDTH_DP.toFloat(), largeHeight.toFloat()) to large()))
            }
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: ICON_MIN_WIDTH_DP
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: NAME_MIN_HEIGHT_DP
            return if (width >= LARGE_MIN_WIDTH_DP && height >= largeHeight) large() else compact(width, height)
        }

        private fun compactViews(
            context: Context, strings: Strings, location: SavedLocation, state: WidgetState, updated: String?, width: Int, height: Int
        ): RemoteViews = RemoteViews(context.packageName, R.layout.widget_electricity).apply {
            setTextViewText(R.id.widget_name, strings.displayAddress(location.nickname))
            setTextViewText(R.id.widget_title, strings.get(titleOf(state.state)))
            setThemedTextColor(context, R.id.widget_title, colorOf(state.state))
            setTextViewText(R.id.widget_detail, forecastText(strings, state.forecast))
            setTextViewText(R.id.widget_updated, updated)
            setImageViewResource(R.id.widget_icon, iconOf(state.state))
            setViewVisibility(R.id.widget_icon, visibleIf(width >= ICON_MIN_WIDTH_DP))
            setViewVisibility(R.id.widget_name, visibleIf(height >= NAME_MIN_HEIGHT_DP))
            setViewVisibility(R.id.widget_updated, visibleIf(updated != null && height >= UPDATED_MIN_HEIGHT_DP))
            setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
        }

        /** The hours now and the hours after them, one under the other. */
        private fun largeViews(
            context: Context, strings: Strings, location: SavedLocation, state: WidgetState, updated: String?
        ): RemoteViews = RemoteViews(context.packageName, R.layout.widget_electricity_large).apply {
            val texts = largeTexts(strings, state)
            setImageViewResource(R.id.widget_icon, iconOf(state.state))
            setTextViewText(R.id.widget_name, strings.displayAddress(location.nickname))
            setTextViewText(R.id.widget_updated, updated)
            setViewVisibility(R.id.widget_updated, visibleIf(updated != null))
            setTextViewText(R.id.widget_now, texts.now)
            setThemedTextColor(context, R.id.widget_now, colorOf(state.state))
            setTextViewText(R.id.widget_now_text, texts.nowText)
            setTextViewText(R.id.widget_next, texts.next)
            setViewVisibility(R.id.widget_next, visibleIf(texts.next != null))
            setThemedTextColor(context, R.id.widget_next, colorOf(state.periods.last().state))
            setTextViewText(R.id.widget_next_text, texts.nextText)
            setViewVisibility(R.id.widget_next_text, visibleIf(texts.nextText != null))
            setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
        }

        internal data class LargeTexts(val now: String, val nowText: String, val next: String?, val nextText: String?)

        internal fun largeTexts(strings: Strings, state: WidgetState): LargeTexts {
            val now = state.periods.first()
            val next = state.periods.getOrNull(1)
            val title = strings.get(titleOf(now.state))
            val forecast = forecastText(strings, state.forecast)
            return LargeTexts(
                now = now.hours?.let(::hoursText) ?: title,
                nowText = when {
                    now.hours != null -> title
                    // The hours of the next outage have a line of their own.
                    next != null -> strings.get(R.string.widget_no_state_now)
                    else -> forecast
                },
                next = next?.hours?.let(::hoursText),
                nextText = when {
                    next == null -> forecast.takeIf { now.hours != null }
                    next.state == ElectricityState.ON -> strings.get(R.string.power_expected)
                    else -> strings.get(if (next.isTomorrow) R.string.widget_outage_tomorrow else R.string.widget_outage)
                }
            )
        }

        private fun hoursText(hours: Pair<Int, Int>) = "${minuteText(hours.first)} – ${minuteText(hours.second)}"

        private fun titleOf(state: ElectricityState) = when (state) {
            ElectricityState.ON -> R.string.power_expected
            ElectricityState.OFF -> R.string.outage_now
            ElectricityState.UNKNOWN -> R.string.widget_unknown
        }

        private fun colorOf(state: ElectricityState) = when (state) {
            ElectricityState.ON -> R.color.widget_on
            ElectricityState.OFF -> R.color.widget_off
            ElectricityState.UNKNOWN -> R.color.widget_muted
        }

        private fun iconOf(state: ElectricityState) = when (state) {
            ElectricityState.ON -> R.drawable.ic_widget_on
            ElectricityState.OFF -> R.drawable.ic_widget_off
            ElectricityState.UNKNOWN -> R.drawable.ic_widget_unknown
        }

        private fun noAddressViews(context: Context, strings: Strings, widgetId: Int, hasAddresses: Boolean): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_electricity).apply {
                setTextViewText(R.id.widget_title, strings.get(R.string.widget_no_address))
                // The home screen reuses the old view with the colour of its last state.
                setThemedTextColor(context, R.id.widget_title, R.color.widget_text)
                setTextViewText(
                    R.id.widget_detail,
                    strings.get(if (hasAddresses) R.string.widget_choose_address else R.string.widget_add_address)
                )
                setImageViewResource(R.id.widget_icon, R.drawable.ic_widget_unknown)
                setViewVisibility(R.id.widget_name, View.GONE)
                setViewVisibility(R.id.widget_updated, View.GONE)
                setOnClickPendingIntent(
                    R.id.widget_root,
                    if (hasAddresses) chooseAddressIntent(context, widgetId) else openAppIntent(context)
                )
            }

        internal fun forecastText(strings: Strings, forecast: WidgetForecast): String = when (forecast) {
            is WidgetForecast.OffUntil -> strings.get(
                if (forecast.isFinal) R.string.widget_off_until else R.string.widget_off_at_least_until,
                minuteText(forecast.minute)
            )
            WidgetForecast.OffWithoutEnd -> strings.get(R.string.widget_off_without_end)
            is WidgetForecast.NextOutage -> strings.get(
                if (forecast.isTomorrow) R.string.widget_next_outage_tomorrow else R.string.widget_next_outage,
                minuteText(forecast.from), minuteText(forecast.to)
            )
            WidgetForecast.NoMoreToday -> strings.get(R.string.widget_no_more_today)
            WidgetForecast.Incomplete -> strings.get(R.string.widget_incomplete)
            WidgetForecast.NoSchedule -> strings.get(R.string.widget_no_schedule)
        }

        /** Naftogaz hours come from the general status, Lvivoblenergo ones from the address itself. */
        private fun updatedText(
            strings: Strings, preferences: SharedPreferences, location: SavedLocation, now: LocalDateTime
        ): String? {
            val key = if (location.isLoe) "cache_home_time_${homeCacheId(location.groupId, location.address)}" else "cache_power_time"
            val millis = preferences.getLong(key, 0L).takeIf { it > 0L } ?: return null
            val time = Instant.ofEpochMilli(millis).atZone(KYIV_ZONE).toLocalDateTime()
            val clock = time.format(DateTimeFormatter.ofPattern("HH:mm"))
            return when (time.toLocalDate()) {
                now.toLocalDate() -> strings.get(R.string.widget_updated, clock)
                now.toLocalDate().minusDays(1) -> strings.get(R.string.widget_updated_yesterday, clock)
                else -> strings.get(R.string.widget_updated_on, time.format(DateTimeFormatter.ofPattern("dd.MM")), clock)
            }
        }

        /** Android 12+ takes the colour again when the phone changes between light and dark. */
        private fun RemoteViews.setThemedTextColor(context: Context, viewId: Int, color: Int) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setColor(viewId, "setTextColor", color)
            else setTextColor(viewId, context.getColor(color))
        }

        private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE

        private fun alarmManager(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        private fun redrawIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 7201, Intent(context, ElectricityWidget::class.java).setAction(ACTION_REDRAW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 7202,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun chooseAddressIntent(context: Context, widgetId: Int): PendingIntent = PendingIntent.getActivity(
            context, 7203,
            Intent(context, ElectricityWidgetSettingsActivity::class.java)
                // The address of the intent keeps the widgets apart: extras do not.
                .setData(Uri.parse("widget:$widgetId"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
