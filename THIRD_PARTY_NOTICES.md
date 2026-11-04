# Third-party notices

## Battery Archeologist

- Licensed under GPL-3.0; see `LICENSE`.
- This project reuses code and design from Traffic Light by the same author.

## Battery Historian

- Source: https://github.com/google/battery-historian
- Fork used: https://github.com/itachi1706/battery-historian (commit 6da43a3)
- Copyright 2016 Google Inc.
- Licensed under the Apache License, Version 2.0.
- The full source is vendored in `third_party/battery-historian/` for reference
  and for the development-only golden oracle. Its LICENSE file is included.

## Coil

- Source: https://github.com/coil-kt/coil
- Copyright Coil contributors.
- Licensed under the Apache License, Version 2.0.
- Used to load per-app icons asynchronously from `PackageManager`.

## Shizuku

- Source: https://github.com/RikkaApps/Shizuku
- Copyright RikkaApps and contributors.
- Licensed under the Apache License, Version 2.0.
- The APK is a development artifact under `tools/shizuku/` and is not committed.

## Traffic Light

- Source: https://github.com/leekleak/traffic-light
- Copyright the Traffic Light authors.
- Licensed under GPL-3.0.
- Same author and same project license as Battery Archeologist. Code and design
  may be reused freely, with attribution preserved in the repository history.
- The Shizuku permission screen layout and vector icons are adapted from Traffic
  Light's `UsagePermissionRequest.kt`.
- The bundled `google_sans_flex.ttf` font comes from Traffic Light.
- Google Sans Flex, Copyright 2015 Google LLC. Licensed under the SIL Open Font
  License, Version 1.1 (https://openfontlicense.org); the copyright, trademark
  and license records are retained in the font's `name` table.
- The bundled copy is axis-pinned to the weights this app uses, which shrinks it
  from 1.4 MB to 240 KB. Regenerate it from the pristine variable font:

  ```bash
  python3 -m fontTools.varLib.instancer google_sans_flex.ttf \
    wdth=100 GRAD=0 ROND=0 slnt=0 wght=400:700 \
    -o app/src/main/res/font/google_sans_flex.ttf
  ```
