# Doc Scan Master

Offline Android document scanner (Kotlin, Jetpack Compose). Bangla default UI with English.

**Features:** camera scan and gallery import with auto border detection and manual crop correction (crop preview after every capture/import; the Auto button cycles border proposals), multi-page documents, continuous scanning, per-page filters and adjustments, OCR (English + Bangla, Tesseract), PDF/JPG/TXT/Word export, searchable and password-protected PDF, annotations, signature, watermark, ID-card/book/QR modes, folders, trash, app PIN, Google ML Kit "Smart scan".

**Border detection:** learned corner model (DocAligner, Apache-2.0, run with OpenCV DNN) first, then classical edge/contour candidates as fallback.

## Build
```
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease
```
Release builds are signed with the debug key; create your own keystore before publishing to Google Play (use `./gradlew bundleRelease` for an AAB).

## Credits
OpenCV, Tesseract (Tesseract4Android), Google ML Kit, DocAligner by DocsaidLab (Apache-2.0), CameraX, Coil.
