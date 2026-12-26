package com.iway1231.novoyavorivskplus

import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Adding an address and switching between addresses on the real screen. */
class AddressFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val server = MockWebServer()
    private val slowAnswer = CountDownLatch(1)
    private val slowAnswerSent = CountDownLatch(1)
    private var scenario: ActivityScenario<HomeValidationActivity>? = null
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences get() = context.getSharedPreferences("home_validation", 0)

    private fun start(saved: String) {
        val today = currentKyivDate()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                return when (url.encodedPath) {
                    "/api/v1/naftogaz/groups" -> json(
                        """[{"id":"1.2","addresses":[{"type":"settlement","name":"Шкло"}]},
                            {"id":"3.1","addresses":[{"type":"street","city":"Новояворівськ","name":"Лісова"}]},
                            {"id":"6.1","addresses":[{"type":"street","city":"Новояворівськ","name":"Лісова"}]}]"""
                    )
                    "/api/v1/status" -> json("""{"type":"DAILY_STATUS","date":"$today"}""")
                    "/api/v1/water/status" -> json("""{"type":"WATER_STATUS","has_outage":false,"notices":[]}""")
                    "/api/v1/mobile/home" -> {
                        val isSlow = url.queryParameter("street") == "Повільна"
                        if (isSlow) slowAnswer.await(30, TimeUnit.SECONDS)
                        val hours = if (isSlow) "08:00-12:00" else "14:00-18:00"
                        json("""{"sections":[{"id":"electricity","status":"ON","date":"$today","outages":["$hours"]}]}""")
                            .also { if (isSlow) slowAnswerSent.countDown() }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }

            private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
        }
        server.start()
        preferences.edit().clear().putString("saved_locations", saved).commit()
        scenario = ActivityScenario.launch(
            Intent(context, HomeValidationActivity::class.java)
                .putExtra("fixture_port", server.port).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun isShown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(30_000) { condition() }
    } catch (error: Throwable) {
        throw AssertionError("Missing: $what", error)
    }

    private fun press(text: String) {
        val button = hasText(text) and hasClickAction() and !hasSetTextAction()
        waitFor(text) { compose.onAllNodes(button).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(button).performClick()
    }

    private fun savedAddresses() = loadSavedLocations(preferences).map { it.groupId to it.address }

    @After fun stop() {
        slowAnswer.countDown()
        scenario?.close()
        server.shutdown()
        preferences.edit().clear().commit()
    }

    @Test fun lateAnswerOfAnotherAddressStaysOffTheScreen() {
        start("loe:1.1::Шкло, Повільна, буд. 1::Перша||loe:2.1::Шкло, Швидка, буд. 2::Друга")
        waitFor("Друга") { isShown("Друга") }
        compose.onNodeWithText("Друга").performScrollTo().performClick()
        waitFor("14:00–18:00") { isShown("14:00–18:00") }
        slowAnswer.countDown()
        assertTrue(slowAnswerSent.await(30, TimeUnit.SECONDS))
        // The late answer is saved for its own address.
        waitFor("cache") { preferences.contains("cache_home_loe_Шкло, Повільна, буд. 1") }
        compose.waitForIdle()
        assertTrue(isShown("14:00–18:00"))
        assertTrue(!isShown("08:00–12:00"))
    }

    @Test fun streetInTwoGroupsAsksForTheGroup() {
        start("")
        press("Додати адресу")
        press("Новояворівськ")
        press("Лісова")
        waitFor("choice of groups") { isShown("Лісова є в кількох групах оператора. Оберіть групу своєї адреси.") }
        press("Група 6.1")
        waitFor("saved address") { savedAddresses().isNotEmpty() }
        assertEquals(listOf("6.1" to "Лісова"), savedAddresses())
    }

    @Test fun wholeVillageIsSavedByItsName() {
        start("")
        press("Додати адресу")
        press("Шкло")
        waitFor("saved address") { savedAddresses().isNotEmpty() }
        assertEquals(listOf("1.2" to "Шкло"), savedAddresses())
    }
}
