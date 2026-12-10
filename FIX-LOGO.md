# Use the E l e c T r o N logo as the CallScribe icon everywhere

Source: `assets/logo-source.jpg` (1080x1080, white "E" with orbit inside a white circle on black). It is the owner's own logo.

Do (free tools only: sips/iconutil on macOS, Pillow in the desktop venv):
1. Generate clean assets into `assets/`: `logo.png` (1024, keep black background), `logo-512.png`, `logo-256.png`, a rounded-square variant for macOS if needed.
2. macOS app icon: build `CallScribe.icns` from the logo (all iconset sizes 16..1024 @1x/@2x) and use it in the PyInstaller spec (BUNDLE icon) and `scripts/make_mac_app.sh`; DMG volume icon if easy.
3. Windows: `CallScribe.ico` (16,24,32,48,64,128,256) for the PyInstaller exe and the Inno Setup installer (SetupIconFile, UninstallDisplayIcon) if the installer exists.
4. Tray/menu-bar icon and the desktop web UI favicon + header logo: use the logo (tray at small size must stay readable; on macOS a template/monochrome variant is fine).
5. Android: adaptive launcher icon (foreground = the white E with orbit, scaled into the 66dp safe zone; background = black), legacy mipmaps for all densities, round icon, monochrome themed icon for Android 13+. Notification small icon: white silhouette of the E on transparent.
6. README: show `assets/logo-256.png` centered at the top above the title.

Do not commit, push or tag. Done when desktop pytest, Android unit tests + lint + assembleRelease pass and the icons render (check one generated mipmap/icns visually by writing a preview PNG to assets/preview-icons.png).

7. GitHub social preview: `assets/social-preview.png`, 1280x640, black background, logo on the left, "CallScribe" + "Free, private AI call recorder · Mac · Windows · Android" on the right in white.
8. Menu-bar/tray: a simplified monochrome template version (white E + orbit, transparent) so it looks right in light and dark menu bars.
