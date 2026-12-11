package com.callscribe.app.accessibility

import com.callscribe.app.core.CallApp

/** Compiled only into debug. The fixture cannot impersonate WhatsApp in a release APK. */
object CallPackageResolver {
    const val TEST_PACKAGE = "com.callscribe.voiptest"
    fun fromPackage(value: String?): CallApp? = if (value == TEST_PACKAGE) CallApp.WHATSAPP else CallApp.fromPackage(value)
    fun packages(apps: Set<CallApp>, dialer: String?): Set<String> = CallApp.selectedPackages(apps, dialer) +
        if (CallApp.WHATSAPP in apps) setOf(TEST_PACKAGE) else emptySet()
    fun detectionPackage(value: String?): String? = if (value == TEST_PACKAGE) "com.whatsapp" else value
}
