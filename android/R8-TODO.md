# R8 release crash TODO

Release shrinking is temporarily disabled in `app/build.gradle.kts` because the
minified APK crashes during launch. Debug builds launch successfully, and pinning
the R8 classpath to 9.6.1 did not fix the crash on the emulator.

## Observed stack trace

```text
FATAL EXCEPTION: main
java.lang.IllegalStateException: No ActivityResultRegistryOwner was provided via LocalActivityResultRegistryOwner
    at androidx.activity.compose.ActivityResultRegistryKt.rememberLauncherForActivityResult(...)
    at com.callscribe.app.MainActivityKt.CallScribeApp(...)
```

The exact generated line offsets and process id vary between builds; the
`IllegalStateException` and missing `LocalActivityResultRegistryOwner` are the
launch failure that must be reproduced by the release smoke test.

## Proper fix to investigate

Determine why R8 leaves the Compose launcher call without its owner in the
minified build. The leading hypotheses are:

1. Provide `LocalActivityResultRegistryOwner` explicitly in the
   `MainActivity.setContent` tree.
2. Add targeted keep rules for `androidx.activity.result.ActivityResultRegistryOwner`
   implementers and the Compose activity-result provider/launcher bridge.

Validate either fix with minified and resource-shrunk release APKs on the
emulator, then restore shrinking and remove the temporary workaround.
