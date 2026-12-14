-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
    public static *** wtf(...);
}
-keep class com.callscribe.app.shizuku.ShellRecorderService { *; }

# Shizuku starts the UserService by class name and invokes AIDL across processes.
-keep class rikka.shizuku.** { *; }
-keep class rikka.shizuku.server.** { *; }
-keep class com.callscribe.app.shizuku.IShellRecorder** { *; }
-keep class com.callscribe.app.shizuku.ShellAudioContext { *; }

# WorkManager reconstructs scheduled workers by their persisted class names.
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class androidx.work.WorkerFactory { *; }

# Compose supplies its own consumer rules. Preserve annotations/signatures used
# by Compose, AndroidX and encrypted storage without disabling shrinking for UI.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# ComponentActivity.setContent installs the ActivityResultRegistry owner into
# Compose's CompositionLocal tree. Keep the provider and launcher bridge intact
# for release builds; otherwise R8 can remove the provider while retaining the
# rememberLauncherForActivityResult call sites.
-keep class androidx.activity.compose.ComponentActivityKt { *; }
-keep class androidx.activity.compose.LocalActivityResultRegistryOwner { *; }
-keep class androidx.activity.compose.ActivityResultRegistryKt { *; }

-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }

# libphonenumber locates metadata resources relative to these package names.
-keep class com.google.i18n.phonenumbers.** { *; }

-keep class com.callscribe.app.summary.WhisperNative { *; }
-keep class com.callscribe.app.summary.SpeechCallback { *; }
