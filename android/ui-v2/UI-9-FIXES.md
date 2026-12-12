# UI v2 (Android run 9): the owner's review, round 2

The owner's screenshots are in android/ux-review/owner-drawer-footer.png and android/ux-review/owner-calls-empty.png. Look at them first.

## 1. Drawer → screen → Back must return to the OPEN drawer
Today, opening Appearance (or any item) from the right drawer and pressing Back (system back, gesture, or the top-bar arrow) lands on the underlying page with the drawer closed.
- Remember that the screen was opened from the drawer (a nav argument or a saved state flag).
- On Back, pop to the previous route AND re-open the drawer in the same state, without flicker or replaying the slide-in from scratch.
- Screens opened from Settings still go back to Settings.
- Add a test.

## 2. Drawer footer looks unbalanced
Today the footer shows a GitHub icon, "☆ Star" and an Instagram icon with mismatched sizes and weights, and "Made with care · Built by Electron".
- Redesign it as one tidy row of three equal icon buttons (GitHub, Star, Instagram): the same 40–48 dp touch size, the same icon size (22–24 dp), the same style (outlined or tonal), and evenly spaced. Labels are content descriptions; no mixed text+icon.
- Below the row, centred: "Made with ❤️ · Built by Electron" (the owner wants the heart, not "care").
- Add proper bottom inset spacing above the gesture bar.

## 3. Calls screen: tabs, search and empty state are stuck together
- Add 12–16 dp of vertical space between the tabs and the search bar, and between the search bar and the content.
- The search bar must not touch the following card.
- The empty state should NOT be a filled card right under the search. Use a centred empty state in the middle of the available space:
  - a larger, softly tinted icon;
  - a title "No calls yet";
  - a muted one-line subtitle, which differs per tab:
    - Phone: "Phone calls recorded by your phone will appear here"
    - WhatsApp: "Turn on WhatsApp recording to save calls here"
  - an optional text button to the relevant setting.
- Tabs: a proper Material 3 PrimaryTabRow with the indicator matching the content width or a full-width underline, the theme colours, and enough top spacing from the header.

## 4. Self-QA, mandatory
For each changed screen (drawer open, drawer footer, back-from-Appearance → drawer, Calls empty Phone, Calls empty WhatsApp, Calls with items), take full-size screenshots in light and dark on emulator-5554: android/ux-review/v2e-*.png, at 1080×2400, not contact sheets.
Compare them against the owner screenshots and confirm in android/ux-review/V2E-QA.md that each issue is fixed.

## Checks
Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home) and smoke_release.py. New Robolectric tests need @ConscryptMode(ConscryptMode.Mode.OFF).

Constraints: turn limit (100), so be focused. android/ only (not spike-passthrough, not web/). No physical phone. Do not commit or push.
