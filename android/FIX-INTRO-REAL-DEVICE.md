# Android: the intro barely shows on the owner's real vivo phone (Android 16, Adreno GPU)

The owner says "the animation isn't showing". On the phone (logcat + an on-device capture):
- The app launches fine with no crash, but the first launch logs "Choreographer: Skipped 31 frames! The application may be doing too much work on its main thread".
- At about 3 s the screen shows only the merged dot. By about 6 s it is already on setup step 1. The orbit/particle phase is lost to startup jank; the intro clock runs on wall time while frames are dropped.
- Workers (CallerResolutionWorker, PrivacyMaintenance, NewsWorker, imports) and other init start during the intro.

## Do
1. The intro timeline must not skip phases.
   - Drive progress from the Compose frame clock with a capped per-frame delta (max ~32 ms per frame), so dropped frames slow the animation instead of jumping it.
   - Start the clock only after the first intro frame has actually been drawn (e.g. withFrameNanos twice).
2. Keep the main thread free during the intro.
   - Defer all non-essential startup work (WorkManager enqueues, news fetch, import scan, caller resolution, update check, any disk/DB/crypto init not needed for the first frame) until the intro finishes or is skipped, or at least off the main thread with lower priority.
   - Make any synchronous I/O in Application.onCreate/MainActivity.onCreate async.
3. Safety net: the intro can never block the app.
   - Use a hard timeout (first launch 4 s, repeat 2.5 s, from the first frame) and catch any exception in the intro.
   - In all cases, continue to the next screen. Tap-to-skip must always work.
4. Precompute the geometry (paths, particle tables) once outside draw, with no allocations per frame in the Canvas draw.
5. Add Baseline Profiles (androidx.profileinstaller + a baseline-prof.txt covering the startup + intro path) so the release build isn't janky on first run. Keep it free/OSS.
6. Verify on emulator-5554 with a release build:
   - `adb shell am start -W` time;
   - `dumpsys gfxinfo com.callscribe.app` jank stats for a cold start, before and after, written to android/ux-review/INTRO-PERF.md;
   - a screen recording with frames showing the orbit phase visible.
   Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home) and smoke_release.py. New Robolectric tests need @ConscryptMode(ConscryptMode.Mode.OFF). Add a unit test for the capped-delta timeline and the timeout.

Constraints: turn limit (100), so be focused. android/ only. No physical phone. Do not commit or push.
