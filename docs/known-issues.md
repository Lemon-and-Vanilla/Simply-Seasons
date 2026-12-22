# Known issues

## Game tests that fail by chance

The suite stops at the first failure, so run a few test classes at a time (`-Ptests=A,B`). Before blaming a
change, rerun the failing test alone a few times and compare with the previous version.

- **TreeMeltTest** ("Snow under leafy trees didn't outlast the open snow: 6 vs 6 days"): also failed 1 of 3 runs
  on unmodified 1.0.24. It counts whole days, and the snow left lands right on its 0.5-layer cutoff.
- **XaeroMapTest** (melted snowy plains count, needs > 1500): fails about half the time, always at 1343-1344.
  It counts pixels the map has drawn so far, so it depends on timing.
- **FarTerrainTest** with Distant Horizons ("far terrain is redrawn though nothing changed", 2 redraws, limit 1):
  failed 1 of 2 on 1.0.29 and 2 of 3 on 1.0.30. Likely cause: the test thaws at 16x, so far lakes still change
  in its "quiet" minute. Not fixed.
- **SeasonalWorldTest** ("Hot biome mid-winter should be about 55 F: 99.98"): seen once, 2026-12-22, with other games running. In
  single-player the player's game and the server share one calendar. Right after a jump in time the player's side still has the old
  clock and sets the season back for up to a second, and the test looked just then. In 1.0.0 too; harmless in play.
- **MeltTest** used to fail now and then (it looked too rarely to catch the half-melted pond). Fixed 2026-12-13
  (12 of 12 passed since), so a failure there now deserves a real look.

## In the game

- Xaero's World Map: on first load, snow saved on the map outside snowy biomes is drawn as grass, since the map
  never saved what was under it. Each area becomes exact the next time you pass by.
- Far terrain (Distant Horizons) snow is an estimate for open ground, so a patch under trees or behind a wall can
  look a little different up close.
- `/season` is also the command name Fabric Seasons uses; installing both mods isn't supported.

## Test setup

- The dummy server uses port 25599, which a benchmark server in `C:\mc-bench` may already be using. Use another
  port in a copy of the project if so.
- `./gradlew clean` can fail while OneDrive has files in `build/` open. Delete `build/resources`, `build/classes`
  and `build/libs` instead.
- Very long shell commands get rejected. Write the script to a file and run that.
