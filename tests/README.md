# Terminal app checks

Run the test command in the root README. The checks need no Spotify credentials.

- PlannerTest covers submission and voting rules, ranking, JSON saves, and exports.
- GenreLookupTest checks automatic genre matching with local test providers.
- CurationTest checks discovery ranking, artist diversity, provider failures, and saved results.
- TerminalFlowTest drives menu input through search, voting, curation, export, reload, offline ranking, and the Spotify approval prompt.
- SpotifyPlaylistTest uses a mock Spotify server to verify sign-in, private playlist creation, track order, and error handling.
