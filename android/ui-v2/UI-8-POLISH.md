# UI v2 (Android run 8): design polish from the owner's hands-on review

The owner used the build and is not happy with the polish: "things don't feel set; make it natural, lovely; don't just put anything". Fix every point below. Then do a careful screen-by-screen design QA pass (spacing, alignment, hierarchy, consistency) on EVERY screen in light and dark, Hindi and English.

## Owner's points
1. Permission "Allow" buttons: no pill/stadium shape. Use a standard button with a small corner radius (10–12 dp), and use it consistently across the app.
2. Background/battery step: once background use is allowed, do not keep showing the "Allow background recording" button. Show a clear ON state instead: a check row "Allowed ✓", or a switch shown as on that opens the system page if tapped. Same pattern for every permission/step that becomes granted.
3. App language screen: the title, "Choose…" text and the radio options are misaligned. Align everything to one left keyline, with consistent paddings. Check every sub-screen for the same issue.
4. Two Electron logos in the top bar (one left, one right) is wrong. Keep only ONE:
   - the left logo + "CallScribe" title as the brand;
   - the right side uses a plain menu icon (≡ or a small avatar), NOT a second E logo, to open the drawer.
5. Developer options warning: present it calmly and properly. Use a compact info row/banner with an icon, a one-line explanation and an "Open settings" text button, plus dismiss. No big alarming card.
6. Home status items ("Auto-record OFF", calling-app status, etc.):
   - present them as tidy status rows with switch-style or chevron affordances that open the relevant setting screen;
   - not as stacked red text cards;
   - a clear single summary line at the top: "Auto-record: On for phone calls · WhatsApp off".
7. Calls screen:
   - The filter chips under the search (All / Phone / WhatsApp / WhatsApp Business …) are congested. Give them proper spacing, a single scrollable row, and consistent chip height, or use the Phone/WhatsApp tabs with Business as a sub-filter.
   - Redesign the search bar: a Material 3 SearchBar look, a leading search icon, a clear button, proper height and corner radius, matching the theme.
8. Settings bottom: the "Personalize" (or any bottom) button sits too close to the navigation bar. Add proper bottom insets (WindowInsets.navigationBars plus 16–24 dp). Check all screens for edge-to-edge inset issues.
9. Phone calls (built-in recorder) screen is cluttered. Redesign it naturally:
   - a header status ("Phone calls are recorded by your phone ✓ / not imported");
   - one primary switch "Import automatically";
   - a short explainer in a muted style;
   - an "Import older recordings (N)" row;
   - an "Open phone recorder settings" row;
   - no "Recommended for SIM calls · automatic import" red text clutter.

## Design QA rules
- One keyline: 16 dp screen padding, 8/12/16/24 spacing scale.
- Rows are 56–72 dp. Section headers are small caps in a muted colour.
- Max one primary button per screen. Secondary actions are text buttons or rows.
- No red unless it's an error. Status uses a small coloured dot plus text.
- Every screen must look right at large font sizes and in Hindi.

## Checks
- Screenshots of EVERY screen in light and dark → android/ux-review/v2d-*.png, plus contact sheets v2d-preview-{1,2,3}.png.
- Write android/ux-review/V2D-QA.md listing each owner point with before/after file names.
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home) and smoke_release.py.
- New Robolectric tests need @ConscryptMode(ConscryptMode.Mode.OFF).

Constraints: turn limit (100), so be focused. Do points 1–9 first, then the QA pass. android/ only (not spike-passthrough, not web/). No physical phone. Do not commit or push.
