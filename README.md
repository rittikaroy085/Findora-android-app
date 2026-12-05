# Findora for Android
Native app: indexes the phone's whole gallery (photos + videos) on-device with CLIP ViT-B/32 (ONNX Runtime) and searches it with plain sentences. Nothing is uploaded.

## Get the APK link (GitHub)
1. Create a new **public** GitHub repo (e.g. `findora-android`). Upload everything in this folder to it, including the hidden `.github` folder, on the `main` branch.
2. Open the repo's **Actions** tab. "Build Findora APK" starts by itself (about 10-15 min). It exports the model, builds the app and publishes it.
3. Your permanent link: `https://github.com/<your-username>/findora-android/releases/latest/download/Findora.apk`
4. On an Android phone open the link, download, and allow "Install unknown apps" when asked.

## Notes
- First launch copies the model (~100 MB) and starts indexing, newest photos first. It resumes next time the app opens. Keep the app open while it indexes.
- Choose "Allow all" for photo access so the whole gallery is searchable.
- This is a debug-signed APK for direct sharing. Play Protect may warn; that is expected for apps outside the Play Store.
- Tune `MIN_SCORE` in `VM.kt` if "no match" triggers too often or too rarely.
