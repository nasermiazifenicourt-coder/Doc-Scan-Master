# Recon: CamScanner (Android) → Doc Scan Master

Sources: public Play Store / App Store listings and camscanner.com. No code, assets or text taken from the original.

Core loop: capture or pick → auto border detection → adjust corners → filter → save → PDF → share.

## Screens
| ID | Screen | Our implementation |
|---|---|---|
| S01 | Home: search, tool grid, recents, centre scan button | `Home.kt` |
| S02 | Files: folders, sort, grid/list, multi-select | `Home.kt` |
| S03 | All tools | `Home.kt` |
| S04 | Settings | `Home.kt` |
| S05 | Camera with mode strip and live border | `Camera.kt` |
| S06 | Border adjustment with magnifier | `Editing.kt` |
| S07 | Filter and enhance | `Editing.kt` |
| S08 | Document page grid, export sheet | `DocScreens.kt` |
| S09 | Page viewer | `DocScreens.kt` |
| S10 | Signature and markup | `DocScreens.kt` |
| S11 | OCR result | `DocScreens.kt` |
| S12 | QR scan / QR maker | `Camera.kt` |
| S13 | ID photo | `Editing.kt` |
| S14 | Recycle bin, app lock | `Home.kt` |
