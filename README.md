# Group Playlist Curator

This branch starts a fresh CLI implementation of the same group playlist idea. V1 begins with session setup and manual song entry. Each later milestone adds one part of the workflow.

Create an event and add participants. Enter song titles, artists, and genres manually. The app saves sessions in `data/` and can reopen them.

Install JDK 21 or newer. Open this folder in PowerShell and run `powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1`. On Linux or macOS, run `bash run.sh`.

## Implementation plan

- [x] V1. Create and reopen sessions, register participants, and enter songs manually.
- [ ] V2. Find and select songs with Spotify search.
- [ ] V3. Look up genres automatically and show the source.
- [ ] V4. Collect group votes and curate a playlist from the top artists and genres.
