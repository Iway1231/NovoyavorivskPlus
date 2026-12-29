package com.iway1231.novoyavorivskplus

import android.app.Notification
import android.content.Context
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.StringRes

/** What a notification is about; decides the icon and the colours of its card. */
internal enum class OutageKind(val icon: Int, val accent: Int, val collapsed: Int, val expanded: Int) {
    POWER(R.drawable.ic_bolt, 0xFFFFD60A.toInt(), R.layout.card_power_collapsed, R.layout.card_power_expanded),
    WATER(R.drawable.ic_drop, 0xFF2F9BFF.toInt(), R.layout.card_water_collapsed, R.layout.card_water_expanded)
}

/**
 * Shows the texts on a coloured card: light in the light theme of the phone, black in the dark one.
 * Android itself draws the frame around it, and its colour cannot be changed.
 * With [millisLeft] the phone counts down to the start or the end of an outage, and then the notification goes away.
 */
internal fun Notification.Builder.setCard(
    context: Context,
    kind: OutageKind,
    title: String,
    text: String,
    shortText: String = text,
    millisLeft: Long? = null,
    @StringRes countdown: Int = R.string.until_outage
): Notification.Builder {
    // The colours are named in the layouts, so they follow the theme also when it changes later.
    fun card(layout: Int, body: String) = RemoteViews(context.packageName, layout).apply {
        setTextViewText(R.id.card_title, title)
        setTextViewText(R.id.card_text, body)
        if (millisLeft == null) {
            setViewVisibility(R.id.card_countdown, View.GONE)
            // Two lines leave room for larger text than three do.
            if (layout == kind.collapsed) {
                setTextViewTextSize(R.id.card_title, TypedValue.COMPLEX_UNIT_DIP, 14f)
                setTextViewTextSize(R.id.card_text, TypedValue.COMPLEX_UNIT_DIP, 13f)
            }
        } else {
            setChronometer(R.id.card_countdown, SystemClock.elapsedRealtime() + millisLeft, context.strings.get(countdown, "%s"), true)
        }
    }
    millisLeft?.let { setTimeoutAfter(it) }
    return setSmallIcon(kind.icon)
        .setColor(kind.accent)
        // Watches and screen readers take the texts from here.
        .setContentTitle(title)
        .setContentText(shortText)
        .setStyle(Notification.DecoratedCustomViewStyle())
        .setCustomContentView(card(kind.collapsed, shortText))
        .setCustomBigContentView(card(kind.expanded, text))
}
