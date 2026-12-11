package com.callscribe.app.accessibility

import com.callscribe.app.core.CallApp

object CallPackageResolver {
    fun fromPackage(value: String?): CallApp? = CallApp.fromPackage(value)
    fun packages(apps: Set<CallApp>, dialer: String?): Set<String> = CallApp.selectedPackages(apps, dialer)
    fun detectionPackage(value: String?): String? = value
}
