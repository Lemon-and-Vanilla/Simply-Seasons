# Simply Seasons

A Fabric mod for Minecraft 26.4 (Java 25+) that adds seasons you can see and hear: snow that piles up and melts,
seasonal grass and leaf colors, freezing lakes, seasonal weather, longer summer days, and ambient sounds. It is
meant to be **visuals and ambience only**: by default the seasons don't affect players.

The owner's goal is a Fabric server running this mod together with Distant Horizons and performance mods
(Lithium, C2ME, ScalableLux; Sodium and Iris on the client). It is being prepared for a first public release on
Modrinth as Simply Seasons 1.0.0.

Before starting, read `docs/progress.md`, `docs/decisions.md` and `docs/known-issues.md` (all kept short).

## Rules

**Working with the owner**
- Write to them in plain, short language. They are not a programmer.
- Changes to how the game looks or plays need their say first. Pure speedups go in their own version and must not
  change how anything looks or plays. Work on compatibility with another mod: check with them before building it.
- Bump `mod_version` in `gradle.properties` for every jar handed over (1.0.0, 1.0.1, ...), and clear older jars out
  of `build/libs`.
- Commit or push only when asked (the project isn't in Git yet).

**Safety**
- No downloads without their explicit OK (name, source, size). Distant Horizons' updater and Mod Menu's update
  check stay off in tests.
- Never accept the Minecraft EULA for them. Never edit their resource pack or their Modrinth profiles (reading and
  copying jars from them is fine).
- Stop only programs you started, by their process or task id. Never stop their game, or anything else running
  (for example benchmarks in `C:\mc-bench`). Heavy test runs can skew a benchmark that's running: ask first.

**Doing the work**
- Every task, and every brief to a worker agent, says what "done" means as a check that can be run or seen
  ("Done when: SettingsScreenTest passes", "Done when: the jar contains assets/simplyseasons/icon.png").
- Check results yourself before accepting them, including a worker agent's report. If a check fails, say so with
  the output. Before saying something isn't there, look at the full search output, not a shortened one.
- Hand work to agents only when it can run separately from the rest. Connected work (a rename that touches saved
  data, say) stays in the main session. For a second opinion on a change, use the `reviewer` agent.
- Game tests: `./gradlew runClientGameTest -Ptests=A,B`, a few classes at a time. Some fail by chance (see
  `docs/known-issues.md`): rerun and compare with the previous version before blaming a change.
- When something went wrong or took much too long, suggest the smallest change to this file or a skill that would
  have prevented it (the `reflect` skill), and wait for the owner's OK before applying it.
- Keep `docs/` up to date: progress at the end of a piece of work, decisions when the owner decides something,
  known issues when you find one.

## Folder map

| Path | What's there |
|---|---|
| `src/main/java/com/seasons/` | Runs on both sides. `SeasonsMod` (start-up), `Legacy` (carries over data from the old `seasons` ID) |
| `  config/` | `SeasonsConfig`: every setting, saved to `config/simplyseasons.json` |
| `  season/` | Calendar, temperature targets, seasonal weather, day length, the saved calendar and weather log |
| `  world/` | Snow, melting, freezing, wind, drifts, plants, crops, catching up chunks that were unloaded |
| `  far/` | Biome tiles and snow forecasts sent to players for Distant Horizons terrain |
| `  network/`, `command/`, `player/`, `mixin/` | Packets, `/season`, optional player temperature, changes to Minecraft code |
| `src/client/java/com/seasons/client/` | Client only: colors, snowy leaves, HUD, sounds, particles, debug panels (J, K) |
| `  compat/` | Distant Horizons (`dh/`), Xaero's World Map (`xaero/`), Mod Menu and Cloth Config settings screen |
| `src/gametest/` | Automated in-game tests (`runClientGameTest`; `-PwithDh`, `-PwithXaero`, `-PwithSodium`, `-PwithCloth`) |
| `src/dummyserver/` | Development only: a server full of fake players, for timing (`runDummyServer`) |
| `libs/` | Cloth Config and Mod Menu jars, only to compile against |
| `docs/` | Progress, decisions, known issues, plans; `docs/modrinth/` has the page text, changelog, icon and upload checklist |
| `run/` | The dev game and server folder (EULA accepted there by the owner) |
| `fabric-26.3/` | An older copy of the project for Minecraft 26.3. Not built or used |
