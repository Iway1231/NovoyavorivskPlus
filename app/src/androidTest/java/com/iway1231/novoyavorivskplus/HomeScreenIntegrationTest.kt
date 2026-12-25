package com.iway1231.novoyavorivskplus

import android.content.Intent
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Rule
import org.junit.Test
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class HomeScreenIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val mode = AtomicReference("FRESH")
    private val server = MockWebServer()
    private var scenario: ActivityScenario<HomeValidationActivity>? = null
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun start() {
        val today = currentKyivDate()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore("?")
                val state = mode.get()
                if (state == "DISCONNECTED") return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
                if (path == "/api/v1/status") {
                    when (state) {
                        "404", "422", "500" -> return MockResponse().setResponseCode(state.toInt())
                        "BAD" -> return MockResponse().setBody("{broken")
                    }
                    val groups = when (state) {
                        "MISSING" -> "{}"
                        "UNKNOWN" -> """{"2.2":{"status":"UNKNOWN","outages":[]}}"""
                        else -> """{"2.2":{"status":"OFF","outages":["14:00-18:00"]},"4.1":{"status":"OFF","outages":["18:00-22:00"]},"6.1":{"status":"ON","outages":[]}}"""
                    }
                    val date = if (state == "STALE") java.time.LocalDate.parse(today).minusDays(1).toString() else today
                    return json("""{"type":"GROUP_SCHEDULE","date":"$date","groups":$groups}""")
                }
                return when (path) {
                    "/api/v1/naftogaz/groups" -> json("""[{"id":"2.2"},{"id":"4.1"},{"id":"6.1","settlements":["Шкло"]}]""")
                    "/api/v1/mobile/home" -> json("""{"sections":[{"id":"electricity","label":"Електроенергія","status":"UNKNOWN"},{"id":"water","label":"Водопостачання","status":"UNKNOWN"}]}""")
                    "/api/v1/water/status" -> json("""{"type":"WATER_OUTAGE","message":"Тимчасове припинення водопостачання","date":"$today","from_time":"10:30","to_time":"16:00","locations":[]}""")
                    "/api/v1/loe/cities" -> json("""{"cities":["Шкло"]}""")
                    "/api/v1/loe/streets" -> json("""{"streets":["Шевченка"]}""")
                    "/api/v1/loe/buildings" -> json("""{"buildings":["5"]}""")
                    "/api/v1/loe/lookup" -> json("""{"group":"4.1"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
        }
        server.start()
        val secondName = if (mode.get() == "LONG") "Житловий масив Новояворівської територіальної громади група 4.1" else "Дім 4.1"
        context.getSharedPreferences("home_validation", 0).edit().clear()
            .putString("saved_locations", "2.2::Адреса 2.2::Дім 2.2||4.1::Адреса 4.1::$secondName")
            .commit()
        scenario = ActivityScenario.launch(Intent(context, HomeValidationActivity::class.java)
            .putExtra("fixture_port", server.port).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun waitText(text: String) {
        try {
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (error: Throwable) {
            compose.onRoot().printToLog("HOME_TREE")
            throw AssertionError("Missing UI text: $text", error)
        }
    }

    private fun openAddress(name: String) {
        waitText(name)
        compose.onNodeWithText(name).performScrollTo().performClick()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        Thread.sleep(1200)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "b22322-$name.png")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HomeValidation")
        }
        val uri = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) context.contentResolver.openOutputStream(uri)?.use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @After fun stop() {
        scenario?.close()
        server.shutdown()
        context.getSharedPreferences("home_validation", 0).edit().clear().commit()
    }

    @Test fun homeLoadsServicesAndSwitchesGroupsWithoutMixing() {
        start()
        waitText("Дім 4.1")
        compose.onNodeWithText("Стан послуг").assertDoesNotExist()
        compose.onNodeWithText("Водопостачання").assertDoesNotExist()
        openAddress("Дім 2.2")
        waitText("14:00–18:00")
        waitText("Електроенергія")
        waitText("Водопостачання")
        compose.onNodeWithContentDescription("Назад").performClick()
        assertTrue(server.takeRequest().path!!.contains("/api/v1/naftogaz/groups"))
        screenshot("fresh")
        compose.onNodeWithText("Дім 4.1").performScrollTo().performClick()
        waitText("Група 4.1")
        waitText("18:00–22:00")
        compose.onNodeWithText("14:00–18:00").assertDoesNotExist()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithText("Дім 2.2").performScrollTo().performClick()
        waitText("14:00–18:00")
        compose.onNodeWithText("18:00–22:00").assertDoesNotExist()
    }

    @Test fun newAddressCanBeNamedRightAway() {
        start()
        addShklo()
        compose.onNode(hasSetTextAction()).performTextInput("Дім || Шкло")
        screenshot("name-new-address")
        compose.onNodeWithText("Зберегти").performClick()
        waitNameDialogClosed()
        waitText("Дім || Шкло")
        assertEquals(listOf("Дім 2.2", "Дім 4.1", "Дім || Шкло"), savedNames())
        screenshot("named-address")
    }

    @Test fun newAddressStaysWithoutAName() {
        start()
        addShklo()
        compose.onNodeWithText("Пропустити").performClick()
        waitNameDialogClosed()
        assertEquals(listOf("Дім 2.2", "Дім 4.1", "Шкло"), savedNames())
    }

    @Test fun newLvivoblenergoAddressCanBeNamedRightAway() {
        start()
        waitText("+ Додати")
        compose.onNodeWithText("+ Додати").performScrollTo().performClick()
        for (choice in listOf("Додати адресу Львівобленерго", "Шкло", "Шевченка", "5")) {
            waitText(choice)
            compose.onNodeWithText(choice).performClick()
        }
        waitText("Адресу додано")
        compose.onNode(hasSetTextAction()).performTextInput("Дача")
        compose.onNodeWithText("Зберегти").performClick()
        waitNameDialogClosed()
        assertEquals(listOf("Дім 2.2", "Дім 4.1", "Дача"), savedNames())
    }

    private fun addShklo() {
        waitText("+ Додати")
        compose.onNodeWithText("+ Додати").performScrollTo().performClick()
        waitText("Шкло")
        compose.onNodeWithText("Шкло").performClick()
        waitText("Адресу додано")
    }

    private fun waitNameDialogClosed() = compose.waitUntil(8_000) {
        compose.onAllNodesWithText("Адресу додано").fetchSemanticsNodes().isEmpty()
    }

    private fun savedNames() = loadSavedLocations(context.getSharedPreferences("home_validation", 0)).map { it.nickname }

    @Test fun staleSchedule() = checkSchedule("STALE", "Немає актуального графіка для цієї адреси", "stale")
    @Test fun unknownSchedule() = checkSchedule("UNKNOWN", "Графік для цієї адреси невідомий", "unknown")
    @Test fun missingGroup() = checkSchedule("MISSING", "Графік для цієї адреси невідомий", "missing")
    @Test fun status404() = checkSchedule("404", "Не вдалося перевірити відключення", "http404")
    @Test fun status422() = checkSchedule("422", "Не вдалося перевірити відключення", "http422")
    @Test fun status500() = checkSchedule("500", "Не вдалося перевірити відключення", "http500")
    @Test fun malformedStatusJson() = checkSchedule("BAD", "Не вдалося перевірити відключення", "bad")

    @Test fun serverFailureAndManualRecovery() {
        start()
        openAddress("Дім 2.2")
        waitText("14:00–18:00")
        compose.onNodeWithContentDescription("Назад").performClick()
        mode.set("DISCONNECTED")
        compose.onNodeWithContentDescription("Меню").performClick()
        compose.onNodeWithText("Оновити дані").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Назад").performClick()
        waitText("Спробувати ще раз")
        compose.onNodeWithText("Спробувати ще раз").performScrollTo()
        screenshot("network-error")
        mode.set("FRESH")
        compose.onNodeWithText("Спробувати ще раз").performScrollTo().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Спробувати ще раз").fetchSemanticsNodes().isEmpty() }
        openAddress("Дім 2.2")
        waitText("14:00–18:00")
    }

    @Test fun firstLoadFailureIsExplainedInsideTheAddress() {
        mode.set("DISCONNECTED")
        start()
        openAddress("Дім 2.2")
        waitText("Спробувати ще раз")
        mode.set("FRESH")
        compose.onNodeWithText("Спробувати ще раз").performScrollTo().performClick()
        waitText("14:00–18:00")
    }

    @Test fun longGroupNameRemainsAccessible() {
        mode.set("LONG")
        start()
        openAddress("Житловий масив Новояворівської територіальної громади група 4.1")
        waitText("Група 4.1")
        screenshot("long-group")
    }

    private fun checkSchedule(state: String, label: String, image: String) {
        mode.set(state)
        start()
        openAddress("Дім 2.2")
        waitText(label)
        waitText("Водопостачання")
        if (state in listOf("STALE", "UNKNOWN", "MISSING")) screenshot(image)
    }
}
