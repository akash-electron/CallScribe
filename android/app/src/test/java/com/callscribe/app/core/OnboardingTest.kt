package com.callscribe.app.core

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class OnboardingTest {
    @Test fun manufacturerSelectsGuidanceWithoutAssumingOnePhone() {
        assertEquals(BatteryBrand.XIAOMI, BatteryBrand.from("POCO"))
        assertEquals(BatteryBrand.SAMSUNG, BatteryBrand.from(" samsung "))
        assertEquals(BatteryBrand.OPPO, BatteryBrand.from("OPPO"))
        assertEquals(BatteryBrand.VIVO, BatteryBrand.from("iQOO"))
        assertEquals(BatteryBrand.ONEPLUS, BatteryBrand.from("OnePlus"))
        assertEquals(BatteryBrand.REALME, BatteryBrand.from("realme"))
        assertEquals(BatteryBrand.HUAWEI, BatteryBrand.from("HONOR"))
        assertEquals(BatteryBrand.GENERIC, BatteryBrand.from("Someone Private +919876543210 secret-token"))
    }

    @Test fun diagnosticsContainOnlyTypedStatusAndSafeVersion() {
        val report = DiagnosticStatus(37, BatteryBrand.GENERIC, true, false, true, false, false, false,
            ShizukuStatus.NOT_RUNNING).report("Alice +919876543210 secret-token transcript /private/file")
        assertTrue(report.contains("Android SDK: 37"))
        assertTrue(report.contains("Microphone permission: true"))
        assertTrue(report.contains("CallScribe unknown"))
        listOf("Alice", "+919876543210", "secret-token", "transcript", "/private/file").forEach { assertFalse(report.contains(it)) }
        assertTrue(DiagnosticStatus(26, BatteryBrand.SAMSUNG, false, false, true, false, true, true,
            ShizukuStatus.READY).report("1.2.3").contains("CallScribe 1.2.3"))
    }

    @Test fun englishAndHindiResourcesHaveEveryKeyAndMatchingFormatArguments() {
        fun strings(folder: String): Map<String, String> {
            val file = File("src/main/res/$folder/strings.xml")
            assertTrue("Missing $file", file.isFile)
            val factory = DocumentBuilderFactory.newInstance()
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            val nodes = factory.newDocumentBuilder().parse(file).getElementsByTagName("string")
            return (0 until nodes.length).associate { index ->
                val node = nodes.item(index)
                node.attributes.getNamedItem("name").nodeValue to node.textContent
            }
        }
        val english = strings("values")
        val hindi = strings("values-hi")
        assertEquals(english.keys, hindi.keys)
        val arguments = Regex("%[0-9]+\\$[ds]")
        english.forEach { (key, value) ->
            assertTrue("Empty Hindi string: $key", hindi.getValue(key).isNotBlank())
            assertEquals("Format mismatch: $key", arguments.findAll(value).map { it.value }.toList(), arguments.findAll(hindi.getValue(key)).map { it.value }.toList())
        }
    }

    @Test fun pairingUsesAnyDesktopAddressAndPortFromQr() {
        val pin = "ab".repeat(32)
        listOf("workstation.example" to 443, "10.23.7.89" to 43521, "2001:db8::7" to 12000).forEach { (host, port) ->
            val pairing = DesktopPairing.fromQr("""{"v":1,"host":"$host","port":$port,"token":"a-fresh-pairing-token","sha256":"$pin"}""")
            assertTrue(pairing.address.contains(":$port"))
            assertEquals(host, pairing.host.removeSurrounding("[", "]"))
        }
    }
}
