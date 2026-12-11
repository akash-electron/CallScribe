# v0.1.4 (Android run 5, last): automatic "smart enhance" for WhatsApp recordings + earbuds warning

The owner listened and approved an enhanced version of a real WhatsApp recording. It was made on the Mac with this ffmpeg chain:
  highpass=f=120, lowpass=f=4000, afftdn=nf=-30, dynaudnorm=f=150:g=15:p=0.9:m=30, alimiter=limit=0.9
Result: the faint other side (the earpiece leaking into the mic) became clearly audible; the owner's own voice did not clip.

## Do
1. Port this chain to pure Kotlin. No ffmpeg, no native libraries, no third-party code.
   - Biquad high-pass 120 Hz and low-pass 4 kHz.
   - Light spectral or noise-gate denoise. Keep it simple and stable; a downward expander with a noise-floor estimate is fine.
   - Dynamic normalisation like dynaudnorm: per-frame (~150 ms) gain toward a target peak 0.9, max gain 30x, Gaussian smoothing over ~15 frames.
   - A look-ahead peak limiter at 0.9.
   Process offline after the call ends, in a WorkManager job.
2. Apply it automatically to WhatsApp/VoIP recordings only; SIM calls from the built-in recorder are already good.
   - Keep the original file.
   - The call detail shows one player with an "Enhanced / Original" toggle, default Enhanced. Share audio shares the enhanced version.
   - Transcription/upload uses the enhanced version.
   - Settings → Advanced → WhatsApp recording: "Smart enhance", default ON.
3. Earbuds warning: if Bluetooth/wired headset audio output is active when a WhatsApp recording starts, add a note to the call ("Earbuds were connected: the other person was not recorded") and show it in the call detail. Also show a one-line hint on the WhatsApp recording screen.
4. Unit tests:
   - filter response, 120 Hz / 4 kHz attenuation;
   - normaliser lifts a -50 dBFS tone to near the target without exceeding the 0.9 peak;
   - limiter never exceeds 0.9;
   - silence stays silence (no noise blow-up);
   - the original file is preserved;
   - the earbuds note logic.
   Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Keep Robolectric tests with @ConscryptMode(OFF).
5. Offline verification: add a JVM test or tool that runs the Kotlin chain on a WAV. I will compare it against ffmpeg on the owner's file myself, so print the output path.

Constraints: there is a turn limit, so be focused. android/ only. No physical phone. Do not commit or push.
