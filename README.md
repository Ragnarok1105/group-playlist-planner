# Group Playlist Curator

A Java terminal app for groups to submit songs, rate each other's picks, and build a playlist for an event.

V5 adds direct playlist creation in Spotify. See the [changelog](CHANGELOG.md) for earlier CLI snapshots.

## The Problem

When one person controls the music, the playlist reflects their taste. This app gives everyone a turn to suggest songs and lets the group's votes guide what makes the final list.

## How It Works

![System diagram showing the terminal workflow, catalog providers, JSON storage, and playlist options](docs/cli-system.svg)

1. Create an event, add at least two participants, and choose a submission limit.
2. Search for a song or artist on Spotify, then pick a numbered result. The app looks up the genre and explains its source. You can also enter a song, artist, and genre manually.
3. Pass the terminal around. Each person rates the other participants' songs from 1 to 5. The rating screen shows the song and genre without the submitter's name.
4. After all votes are in, open **Results and export**. Choose **Curate with Spotify discoveries** to keep some highly rated submissions and add new tracks from the group's preferred artists and genres. Choose **Rank submitted songs** for a playlist made from the group's picks, including when Spotify is unavailable.
5. Review the complete curated track list before choosing whether to create a private Spotify playlist. A text export is also available under `exports/`. Sessions and discovery candidates save to `data/`.

Curated playlists can contain 10 to 50 tracks and reserve roughly 30% of requested slots for rated submissions from different people. Discovery uses the strongest artist and genre preferences, deduplicates against submissions, and limits repetition. Each suggestion explains why it was selected and is marked unrated. If the app finds fewer than 10 eligible tracks, it reports the shortfall and returns to the menu.

## Setup

Install a **JDK 21 or newer** and verify that `javac -version` works in your terminal. Gson is bundled in `lib/`.

```text
git clone https://github.com/Ragnarok1105/group-playlist-planner.git
cd group-playlist-planner
```

### Enable Spotify search and automatic genre lookup

**Use your own Spotify app credentials.** The `Search Spotify` option appears only when the app loads both a Client ID and a Client Secret.

1. Open your app in the Spotify Developer Dashboard and find its Client ID and Client Secret.
2. Copy `.env.example` to a new file named `.env` in the project folder next to `run.ps1`.
3. Fill in `SPOTIFY_CLIENT_ID` and `SPOTIFY_CLIENT_SECRET` with your own values. Set `SPOTIFY_MARKET` to your two-letter market code, such as `US`.
4. Restart the CLI. When it says `Spotify settings loaded.`, choose **Submit a song**, select a participant, and choose **Search Spotify**. Selecting a result runs the automatic genre lookup.

Keep `.env` on your computer and commit only the blank `.env.example` template. If your `.env` is elsewhere, use the launch options below.

### Run the CLI

Run from this folder in **Windows PowerShell**:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1
```

Use `-Config 'C:\path\to\.env'` if the file is elsewhere.

Run from this folder in **macOS, Linux, or WSL**:

```bash
bash run.sh
```

Use `bash run.sh --config /path/to/.env` if the file is elsewhere.

Without credentials, start the same way and use manual entry followed by **Rank submitted songs**. Previously saved discovery results can also be reopened offline.

## Listen on Spotify

On the Spotify Developer Dashboard for the app that supplies your Client ID,
confirm that `http://127.0.0.1:8088/callback` is saved under **Redirect URIs**.
V5 listens on port 8088 during sign-in. If the app is in Development Mode,
use a Spotify account with access to the developer app.

After curation, review all the proposed tracks and answer **yes** to **Create
this playlist in Spotify?** Sign in as the host and approve access. The CLI creates
a private playlist in that account and prints an **Open in Spotify** link. It
uses your existing Client ID for sign-in and does not save the user token.

If a manually entered song cannot be matched to a single Spotify result, the
CLI identifies it and offers the complete text export. Answer **no** or press
Enter at the Spotify prompt to skip sign-in and go directly to the text export
option.

## Example

Create a two-person event. Submit `Ilahi` in the genre `Bollywood` for one person and `HIM.` in `Punjabi` for the other. Give `Ilahi` a 5 and `HIM.` a 4. The submitted-song ranking prints both in that order with their scores. If Spotify is configured, choose the curated option and request 10 tracks to search for more Bollywood and Punjabi music based on the votes.

## Code and Tests

- `Main.java` reads terminal input and calls the app logic.
- `Session.java` controls submission limits, voting rules, and ratings. `SessionStore.java` handles JSON saves and text exports.
- `SpotifySearch.java` retrieves catalog entries. `GenreLookup.java` and its helpers use catalog and artist metadata to label genres. If there is no reliable match, the song is marked unclassified.
- `PlaylistCurator.java` ranks artist and genre preferences, retrieves candidates, and selects tracks for the requested length.
- `SpotifyPlaylist.java` signs in the host, creates a private playlist, and adds the reviewed tracks in order.

Run `powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1 -Test` on Windows or `bash run.sh --test` on macOS/Linux. The checks use test catalogs and require no Spotify credentials.

## Roadmap

- [x] CLI MVP with manual song entry, group voting, JSON saves, and text exports.
- [x] Schedule feature: Spotify catalog search and automatic genre lookup in the terminal.
- [x] Schedule feature: Discover tracks based on the group's artist and genre ratings.
- [ ] Add voting on discovered songs.
- [x] Create a private Spotify playlist after the host reviews and approves the track list.

The [original mockup](docs/CS193_Final.png) and [Eisenhower matrix](docs/eisenhower-matrix.png) record the planning stage.

This app is designed for a group sharing one computer. Terminal scrollback and saved files remain readable by people with access to the machine.
