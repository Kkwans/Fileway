# Android media UI assets

The phone/tablet media UI uses the approved reference's Noto Sans SC font and
icon sources. File browsing, the existing player and Android TV keep their own
resources.

- `app/src/main/res/font/media_sans_{regular,medium,semibold}.ttf`: static
  instances at weights 400, 500 and 600 generated from the original Noto Sans SC
  variable font using fontTools' variable-font instancer, without subsetting or
  redrawing glyphs. Bold requests use the 600 instance. The font is licensed
  under SIL Open Font License 1.1; see `noto-sans-sc-OFL.txt`.

- `app/src/main/res/drawable/media_ic_*.xml`: original Phosphor Icons vector
  paths from `@phosphor-icons/react` 2.x, regular and semantic filled variants,
  adapted to Android VectorDrawable's 256-unit viewport without redrawing.
  Licensed under MIT; see `phosphor-icons.txt`.

The font and icon license notices are included in the app's license assets.
Media artwork comes from the existing authorized media pipeline; screenshot
crops and reference posters are not bundled as product artwork.
