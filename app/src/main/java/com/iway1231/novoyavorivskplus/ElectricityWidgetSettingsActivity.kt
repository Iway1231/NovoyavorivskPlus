package com.iway1231.novoyavorivskplus

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle

/** Asks which saved address a widget shows. With one address or none there is nothing to ask. */
class ElectricityWidgetSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Leaving without a choice must not add the widget.
        setResult(RESULT_CANCELED, resultFor(widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()

        val locations = loadSavedLocations(ElectricityWidget.settings(this))
        if (locations.size < 2) return finishWith(widgetId, locations.firstOrNull())
        val strings = inAppLanguage().strings
        AlertDialog.Builder(this)
            .setTitle(strings.get(R.string.widget_settings_title))
            .setItems(locations.map { strings.displayAddress(it.nickname) }.toTypedArray()) { _, index -> finishWith(widgetId, locations[index]) }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun finishWith(widgetId: Int, location: SavedLocation?) {
        if (location != null) ElectricityWidget.chooseAddress(this, widgetId, location)
        else ElectricityWidget.updateAll(this)
        setResult(RESULT_OK, resultFor(widgetId))
        finish()
    }

    private fun resultFor(widgetId: Int) = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
}
