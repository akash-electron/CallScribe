package com.callscribe.app.payments

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class PaymentCopyTest {
    private val forbidden = Regex("Developer options|Wireless debugging|USB debugging|Shizuku", RegexOption.IGNORE_CASE)

    @Test fun normalSetupHomeAndSettingsStringsContainNoDebuggingInstructionsOutsideWarning() {
        val sourceRoot = File("src/main/java/com/callscribe/app/ui")
        val screens = listOf("FlowOnboarding.kt", "OnboardingScreen.kt", "OnboardingChecklist.kt", "HomeScreen.kt", "AutoRecordStatusCard.kt",
            "SettingsScreen.kt", "SettingsSubScreens.kt", "SettingsDrawer.kt", "WhatsAppRecordingScreen.kt", "BuiltInRecorderCard.kt", "TestAudioScreen.kt", "SetupSupport.kt", "AppComponents.kt")
        val names = screens.flatMap { name -> Regex("R\\.string\\.(\\w+)").findAll(File(sourceRoot, name).readText()).map { it.groupValues[1] }.toList() }.toSet()
        for (locale in listOf("values", "values-hi")) {
            val strings = resourceStrings(locale)
            names.forEach { name -> assertFalse("$locale/$name: ${strings[name]}", forbidden.containsMatchIn(strings[name].orEmpty())) }
            strings.filterKeys { it.startsWith("flow_") || it.startsWith("auto_record_") || it.startsWith("payment_setup_") }.forEach { (name, text) ->
                assertFalse("$locale/$name: $text", forbidden.containsMatchIn(text))
            }
        }
        val homeWarning = File(sourceRoot, "PaymentSafetyCards.kt").readText()
        assertTrue(homeWarning.contains("options.showWarning"))
        assertTrue(homeWarning.contains("R.string.payment_dev_warning"))
    }

    @Test fun bilingualPaymentHelpAndSetupWarningArePresentAndNoCopyAsksToEnableDeveloperOptions() {
        val english = resourceStrings("values")
        val hindi = resourceStrings("values-hi")
        english.filterKeys { it.startsWith("payment_") || it.startsWith("lab_") || it == "whatsapp_recording" }.forEach { (name, value) ->
            assertFalse("Missing Hindi $name", hindi[name].isNullOrBlank())
            assertTrue(value.isNotBlank())
            val arguments = Regex("%[0-9]+\\$[ds]")
            assertEquals("Format mismatch: $name", arguments.findAll(value).map { it.value }.toList(),
                arguments.findAll(hindi.getValue(name)).map { it.value }.toList())
        }
        for (strings in listOf(english, hindi)) strings.forEach { (name, text) ->
            assertFalse("$name: $text", Regex("[Ee]nable (?:Developer options|Wireless debugging|USB debugging)|(?:Developer options|Wireless debugging|USB debugging) (?:चालू करें|चालू कर)").containsMatchIn(text))
        }
        assertTrue(english.getValue("payment_setup_warning").contains("one tap"))
        assertTrue(hindi.getValue("payment_setup_warning").contains("एक टैप"))
    }

    @Test fun manifestKeepsLabPairingDisabledAndAccessibilityLimitedToCalls() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(Regex("name=\"\\.selfadb.PairingSessionService\"[^>]+enabled=\"false\"").containsMatchIn(manifest))
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/accessibility_service_config.xml")).documentElement
        assertEquals("false", config.getAttribute("android:isAccessibilityTool"))
        assertEquals("typeWindowStateChanged|typeWindowContentChanged", config.getAttribute("android:accessibilityEventTypes"))
        assertEquals("flagReportViewIds", config.getAttribute("android:accessibilityFlags"))
        assertEquals(setOf("com.whatsapp", "com.whatsapp.w4b", "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.android.incallui", "com.samsung.android.incallui"),
            config.getAttribute("android:packageNames").split(',').toSet())
    }

    private fun resourceStrings(locale: String): Map<String, String> = File("src/main/res/$locale").listFiles().orEmpty()
        .filter { it.extension == "xml" }.flatMap { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until nodes.length).map { index -> val node = nodes.item(index); node.attributes.getNamedItem("name").nodeValue to node.textContent }
        }.toMap()
}
