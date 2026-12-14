# OpenNote

OpenNote is a handwriting-first notebook app for Android tablets, built with Kotlin and Jetpack
Compose and tested on Samsung Galaxy Tab tablets with the S Pen. It is a personal project and
is still experimental.

## Features

- **Writing and drawing:** pen, brush and highlighter with pressure, low-latency ink, pixel and
  stroke erasers, scribble-to-erase, palm rejection and a stylus-only mode.
- **Shapes and objects:** shape recognition and snapping, editable shapes, tables, sticky notes,
  text boxes, pictures (crop, background removal), audio and video, links between pages.
- **Lasso editing:** move, resize, rotate, recolor, group and lock; copy and paste between pages.
- **Notebooks:** page templates and paper styles, page overview, outline and bookmarks, folders,
  tags, favorites, trash, recovery points and version history.
- **Documents:** import PDF, Word, Excel, PowerPoint and OpenDocument files as pages; document
  scanner; export to PDF, images and Markdown.
- **Recognition on the tablet:** handwriting to text, handwritten formulas to LaTeX (Pix2Text
  model), page text recognition and audio transcription (Whisper model).
- **Study tools:** flashcards, quizzes, summaries and study guides with Claude Haiku using your own
  API key; scientific calculator, math symbols, ruler, set squares and protractor.
- **Reader:** PDFs from Google Drive or the tablet with an explain mode (equations, figures and
  tables explained by Claude with typeset formulas) and read-aloud with on-device neural voices
  (Kokoro-82M, Chatterbox Nano) or the tablet's own voices.
- **Sync:** Google Drive backup and sync with your own Google account, and encrypted live sync
  between your own tablets on the same Wi-Fi.

Nothing is sent anywhere unless you use a feature that needs it: Google Drive sync, Claude
features (with your own key, to Anthropic only) and one-time model downloads.

## Building

Requirements: Android Studio with Android SDK 37, and JDK 25 for Gradle (Gradle can provision it).

```
./gradlew testDebugUnitTest   # unit tests
./gradlew lintDebug           # Android lint
./gradlew installDebug        # build and install on a connected tablet
```

`local.properties` (not in Git) holds the SDK path and, optionally, a shared debug keystore:

```
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
opennote.debugKeystore=.opennote-signing/debug.keystore
```

### Google Drive

Drive sync and the reader's Drive browser use Google Play services authorization. Create an
OAuth client of type **Android** in your own Google Cloud project for the package name
`com.opennote.app` and the SHA-1 of your signing key, enable the Google Drive API, and add the
scopes `drive.file` and `drive.readonly`.

### Claude

Claude features ask for an API key from the Claude Console in the app's settings. The key is
stored encrypted with the Android Keystore and sent only to `api.anthropic.com`.

## Windows

`windows/` contains a small desktop companion that exchanges notebooks with the tablets through
Google Drive (`windows/Build.ps1`).

## License

Copyright (C) 2026 Berna Uyanık

OpenNote is free software: you can redistribute it and/or modify it under the terms of the GNU
General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version. See [LICENSE](LICENSE), and
[NOTICE.md](NOTICE.md) for an additional permission and the third-party components.

OpenNote is an independent project and is not affiliated with any other note-taking app.
