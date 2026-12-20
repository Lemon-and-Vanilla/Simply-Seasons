# Decisions

Newest first. Each says what was decided and why.

- **2026-12-16: First public release is Simply Seasons 1.0.0, mod ID `simplyseasons`, MIT license.** "Seasons"
  sat too close to Fabric Seasons and Serene Seasons, and Fabric Seasons uses the ID `seasons`, so both couldn't be
  installed together. Old worlds and settings carry over (`Legacy.java`, which must stay). The owner fills in the
  author name themselves. Package names stay `com.seasons`.
- **2026-12-13: Settings can be changed in game** with Mod Menu and Cloth Config, both optional. On someone else's
  server only the Display & sound settings matter; the server keeps its own file.
- **2026-12-13: Longer summer days and shorter winter days, by changing the speed of the world clock** (the
  owner's idea), not by bending the sun. A full day stays 20 minutes. On by default (`seasonalDayLength`). The one
  approved exception to "doesn't affect players", since winter nights are really longer. See
  `docs/day-length-plan.md`.
- **2026-12-12: Visuals and ambience only.** The seasons don't affect players by default
  (`enablePlayerTemperature` off, and older settings files switched off once). Crops still grow slower in the cold:
  the owner chose to keep that.
- **2026-12-12: Speedups are released separately** from features, and must not change how anything looks or plays.
- **Xaero's World Map is drawn without the seasons**, because it keeps a saved picture of everywhere, which would
  become a patchwork of seasons. Distant Horizons terrain does follow the seasons.
