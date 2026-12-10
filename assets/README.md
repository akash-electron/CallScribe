# CallScribe branding

`logo-source.jpg` is the owner's original E l e c T r o N logo. Keep it as the
source of truth. Regenerate the checked-in assets from the repository root:

```sh
desktop/.venv/bin/python scripts/generate_logo_assets.py
```

The script uses Pillow and, on macOS, `iconutil`. It does not launch CallScribe,
contact a service or access a phone. Desktop and Android builds consume the
generated files without running the generator or requiring a system font.

- `logo.png`, `logo-512.png`, `logo-256.png`: black-background logo at 1024/512/256px.
- `CallScribe.icns`: all macOS iconset representations, 16–1024px at 1x/2x.
- `CallScribe.ico`: Windows frames at 16, 24, 32, 48, 64, 128 and 256px.
- `tray-template.png`: transparent white E + orbit without the enclosing ring;
  macOS applies its light/dark menu-bar tint. `tray.png` uses the same transparent
  silhouette with a dark keyline for light and dark Windows taskbars.
- `social-preview.png`: 1280×640 GitHub social preview, ready for manual upload
  under repository Settings → General → Social preview.
- `preview-icons.png`: decoded ICNS/ICO, generated Android mipmaps, adaptive safe
  zone and menu-bar samples on light/dark backgrounds.

Runtime copies live in `desktop/callscribe/{icons,web}`. Android legacy and round
icons cover ldpi–xxxhdpi, including tvdpi; adaptive foregrounds use a 108dp transparent canvas with
the E + orbit inside the central 66dp circle. Android 13+ reuses that alpha mask
for themed icons. The notification vector is a white E silhouette on transparent.
