package com.callscribe.app.ui

import com.callscribe.app.Screen
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SettingsRoutesTest {
    @Test fun everySettingsRowMapsToItsDedicatedRegisteredScreen() {
        val expected = listOf("APPEARANCE", "LANGUAGE", "PHONE_CALLS", "WHATSAPP_RECORDING", "RECORDING_RULES",
            "NOTIFICATIONS", "UPDATES", "PRIVACY", "SUMMARY", "ABOUT")
        val rows = settingsGroups.flatMap { it.second }
        assertEquals(expected, rows.map { it.route })
        assertEquals(rows.size, rows.map { it.route }.distinct().size)
        rows.forEach { assertEquals(it.name, Screen.valueOf(it.route).name) }
    }

    @Test fun drawerUsesTheSameRoutesPlusNewsAndCannotExposeLabOrSetup() {
        assertEquals(settingsGroups.flatMap { it.second } + SettingsDestination.NEWS, drawerDestinations)
        drawerDestinations.forEach { assertEquals(it.name, Screen.valueOf(it.route).name) }
        assertTrue(drawerDestinations.none { it.route in setOf("LAB", "SELF_ADB", "SHIZUKU_SETUP", "ONBOARDING") })
    }

    @Test fun everySettingsAndDrawerLabelIsTranslatedWithMatchingArguments() {
        fun strings(locale: String): Map<String, String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$locale/settings_strings.xml"))
            val nodes = doc.getElementsByTagName("string")
            return (0 until nodes.length).associate { index ->
                val node = nodes.item(index)
                node.attributes.getNamedItem("name").nodeValue to node.textContent
            }
        }
        val english = strings("values")
        val hindi = strings("values-hi")
        assertEquals(english.keys, hindi.keys)
        english.forEach { (name, text) ->
            assertTrue(name, hindi.getValue(name).isNotBlank())
            val args = Regex("%[0-9]+\\$[ds]")
            assertEquals(name, args.findAll(text).map { it.value }.toList(), args.findAll(hindi.getValue(name)).map { it.value }.toList())
        }
    }
}
