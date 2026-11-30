# Group Playlist Curator

Create an event and add participants. Search Spotify to find a song, choose a numbered result, and look up its genre automatically. Manual entry remains available. The app saves sessions in `data/` and can reopen them.

Install JDK 21 or newer. Open this folder in PowerShell and run `powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1`. On Linux or macOS, run `bash run.sh`.

For Spotify search, copy `.env.example` to `.env` and fill in the credentials from your Spotify developer app.

Genre lookup runs after you select a Spotify result. It checks available artist and catalog metadata, reports the source, and leaves unmatched tracks unclassified. Previously saved entries keep their existing labels.
