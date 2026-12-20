# Putting Simply Seasons on Modrinth

Everything to fill in on modrinth.com, in the order Modrinth asks for it.

## 1. Before uploading

- [ ] Put your author name in `gradle.properties` (`mod_author=`), then rebuild. It shows in the mod list and in
      the license inside the jar. Until then the jar says `YOUR_NAME`.

## 2. Create the project

| Field | Value |
|---|---|
| Name | Simply Seasons |
| URL | `simply-seasons` (free on 2026-12-16; the jar's homepage link points here) |
| Summary | Seasons you can see and hear: snow that piles up and melts, leaves that turn and fall, freezing lakes, longer summer days, and weather and sounds for every season. |
| Visibility | Your choice. Unlisted or Private lets you check the page before anyone sees it |

## 3. Project settings

| Field | Value |
|---|---|
| Icon | `docs/modrinth/icon.png` (512 × 512) |
| Description | Copy all of `docs/modrinth/description.md` |
| Categories | Decoration, Game Mechanics |
| Client side | Optional |
| Server side | Required |
| License | MIT |
| Source code, issues, wiki, Discord | Leave empty, or add your own links |

## 4. Gallery (optional but recommended)

Screenshots from your own game show it best. Good ones: an autumn forest, a snowy village in a blizzard, a
frozen lake in spring with the ice going from the edges, Distant Horizons terrain under snow, and the settings
screen. Your resource pack changes how leaves look, so take them without it, or say it's in use.

## 5. Upload the version

| Field | Value |
|---|---|
| File | `build/libs/simply-seasons-1.0.0.jar` (not the `-sources` one) |
| Version name | Simply Seasons 1.0.0 |
| Version number | 1.0.0 |
| Release channel | Release, or Beta if you'd like players to know it's new |
| Loaders | Fabric |
| Game versions | 26.4 |
| Changelog | Copy `docs/modrinth/changelog.md` |

Dependencies:

| Project | Type |
|---|---|
| Fabric API | Required |
| Mod Menu | Optional |
| Cloth Config API | Optional |
| Distant Horizons | Optional |
| Xaero's World Map | Optional |

## 6. Submit for review

Modrinth's moderators check new projects before they go public, usually within a few days.
