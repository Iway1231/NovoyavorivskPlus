package com.iway1231.novoyavorivskplus

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

private const val STATUS_FIXTURE = """{"type":"GROUP_SCHEDULE","date":"2026-10-17","groups":{"2.2":{"status":"OFF","outages":["14:00-18:00"]},"4.1":{"status":"OFF","outages":["18:00-22:00"]},"6.1":{"status":"ON","outages":[]},"long":{"status":"UNKNOWN","outages":["invalid","25:00-26:00"]}}}"""

internal val FIXTURE_DAY: LocalDate = LocalDate.of(2026, 10, 17)

private fun ukrainianContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext
    .createConfigurationContext(languageConfiguration(AppLanguage.UKRAINIAN))

/** The tests look for Ukrainian texts, whatever language the phone uses. */
internal fun ComposeContentTestRule.setUkrainianContent(content: @Composable () -> Unit) {
    val context = ukrainianContext()
    setContent { CompositionLocalProvider(LocalContext provides context, content = content) }
}

/** The card of a saved address of the group, on 17 October 2026 by default. */
internal fun scheduleSection(group: String, hour: Int = 15, day: Int = 17, status: String? = STATUS_FIXTURE): JsonObject =
    addressSpecificElectricity(
        ukrainianContext().strings,
        JsonParser.parseString("""{"id":"electricity","label":"Електроенергія"}""").asJsonObject,
        status?.let { JsonParser.parseString(it).asJsonObject },
        "Новояворівськ, Зелена, буд. 3", group, LocalDateTime.of(2026, 10, day, hour, 0)
    )

class ScheduleCardTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cardFollowsTheScheduleOfItsGroup() {
        val current = mutableStateOf(scheduleSection("2.2"))
        compose.setUkrainianContent { ServiceCard(current.value, darkTheme = true, today = FIXTURE_DAY) }
        compose.onNodeWithText("Зараз є відключення").assertExists()
        compose.onNodeWithText("14:00–18:00").assertExists()
        compose.runOnIdle { current.value = scheduleSection("4.1") }
        compose.onNodeWithText("Наступне відключення: 18:00–22:00").assertExists()
        compose.onNodeWithText("Є", substring = false).assertExists()
    }

    @Test fun oldOrMissingScheduleDoesNotConfirmPower() {
        val current = mutableStateOf(scheduleSection("2.2", day = 18))
        compose.setUkrainianContent { ServiceCard(current.value, darkTheme = true) }
        compose.onNodeWithText("Поточний стан не підтверджено").assertExists()
        compose.onNodeWithText("Є", substring = false).assertDoesNotExist()
        compose.runOnIdle { current.value = scheduleSection("2.2", status = null) }
        compose.onNodeWithText("Немає актуальних даних").assertExists()
        compose.onNodeWithText("Є", substring = false).assertDoesNotExist()
    }

    @Test fun scheduleOfAPastDayIsNotShownAsToday() {
        compose.setUkrainianContent {
            ServiceCard(scheduleSection("2.2", day = 18), darkTheme = true, today = FIXTURE_DAY.plusDays(1))
        }
        compose.onNodeWithText("Графік на цей день ще не опубліковано").assertExists()
        compose.onNodeWithText("14:00–18:00").assertDoesNotExist()
    }
}
