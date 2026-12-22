# Progress

_Last updated 2026-12-16._

## Where it stands

- **Version:** Simply Seasons 1.0.1, built as `build/libs/simply-seasons-1.0.1.jar`. Not uploaded yet. Compared with 1.0.0 only one fix:
  plants buried by snow in naturally snowy land grow back in summer (they waited for 8 C, its summers peak at 7; now 5 C is enough there).
- **Features:** done. Calendar and climate, snow and ice, plants and colors, seasonal weather, day length,
  ambience, Distant Horizons and Xaero support, in-game settings (Mod Menu and Cloth Config).
- **Test versions** went up to 1.0.31 under the old name and ID (`seasons`). Old worlds and settings carry over
  (tested 2026-12-16 with a winter world: calendar, weather log, all chunk records and buried plants).

## Before the Modrinth upload

- [ ] Owner fills in `mod_author` in `gradle.properties` (still `YOUR_NAME`), then rebuild.
- [ ] Run the game tests on the renamed mod (sounds and snowy-leaf textures moved). Held back on 2026-12-16
      because a benchmark was running in `C:\mc-bench`.
- [ ] Optional: gallery screenshots, taken in the owner's game.
- [ ] Owner uploads, following `docs/modrinth/upload-checklist.md`.

## Not tested yet

- On the owner's real server, with their full mod list, across a season change.
- With shaders (Iris, Euphoria Patches), and sunsets on Distant Horizons terrain.

## Ideas on hold (owner to decide)

- Git, for history and backups.
- Make the flaky tests reliable (see known issues).
- Retry a far-terrain tile that fails to load. Per-leaf autumn colors on Distant Horizons terrain.
