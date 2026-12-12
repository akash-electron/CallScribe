package com.callscribe.app.core

object CallNotificationDetection {
    fun detect(app: CallApp, callCategory: Boolean, callStyle: Boolean, ongoing: Boolean,
               labels: List<String>): DetectedCall? {
        if (app == CallApp.PHONE || labels.any { CallerLabels.clean(it) in
                setOf("missed call", "call ended", "मिस्ड कॉल", "कॉल समाप्त", "कॉल समाप्त हुई") }) return null
        val callStatus = labels.any { CallerLabels.clean(it) in setOf(
            "incoming call", "incoming voice call", "incoming video call", "ongoing call", "whatsapp voice call", "whatsapp video call",
            "इनकमिंग कॉल", "इनकमिंग वॉइस कॉल", "आने वाली कॉल", "आने वाली वॉइस कॉल", "कॉल जारी है", "whatsapp वॉइस कॉल") }
        if (!callCategory && !callStyle && !(ongoing && callStatus)) return null
        return DetectedCall(app, labels.fold(CallerIdentity()) { caller, label -> caller.keepFirstGood(CallerLabels.identity(label)) },
            ringing = labels.any(CallScreenDetection::isRingingLabel))
    }
}
