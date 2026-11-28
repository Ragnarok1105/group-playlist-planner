# Regression checks

Run `bash run.sh --test` in Ubuntu or `powershell -ExecutionPolicy Bypass -File .\run.ps1 -Test` in PowerShell, from the repository root. `PlannerTest.java` runs executable checks without JUnit.

- Reject empty participant names, invalid menu choices, and invalid ratings.
- Enforce submission limits and prevent self-ratings and repeated votes.
- Check averages, ties, unrated songs, and duplicate song submissions.
- Check participant representation with small and large playlist capacities.
- Save and reload a session without losing submissions or ratings.
- Export the selected tracks and walk through a complete group session.

The current test runner passes 28 checks. A separate terminal walkthrough verified the complete create/submit/vote/export flow and loading the saved results. The CLI and test runner were executed on Windows; WSL was not accessible to the build environment.
