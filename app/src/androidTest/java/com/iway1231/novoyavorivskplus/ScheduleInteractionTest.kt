package com.iway1231.novoyavorivskplus

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

class ScheduleInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun offlineAndRecoveryWithLongLabel() {
        val state = mutableStateOf("offline")
        val longName = "Житловий масив Новояворівської територіальної громади група 2.2"
        compose.setUkrainianContent {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Text(longName)
                Button(onClick = { state.value = "fresh" }) { Text("Повторити") }
                val section = if (state.value == "fresh") scheduleSection("2.2") else scheduleSection("2.2", status = null)
                ServiceCard(section, true, FIXTURE_DAY)
            }
        }
        compose.onNodeWithText(longName).assertExists()
        compose.onNodeWithText("Немає актуального графіка").performScrollTo().assertExists()
        compose.onNodeWithText("Повторити").performScrollTo().performClick()
        compose.onNodeWithText("Зараз є відключення").performScrollTo().assertExists()
        compose.onNodeWithText("14:00–18:00").performScrollTo().assertExists()
    }

    @Test fun selectGroupsAndHandleMissingIntervals() {
        val group = mutableStateOf("2.2")
        compose.setUkrainianContent {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                listOf("2.2", "4.1", "6.1", "long", "missing").forEach { id ->
                    Button(onClick = { group.value = id }) { Text("Група $id") }
                }
                ServiceCard(scheduleSection(group.value), true, FIXTURE_DAY)
            }
        }
        compose.onNodeWithText("14:00–18:00").assertExists()
        compose.onNodeWithText("Група 4.1").performScrollTo().performClick()
        compose.onNodeWithText("18:00–22:00").performScrollTo().assertExists()
        compose.onNodeWithText("14:00–18:00").assertDoesNotExist()
        compose.onNodeWithText("Група 6.1").performScrollTo().performClick()
        compose.onNodeWithText("На цей день відключень не заплановано").performScrollTo().assertExists()
        compose.onNodeWithText("Група long").performScrollTo().performClick()
        compose.onNodeWithText("Група missing").performScrollTo().performClick()
        compose.onNodeWithText("Графік для цієї адреси невідомий").performScrollTo().assertExists()
        compose.onNodeWithText("Є").assertDoesNotExist()
    }
}
