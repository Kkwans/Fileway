# Android media UI assets

The phone/tablet media UI uses Android's native system font, following Fileway's
existing typography, and the icon sources used by its approved visual reference.
File browsing, the existing player and Android TV keep their own resources.

- `app/src/main/res/drawable/media_ic_*.xml`: original Phosphor Icons vector
  paths from `@phosphor-icons/react` 2.x, regular and semantic filled variants,
  adapted to Android VectorDrawable's 256-unit viewport without redrawing.
  Licensed under MIT; see `phosphor-icons.txt`.

The icon license notice is distributed with the project. Media artwork comes from
the existing authorized media pipeline; screenshot crops and reference posters
are not bundled as product artwork.
