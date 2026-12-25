package com.iway1231.novoyavorivskplus

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedLocationsTest {
    private val loeAddress = loeAddressText("Новояворівськ", "Шевченка", "5")

    @Test fun namesWithSeparatorsAreKept() {
        for (name in listOf("Дім", "Дім || дача", "Дім::2", "|Дім|", ":Дім:", "100%", "%3A %7C %25", "50%25")) {
            val locations = listOf(
                SavedLocation("4.1", "Адреса 4.1", name),
                SavedLocation("loe:4.1", loeAddress, name),
                SavedLocation("2.2", "Адреса 2.2")
            )
            val restored = decodeLocations(encodeLocations(locations))
            assertEquals(name, locations, restored)
        }
    }

    @Test fun addressesSavedByOlderVersionsAreKept() {
        val stored = "2.2::Адреса 2.2::Дім: 100%||loe:4.1::$loeAddress::$loeAddress||6.1::Шкло"
        assertEquals(
            listOf(
                SavedLocation("2.2", "Адреса 2.2", "Дім: 100%"),
                SavedLocation("loe:4.1", loeAddress),
                SavedLocation("6.1", "Шкло")
            ),
            decodeLocations(stored)
        )
    }

    @Test fun nothingSavedGivesNoAddresses() = assertEquals(emptyList<SavedLocation>(), decodeLocations(""))

    @Test fun newAddressIsNamedByItself() =
        assertEquals(listOf(SavedLocation("6.1", "Шкло")), emptyList<SavedLocation>().withAddress("6.1", "Шкло", "6.1"))

    @Test fun addingAnAddressAgainKeepsItsName() {
        val saved = listOf(SavedLocation("2.2", "Шкло", "Дім"), SavedLocation("4.1", "Адреса 4.1"))
        assertEquals(
            listOf(SavedLocation("4.1", "Адреса 4.1"), SavedLocation("6.1", "Шкло", "Дім")),
            saved.withAddress("6.1", "Шкло", "6.1")
        )
    }
}
