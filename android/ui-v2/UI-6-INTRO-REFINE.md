# UI v2 (Android run 6): intro refinement (more owner feedback; apply on top of run 5)

1. The logo badge background must match the screen. Today the "E" badge sits on its own black circle that does not match the screen background, so it looks like a separate sticker. Either remove the badge fill or make it exactly the screen colour, so logo and screen read as one surface. This applies in the intro, the top-bar logo, and the system splash.
2. Particles: use 6–7 particles, not 4. They visibly swirl around the centre (round and round, spiralling in) before forming the E. The swirl must read clearly, not as a quick jump.
3. The E forms out of that swirl.
4. After the E forms, the badge's background colour expands outward from the circle to fill the whole screen: the circle morphs into a square/full-screen rectangle (a circular-to-rect reveal, as in material container transform). The screen ends fully in the theme colour.
5. Colours are strictly inverted per theme:
   - Dark theme: black screen, white E, white ring/orbit/dot, white particles.
   - Light theme: white screen, black E, black ring/orbit/dot, black particles.
   - The accent may appear only as a subtle glow/shine, never as a mismatched fill.
6. Keep: the shine sweep, the ring draw-on, first-launch long vs repeat short, tap to skip, reduced-motion fallback.

## Checks
- Re-record android/ux-review/v2b-intro-{light,dark}-{first,repeat}.mp4 and the frame sheets (overwrite run 5's).
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home), and smoke_release.py.

Constraints: turn limit (100), so be focused. android/ only (not spike-passthrough). No physical phone. Do not commit or push.
