# Group Playlist Curator

A Java terminal app for groups to submit songs, rate each other's picks, and build a playlist for an event.

See the [changelog](CHANGELOG.md) for the V1–V4 snapshots and what each version added.

## The Problem

When one person controls the music, the playlist reflects their taste. This app gives everyone a turn to suggest songs and lets the group's votes guide what makes the final list.

## How It Works

![System diagram showing the terminal workflow, catalog providers, JSON storage, and playlist export](docs/cli-system.svg)

1. Create an event, add at least two participants, and choose a submission limit.
2. Search for a song or artist on Spotify, then pick a numbered result. The app looks up the genre and explains its source. You can also enter a song, artist, and genre manually.
3. Pass the terminal around. Each person rates the other participants' songs from 1 to 5. The rating screen shows the song and genre without the submitter's name.
4. After all votes are in, open **Results and export**. Choose **Curate with Spotify discoveries** to keep some highly rated submissions and add new tracks from the group's preferred artists and genres. Choose **Rank submitted songs** for a playlist made from the group's picks, including when Spotify is unavailable.
5. Export the list as a text file under `exports/`. Spotify links appear for catalog tracks. Sessions and discovery candidates save to `data/`, so you can reopen them later.

Curated playlists reserve roughly 30% of requested slots for rated submissions from different people. Discovery uses the strongest artist and genre preferences, deduplicates against submissions, and limits repetition. Each suggestion explains why it was selected and is marked unrated. If there are too few matches, the output shows how many tracks it found.

## Setup

Install a **JDK 21 or newer** and verify that `javac -version` works in your terminal. Gson is bundled in `lib/`.

```text
git clone https://github.com/Ragnarok1105/group-playlist-planner.git
cd group-playlist-planner
```

For Spotify, copy `.env.example` to `.env` and set `SPOTIFY_CLIENT_ID`, `SPOTIFY_CLIENT_SECRET`, and your two-letter `SPOTIFY_MARKET`. The app can also read an existing settings file using the optional launch argument below. Keep the credentials local.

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

Without credentials, start the same way and use manual entry followed by **Rank submitted songs**. Previously saved discovery results can also be reopened offline. Text exports contain track information and links. Adding the list to a Spotify account is a separate step.

## Example

Create a two-person event. Submit `Ilahi` in the genre `Bollywood` for one person and `HIM.` in `Punjabi` for the other. Give `Ilahi` a 5 and `HIM.` a 4. The submitted-song ranking prints both in that order with their scores. If Spotify is configured, choose the curated option and request 10 tracks to search for more Bollywood and Punjabi music based on the votes.

## Code and Tests

- `Main.java` reads terminal input and calls the app logic.
- `Session.java` controls submission limits, voting rules, and ratings. `SessionStore.java` handles JSON saves and text exports.
- `SpotifySearch.java` retrieves catalog entries. `GenreLookup.java` and its helpers use catalog and artist metadata to label genres. If there is no reliable match, the song is marked unclassified.
- `PlaylistCurator.java` ranks artist and genre preferences, retrieves candidates, and selects tracks for the requested length.

Run `powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1 -Test` on Windows or `bash run.sh --test` on macOS/Linux. The checks use test catalogs and require no Spotify credentials.

## Roadmap

- [x] CLI MVP with manual song entry, group voting, JSON saves, and text exports.
- [x] Schedule feature: Spotify catalog search and automatic genre lookup in the terminal.
- [x] Schedule feature: Discover tracks based on the group's artist and genre ratings.
- [ ] Add voting on discovered songs.
- [ ] Create a playlist directly in a Spotify account.

The [original mockup](docs/CS193_Final.png) and [Eisenhower matrix](docs/eisenhower-matrix.png) record the planning stage.

This app is designed for a group sharing one computer. Terminal scrollback and saved files remain readable by people with access to the machine.
