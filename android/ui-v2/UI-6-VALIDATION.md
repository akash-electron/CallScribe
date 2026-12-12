# UI-6 intro refinement

Implements `UI-6-INTRO-REFINE.md` on top of the intentional UI-5 worktree.
All changes are under `android/`, excluding `spike-passthrough`.

## Behavior

- The Compose mark and native splash vector have no badge fill. The logo inherits
  its actual screen surface, including the top bar and About page.
- Base theme surfaces and their foregrounds are exactly white/black in Light and
  black/white in Dark. Day/night resources use the same values, so the system
  splash, intro and app handoff match. Warm card containers and existing app
  accent tokens remain intact.
- Seven monochrome particles make 2.25 continuous turns while spiralling inward.
  Their slight radius differences make the swirl trackable. They merge at the
  centre into a small round mass that morphs into the original traced E.
- After the E completes, the badge's theme-colour container expands from a circle
  through a rounded rectangle to the exact viewport bounds. Its fill always
  matches the screen; a faint monochrome light on its edge makes the transformation
  visible. That light disappears as the container fills the screen.
- The shine sweep leads the ring draw-on; the orbit and dot follow. Accent is
  confined to a faint shine. Particles, E, ring and dot use the monochrome ink.
- Existing durations and behavior remain: 2,600 ms first launch, 1,200 ms repeat,
  tap/Back skip with the existing handoff, and a 300 ms static reduced-motion mark.

No dependency, signing configuration, production debug route or animation clock
override was added.

## Validation

Required Gradle command (specified Android Studio JBR):

```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew testDebugUnitTest lint assembleRelease
```

Passed: **366 unit tests, 365 passed, one existing optional external-WAV test
skipped, zero failures/errors**. Geometry regressions cover seven distinct
particles, continuous travel around the centre before merging, and the container
reaching the complete portrait, landscape and tablet viewport without overshoot.
Lint: **zero errors, 152 existing warnings**. Logs:
`../build/ui6-validation.log` and `../build/ui6-final-validation.log`.

`ThemeIntroDeviceTest` passes actual theme controls, the saved appearance against
the opposite OS theme, system-bar colours and Back navigation (11.642 s).
`FlowCallsDeviceTest` passes bilingual optional setup, both Calls sections/search,
notification destinations, 200% text and landscape/portrait (33.660 s). Logs:
`../build/ui6-theme-device.log` and `../build/ui6-flow-device.log`.

The debug app and instrumentation APK were also built for real emulator captures.
`smoke_release.py` passed cold launch, immediate English/Hindi switching, optional
setup through Home, and both Calls sections:

```sh
python3 scripts/smoke_release.py build/ui6-release-emulator.apk \
  --serial emulator-5554 --output-dir build/ui6-release-smoke
```

The smoke used a separate locally signed copy of the actual unsigned release;
all 645 non-signature ZIP entries are identical. Release identity and smoke log:
`../build/ui6-release-identity.txt`, `../build/ui6-release-smoke.log`.

## Evidence

Real `adb screenrecord` captures on the isolated UI-6 AVD at **emulator-5554**
overwrite the UI-5 files, with a 4 × 4 frame sheet for each:

| Theme | Launch | Recording | Frame sheet |
| --- | --- | --- | --- |
| Light | First | `../ux-review/v2b-intro-light-first.mp4` | `../ux-review/v2b-intro-light-first-frames.png` |
| Light | Repeat | `../ux-review/v2b-intro-light-repeat.mp4` | `../ux-review/v2b-intro-light-repeat-frames.png` |
| Dark | First | `../ux-review/v2b-intro-dark-first.mp4` | `../ux-review/v2b-intro-dark-first-frames.png` |
| Dark | Repeat | `../ux-review/v2b-intro-dark-repeat.mp4` | `../ux-review/v2b-intro-dark-repeat-frames.png` |

The capture script sets the OS to the opposite theme to exercise the saved app
override, then restores the previous app and system settings. Additional captures
cover reduced motion, tap skip and the existing navigation flow. Native emulator
startup precedes the custom intro; recordings do not establish physical-device
frame-rate performance.

All four frame sheets were visually reviewed for seven particles, gradual inward
swirling, the E morph, the expanding rounded rectangle, shine, ring/orbit/dot and
the matching handoff. Encoded background samples stay at RGB 253 in Light and
0–5 in Dark outside the travelling edge light and app handoff; the source tokens
are exact white and black. Reduced motion shows the static mark for 0.300 s;
the skipped first intro's visible hint spans 0.675 s. Detailed samples are in
`../ux-review/v2b-frame-analysis.json` and `../ux-review/v2b-captures.json`.
The final crash buffer is empty (`../ux-review/v2b-device-crash.log`). The top-bar
mark was also visually checked in `../ux-review/ui6-topbar-{light,dark}.png`.

The already running **emulator-5556** and its data are preserved. No physical
device, commit or push was used. Earlier files are preserved; baseline hashes
and scope checks are stored in `../build/ui6-baseline.json` and
`../build/ui6-scope-check.json`. The review directory is already ignored by Git;
the requested recordings and frame sheets remain present locally.
