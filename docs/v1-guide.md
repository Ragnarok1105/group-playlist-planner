# V1 walkthrough

## Files to understand

- `src/Main.java`: shows menus and gathers input. It calls the other classes rather than calculating scores in the interface.
- `src/Session.java`: holds the event, participants, songs, and ratings. This is where the submission rules, scoring, and playlist selection live.
- `src/SessionStore.java`: uses Gson to turn a session into JSON and back. It writes to a temporary file first to reduce the chance of corrupting a previous save.
- `tests/PlannerTest.java`: regression checks using plain Java rather than another testing library.

## Rules used in this version

- Two to twenty participants; each name must be unique ignoring capitalization.
- One to ten song submissions per person. People do not have to fill every slot, but each needs at least one song before voting starts.
- The same title and artist cannot be submitted twice, ignoring case and surrounding spaces. Different recordings/versions are not recognized automatically.
- Starting voting locks participants and songs. Everyone rates every other person's song from 1 to 5. No self-rating, repeated rating, or changing a submitted rating.
- You can pause voting with 0 and resume later. Changes are saved after each submission and rating.
- Results are available after all required ratings are in. A song's score is its average rating. A genre's score is the average of the scores of the songs tagged with that genre, not a sum.
- If there are enough playlist slots, select each person's best-rated song first, then fill the remaining slots from the overall ranking. Display selected tracks in score order.
- If there are fewer slots than people, select the highest-rated tracks overall and show a warning that everyone cannot be represented.
- Score ties are settled alphabetically by title, then artist. Genre ties are alphabetical.
- This produces a mix of songs; it does not restrict the playlist to a single winning genre.

These are starting design choices to review and adjust, not requirements from Spotify.

## Limits

There is no Spotify connection, music playback, recommendation service, web interface, or account system. Voting hides submitter names on screen and adds blank lines between turns, but terminal scrollback and JSON files are readable. Friends must cooperate; this is not secure anonymous voting. Local session files should not be published.

## Try it

1. Create an event with a one-song limit and two participants.
2. Submit one different song under each name.
3. Start voting, confirm the submission lock, and let each friend rate the other's song.
4. Choose results and a playlist size of two. Export it.
5. Exit, launch again, and load the same event. Confirm the ratings and results are still there.

## Review questions

Before using this for your course project, trace these behaviors yourself: where a duplicate rating is rejected, why score averages are computed rather than stored, how one song per participant is selected, and how a loaded session is validated. Review the course rules on assistance and be prepared to explain or change the code yourself.
