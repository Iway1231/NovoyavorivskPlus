package com.iway1231.novoyavorivskplus

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

class AddressChoicesTest {
    private fun choices(vararg groups: String) =
        addressChoices(groups.map { JsonParser.parseString(it).asJsonObject }).associateBy { it.label }

    private fun street(name: String, vararg buildings: String) =
        """{"type":"street","city":"Новояворівськ","name":"$name","buildings":[${buildings.joinToString(",") { "\"$it\"" }}]}"""

    @Test fun streetInTwoGroupsKeepsBoth() {
        val choice = choices(
            """{"id":"3.1","addresses":[${street("Лісова")}]}""",
            """{"id":"6.1","addresses":[${street("Лісова")}]}"""
        ).getValue("Новояворівськ, Лісова")
        assertEquals(listOf("3.1", "6.1"), choice.groupIds)
    }

    @Test fun everyBuildingKeepsItsOwnGroups() {
        val choice = choices(
            """{"id":"3.1","addresses":[${street("Ю. Липи", "7", "9")}]}""",
            """{"id":"4.1","addresses":[${street("Ю. Липи", "8", "9", "10")}]}"""
        ).getValue("Новояворівськ, Ю. Липи")
        assertEquals(listOf("7", "8", "9", "10"), choice.buildings)
        assertEquals(listOf("3.1"), choice.groupsOf("7"))
        assertEquals(listOf("4.1"), choice.groupsOf("8"))
        assertEquals(listOf("3.1", "4.1"), choice.groupsOf("9"))
    }

    @Test fun settlementsOfAGroupWithoutAddresses() {
        val choices = choices("""{"id":"6.1","settlements":["Шкло"]}""", """{"id":"4.2","addresses":[{"type":"settlement","name":"Старичі"}]}""")
        assertEquals(listOf("6.1"), choices.getValue("Шкло").groupIds)
        assertEquals(listOf("4.2"), choices.getValue("Старичі").groupIds)
    }
}
