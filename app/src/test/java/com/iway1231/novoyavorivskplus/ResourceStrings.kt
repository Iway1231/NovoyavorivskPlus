package com.iway1231.novoyavorivskplus

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Reads the real strings.xml, so unit tests check the texts that users see. */
internal class ResourceStrings(folder: String) : Strings {
    private val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/$folder/strings.xml")).documentElement

    val texts: Map<String, String> = elements("string").associate {
        it.getAttribute("name") to it.textContent.replace("\\'", "'")
    }
    val weekdays: List<String> = elements("item").map { it.textContent }

    override fun get(id: Int, vararg args: Any): String = texts.getValue(NAMES.getValue(id)).format(*args)

    private fun elements(tag: String): List<Element> =
        root.getElementsByTagName(tag).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

    private companion object {
        val NAMES: Map<Int, String> = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    }
}

internal val ukrainian = ResourceStrings("values")
internal val english = ResourceStrings("values-en")
internal val polish = ResourceStrings("values-pl")
