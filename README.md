# Group Playlist Planner

A Java project for CS 193 that lets friends put together a playlist for a hangout, party, or other event.

## Problem

Whenever my friends and I get together, music is a big part of it. Usually, whoever has the aux ends up choosing what everyone listens to. I want to give everyone a say and put together a playlist that fits the occasion.

## Solution and current status

Everyone submits a few songs and takes turns rating the other submissions without seeing who picked them. The program uses those ratings to find the group's favorite songs and genres, then puts together a playlist that gives each friend some representation.

V1 is a working terminal program on one shared computer. People enter songs manually, vote, and save the final track list to a file. Sessions save automatically and can be loaded later. Connecting it to Spotify, suggesting similar songs, and letting people join from their phones are things I want to add later.

## MVP scope

- Create an event session and register participants.
- Accept song titles, artists, genres, and submitter information, with a submission limit.
- Collect ratings while hiding submitter names during voting and preventing duplicate votes.
- Calculate average song and genre ratings.
- Select highly rated songs to produce a balanced playlist with participant representation.
- Save sessions locally as JSON using Gson.
- Display final results and export the selected songs as a local playlist track list.

Ratings use a 1-5 scale. The host chooses a submission limit of 1-10 songs per person. Voting locks submissions and excludes a person's own songs. Results wait until all other songs have been rated. Ties are alphabetical by title and artist. When space allows, each person gets their highest-rated song included before remaining slots are filled by overall score. See [the V1 guide](docs/v1-guide.md) for details and limits. Participants take turns on a shared computer; anonymous voting hides names in the interface, but files and scrollback are not private.

## Future plans

- Spotify API integration to import song information and create playlists, after verifying access and supported features.
- A discovery round for similar-song suggestions.
- Mobile-web support so friends can participate from their phones.
- Additional ideas from the Schedule quadrant: event duration and explicit-content preferences, an energy curve, group vetoes, reusable groups, and a results reveal.

## Tech stack

- **Language:** Java.
- **Interface:** Terminal menu on one shared computer.
- **Java libraries:** Scanner, ArrayList, HashMap, Comparator, java.nio.file, and java.time.
- **External library:** Gson for saving and loading JSON files.
- **Storage:** Local JSON files for sessions, songs, participants, and ratings.
- **Tools:** JDK, Visual Studio Code, Git, and GitHub.
- **Data source:** Manually entered songs. Spotify API integration is planned for a future version.

## Repository structure

```text
src/        Main.java, Session.java, and SessionStore.java
tests/      Executable regression checks
lib/        Gson 2.14.0 JAR and dependency notes
docs/       Design document, matrix PDF, diagram image and editable source
data/       Local saved sessions
exports/    Generated playlist track lists
```

Generated session and export files are ignored by Git by default.

## Chunked build plan

Each milestone should end in a meaningful commit. Test each feature as it is implemented.

1. **Set up the project:** Create the GitHub repository, folder structure, VS Code environment, and README.
2. **Build the menu:** Let the user create an event session and register participants.
3. **Add song submissions:** Store song titles, artists, genres, and submitters, including a submission limit.
4. **Implement anonymous rating:** Hide submitter names during voting and prevent duplicate votes.
5. **Calculate results:** Compute average song and genre ratings.
6. **Generate a balanced playlist:** Select highly rated songs from the calculated results while representing participants.
7. **Persistence:** Use Gson to save sessions in JSON format and load saved session data.
8. **Export the playlist:** Display final results and save the selected songs as a local playlist track list.

## Design documents

- [Interface mockup draft](docs/CS193_Final.drawio): my editable draw.io file showing the welcome, event setup, song submission, and results screens.
- The system diagram still needs labeled connections, a clear entry point, and the remaining MVP steps before it is ready for submission.
- [PNG export](docs/CS193_Final.png) of the same drawing.
- [Eisenhower matrix image](docs/eisenhower-matrix.png): MVP, future features, library tasks, and features outside the scope.
- A PDF export of the matrix is still needed for the assignment's PDF submission.

![Eisenhower matrix](docs/eisenhower-matrix.png)

![Interface mockup](docs/CS193_Final.png)

## Development setup

Requires a JDK version 21 or newer. The included Gson JAR means no package manager is needed. Open this folder in VS Code with the Extension Pack for Java installed, or launch from a terminal.

**Ubuntu / WSL / macOS:**

```bash
bash run.sh
```

**Windows PowerShell:**

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1
```

The scripts compile to `out/` before launching and use the correct classpath separator for each platform. They run from the project directory so saved sessions stay in `data/` and playlists in `exports/`. Do not run the Ubuntu command in PowerShell.

**Tests:** `bash run.sh --test` in Ubuntu, or `powershell -ExecutionPolicy Bypass -File .\run.ps1 -Test` in PowerShell. The test runner covers validation, limits, ratings, averages, fair selection, JSON round trips, malformed files, and exports.

This V1 was checked on Windows with Java 25 using Java 21 compilation targets, including a full create/submit/vote/export/reload session. The Ubuntu script is provided but has not been executed in WSL in this environment.

This is a reviewable starter implementation; the milestone list above is a plan, not a claim of separate completed development commits. Read [the walkthrough](docs/v1-guide.md) and understand the code before using it for coursework.
