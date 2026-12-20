# Simply Seasons (Fabric, Minecraft 26.4)

A temperature-driven season cycle, made to be looked at and listened to. Seasons don't flip like a switch. Every biome's temperature
follows a smooth yearly wave, and the world reacts to that temperature a little at a time.

## How it works

**One temperature model drives everything.** Each season has a target afternoon high and
night-time low for plains, reached at the middle of the season:

| Season | Day | Night |
|---|---|---|
| Spring | 75°F (24°C) | 55°F (13°C) |
| Summer | 90°F (32°C) | 75°F (24°C) |
| Autumn | 75°F (24°C) | 55°F (13°C) |
| Winter | 30°F (-1°C) | 15°F (-9°C) |

Between those points the temperature follows a smooth curve, so late summer is already cooling
toward autumn and late winter is warming toward spring. Days peak in the early afternoon and
nights bottom out in the small hours. The result is added to vanilla's position-based biome
temperature (`BiomeMixin`), so cooler biomes keep their usual difference from plains: taiga and
mountains run colder. Hot biomes (deserts, savannas, badlands) have their own, gentler numbers
instead of vanilla's 115°F: about 55°F on a mid-winter afternoon (40°F at night) and 100°F in
mid-summer (`hotBiomeWinterDayFahrenheit`, `hotBiomeSummerDayFahrenheit`). Jungles are mostly
hot, so their winter nights stay just above freezing. All these numbers are in the config.

**Biome borders fade.** Each spot's temperature is a weighted average of the biomes within
`temperatureBlendRadius` blocks (256 by default), so the climate changes gradually as you travel.
Snow lines don't follow biome edges, small cold patches don't leave odd strips of snow, and a
river through a desert or mesa stays as warm as the land around it instead of icing over. The
server works the blends out and sends them to each player, since the client only knows the
biomes in its loaded chunks.

**Rain everywhere.** Deserts, savannas and badlands never get rain in vanilla. With their milder
seasons they now get rain like everywhere else (`rainInDryBiomes`).

**Rain and snow mix near freezing.** Precipitation doesn't switch at exactly 32°F: across a 6°F
band (30°F to 36°F, `snowLineBlendFahrenheit`) more and more spots get rain instead of snow. Near
the snow line you see sleet, and snow on the ground thins out instead of ending at a hard edge.

Vanilla systems already read biome temperature, so these follow along with no extra code:
- rain turns to snow, and back to rain, as temperate biomes cross the snow line
- newly generated chunks get snow cover in winter
- snow golems melt in summer heat

The mod adds the parts vanilla doesn't have:

| System | Behavior |
|---|---|
| **Thaw** | Snow layers shrink once the snow is above freezing and surface ice melts back to water. The warmer it is, the faster this happens, with no ceiling: a hot day can take several layers at once. The sun matters only in daytime under a clear sky, judged by the 3x3 columns above each snow layer: snow under open sky melts at full speed; each of the 8 surrounding columns with something above the snow takes off 5%; a roof, porch or tree straight above halves it; and each side touching a solid block (tree trunk, rock, wall) adds 10% and warms it a little, so snow melts away from trunks and rocks first, even just below freezing. Glass lets the sun through, and bare oaks and birches in winter and early spring give half shade. In the daytime sun, open snow feels 5°F warmer than the air (sun low) to 10°F warmer (sun overhead), so it starts melting before the air reaches 32°F; shaded snow gets less of that, and snow with a roof or leafy tree straight above it gets none (bare branches let half through), so it only feels the air. At night and under cloud there's no sun bonus, and on clear nights open snow chills. Warm rain on snow melts it fast. Snow patches melt from the edges in: each layer a snow spot stands above the bare ground or thinner snow beside it makes it melt up to 12% faster (up to 3x) when the sun is on it, and the sunlit bare ground warms it slightly; shaded edges, like the snow left under trees, don't get this, so a thick patch tapers down to the grass instead of ending in a wall. |
| **Freezing** | Water freezes faster the colder it is: a quarter of vanilla's speed just below freezing, vanilla's speed at 25°F, and three times as fast at 10°F or colder. Water under tree leaves freezes and thaws like open water. |
| **Snow pile-up** | Every snowfall adds to the pile, up to `winterSnowLayers`, whatever the temperature. The heaviest snow falls from -3°C to -10°C (27°F to 14°F); wet snow right at freezing builds up at half speed, and in deep cold the dry air gives only light snow. Falling snow buries small plants (flowers, grass, ferns, bushes, azaleas, berry bushes, saplings), which grow back in the same spot in spring. Tall flowers vanish quietly with no item drops and come back too. |
| **Snowy fields** | Snow covers open farmland, crops and all (`snowBuriesCrops`). The farmland turns to dirt under the snow. In spring it's farmland again and the crops grow back at the stage they were. Farms with a roof over them are left alone. |
| **Snow slopes** | Snow drifts deeper at the foot of 1-block steps and in 1-block dips, building them into ramps you can walk up without jumping. When the step itself is buried deep (after a blizzard), the ramp grows past a full block and a second, lower ramp forms in front of it, so the climb is still walkable (`snowSlopes`). |
| **Frozen shallows** | Seagrass that reaches the surface no longer keeps water open in winter (vanilla leaves it open): short seagrass in water one block deep, or tall seagrass in water two deep, freezes over like open water. Tall seagrass keeps its bottom half under the ice. The seagrass is back, full height, when the ice melts. |
| **Dusting** | When it starts snowing, random grass blocks switch to their snowy look before any snow layer settles, like a light dusting. It thaws once it warms up. |
| **Drifts** | Wind blows some snow up to `snowDriftDistance` blocks in under trees, overhangs, porches and cave mouths. It never gets through walls, glass or doors. Drifts build up more slowly and stay shallower the further in they are. |
| **Wind** | Snowstorms have a wind direction, most often from the west, that changes every half day. Snow piles up faster and deeper on the downwind side of walls, fences, rocks and ridges, and stays thinner on exposed hilltops (`enableWind`). |
| **Bare trees** | Oak, birch, dark oak, cherry and pale oak count as bare from late autumn to mid spring: half the snow falls through to the ground under them, and the branches give half shade, so that snow melts slower on sunny days than snow in the open. Spruce and other evergreens still catch it, so the ground under them stays thin (`bareWinterTrees`). |
| **Mud** | Snow melting off bare dirt sometimes leaves mud, which dries back to dirt once it's warm and not raining (`snowmeltMud`). |
| **Falling leaves** | In autumn, leaf litter builds up under oak, birch and other trees that drop their leaves, and up to `leafFallRadius` blocks (default 5) out from them: thick under the canopy, thinning to a light scattering at the edge. It rots away in spring and summer (`enableFallingLeaves`). |
| **Blizzards** | A thunderstorm where it's cold enough to snow is a blizzard. Snow piles up faster and `blizzardExtraLayers` higher. Twice as many snowflakes fall, faster and blowing sideways, and the HUD says "Blizzard". |
| **Catch-up** | The world keeps a short log of its weather and calendar (about a year). When a chunk loads, or comes within your simulation distance, it replays everything it missed (chunks only melt and snow live inside the simulation distance, even when the render distance is bigger): storms add snow only where it was cold enough at the time, and warm spells melt it at the live rates. Dusting, drifts, blizzards, snowy fields, ramps and frozen shallows are replayed too. New chunks replay from the start of the log, so their snow matches the land around them. At most the last `catchUpMaxDays` (40) Minecraft days are replayed, which keeps exploring cheap when seasons are long; at the default 8 days per season that's more than a whole year (0 = no limit). Lakes thaw bit by bit, from the shallows to the deep middle, the way they thaw from the edges in while you watch. Snow and ice the world generated (in snowy biomes and on peaks) are the starting point: warm days in the log melt them patchily, so the warm outer edge of a snowy biome thins out gradually instead of stopping along a smooth line. Chunks nearest the player go first, within `catchUpMillisPerTick` per tick (less in ticks that are already running long), so flying fast doesn't leave stale chunks in view. |
| **Crops** | Crops, stems, saplings and berry bushes grow at full speed when warm, slower when cool, and not at all below 0°C. Anything with a roof over it (greenhouses) is exempt. |
| **Weather** | Each season has its own (`seasonalWeather`). Spring is showery, with rain nearly twice as often as vanilla. Summer is drier, but most of its rain comes as thunderstorms. Autumn has longer grey spells, and winter gets more frequent snow with about one blizzard in an 8-day winter (some have none, some two). `/weather` works as usual, though a time given to `/weather rain` or `/weather thunder` runs at the season's pace. |
| **Day length** | Summer days are long and winter days short (`seasonalDayLength`): about 12½ minutes of day and 7½ of night at mid-summer, 8 and 12 at mid-winter, even in mid-spring and mid-autumn. A full day still takes 20 minutes. The world clock itself runs slower or faster (the speed `/time rate` sets), and nothing else in the game does, so sun, light, beds, villagers and daylight detectors stay together. A speed you set with `/time rate` lasts until the next sunrise or sunset; set `seasonalDayLength` to 0 to choose your own. If you remove the mod after a crash, run `/time rate 1` in case the last speed was saved. |
| **Sounds** | Wind howls in a blizzard, a soft breeze blows now and then from late autumn through winter, and crickets chirp on summer nights. All of it is quieter indoors and fades out underground. The sounds are ones the game already has, and follow its Weather and Ambient volume sliders (`ambientSounds`, `ambientVolume`). |
| **Leaves and fireflies** | In autumn, leaves in the color of their tree drift down from oaks, birches and dark oaks (`fallingLeafParticles`). On warm, clear summer nights a few fireflies float over the grass (`summerFireflies`). |
| **Players** | The seasons don't do anything to players by default. With `enablePlayerTemperature` on, felt temperature = air temperature + nearby heat (fire, campfire, lava, magma, lit furnaces) + leather armor (+5°C per piece). Caves stay near 12°C. Below `freezingPointCelsius` you build up vanilla freezing. Above `heatStrokeCelsius` you get hungry faster. |
| **Colors** | Grass and leaves turn fresh green in spring. In winter leaves are dull brown and grass goes dormant in patches a few blocks across: mostly pale straw, with dead brown spots and spots that still have some off-color green (`patchyWinterGrass`). In autumn grass goes golden, and leaves turn red, orange or yellow from a noise map with patches about one or two trees across (birch leans orange to yellow; spruce and mangrove stay green). Late in autumn the colors fade straight into dead brown for winter, without turning green in between. Chunks are re-rendered `colorRefreshesPerYear` times per year. Leaves with snow on them turn white. Fixed-colour leaves (cherry, pale oak, azalea, poplar) switch to a white version of their own texture. It's generated at load time from whatever leaf textures are active, so resource packs work too, and extra parts a pack adds to leaf models (like lights) are left as they are. |
| **HUD** | Shows the season, the day and the temperature, in the top-left corner. Temperatures show in °F, or °C with `"temperatureUnit": "C"`. |

Default calendar: 8 days per season, so a year is 32 Minecraft days. A new world starts in the
middle of spring (day 5 of 8), when it's mild and green, so it looks the way it was generated.
Worlds that were already being played keep their date. The calendar follows the world's time of
day, so `/time add` also moves the season forward.

## Commands
- `/season`: current season, day and air temperature (and how warm it feels, with `enablePlayerTemperature` on)
- `/season set <spring|summer|autumn|winter>` (op): jump to the start of a season
- `/season skip <days>` (op): advance the calendar
- `/season tickrate` shows the seasonal tick rate; `/season tickrate <1-100>` (op) sets it. At 10, snow falls, melts and freezes (and seasonal plants change) 10 times as fast. Saved to the config; high rates cost server performance.
- `/season reload` (op): reload `config/simplyseasons.json` and resync clients

## Temperature monitor (debug)
Press **J** (rebindable under Controls → Miscellaneous) to toggle a panel on the right side of the
screen. It shows every term of the temperature calculation where you're standing: the calendar
position, biome base temperature, seasonal and day/night offsets, height falloff, the pull of
neighbouring biomes, and the final air temperature. It also shows what follows from that: precipitation type, whether snow and ice are
thawing or piling up, crop growth rate, the felt-temperature adjustments (cave, heat sources,
leather, water), freeze/heat status and frozen ticks.

## Temperature map (debug)
Press **K** to toggle a map of the air temperature 256 blocks around you, seen from above with
north up. Blue is below freezing, then green, yellow and red as it warms. A dark line marks the
freezing point, where rain turns to snow. The white dot is you, and the tick shows which way you
face. Nearby it shows the temperature at the ground, height included; farther out it's the
blended climate at sea level. Grey means the server hasn't sent that area yet.

## Xaero's World Map
Xaero's World Map keeps a saved picture of every area from when you last passed through. With the
seasons, that turns into a patchwork: white where you went in winter, green where you went in
summer, and mismatched grass and leaf colors. So the world map is drawn **without the seasons**:
- Grass and leaves get their normal colors.
- Snow and ice that only the seasons put there are left off, so the map shows the ground or water
  underneath.
- Snowy biomes and high peaks always show vanilla's snow and ice, even when the seasons have
  melted them in summer, so they look the same whatever time of year you map them.
- On first load the whole existing map is redrawn once. Saved snow outside snowy biomes is drawn
  as grass, since the map never saved what was under it, and bare ground or open water saved in
  snowy biomes is drawn as snow or ice. Each area becomes exact again the next time you pass by.

Xaero's Minimap shows the world map's picture when both are installed. For a minimap that shows
the current season instead, turn off **Use World Map Mod Chunks** in the minimap settings. Set
`seasonFreeWorldMap` to `false` to draw the seasons on the world map again.

## Distant Horizons
Distant Horizons draws far terrain from a saved copy that only changes while a player is near. On its
own it would show last winter's snow in summer, bare ground in winter, and leaves in the colors of
whenever they were last drawn. With both mods installed, far terrain **follows the seasons**:
- Snow lies on far ground and treetops, and ice on far water, where the recent weather would have put
  it. Small plants are buried, and everything thaws again when it warms up. Lakes lose their ice
  bit by bit, from the shallows to the deep middle.
- Grass and leaves change color with the seasons, winter grass patches included.
- Only the drawing changes. What Distant Horizons has saved stays as it was.

The server sends a short log of its recent weather and a coarse map of biome temperatures, and your
game works out the snow from those, the way a chunk catches up when it loads. It's an estimate for
open ground, so a patch under trees or behind a wall can look a little different up close. Far
terrain is drawn again when the colors or enough of the snow have changed, at most once every
`farTerrainRedrawSeconds` (60), and less often if redrawing takes long. The old picture stays up
until the new one is ready.

This needs both mods in your game, and Simply Seasons in both your game and the server. The server doesn't need
Distant Horizons for it. Set `farTerrainSeasons` to `false` to turn it off. It was made for Distant
Horizons 3.4.1; if an update changes the parts it uses, it switches itself off, with a line in the
log, and everything else carries on.

## Earlier test versions
Before its first release the mod was called Seasons, with the ID `seasons` (versions up to 1.0.31). Worlds and
settings from those versions carry over by themselves the first time Simply Seasons opens them: the calendar, the
weather log, buried plants, and the settings in `config/seasons.json` (moved to `config/simplyseasons.json`). The old
world files are left in place as a backup.

## Config
With [Cloth Config](https://modrinth.com/mod/cloth-config) and [Mod Menu](https://modrinth.com/mod/modmenu)
installed, every setting can be changed in game: **Mods → Simply Seasons → the settings button**. Changes are saved to the
same file and take effect at once. Neither mod is required. On someone else's server, only the **Display & sound**
settings matter: the server uses its own file for the rest (edit it there, then run `/season reload`).

`config/simplyseasons.json` is created on first launch. Every field has a comment in
[SeasonsConfig.java](src/main/java/com/seasons/config/SeasonsConfig.java).

## Building / running
Requires JDK 25+.
```
./gradlew build        # jar in build/libs/simply-seasons-<version>.jar
./gradlew runClient    # dev client
./gradlew runServer    # dev server (accept the EULA in run/eula.txt first)
./gradlew runDummyServer -Pplayers=4 -Pdistance=10    # times a server full of fake players
./gradlew runClientGameTest -PwithDh -Ptests=FarTerrainTest    # far terrain, with Distant Horizons
```
Building downloads Distant Horizons from Modrinth, to compile the far terrain support against. It isn't
put in the jar. The settings screen is compiled against the Cloth Config and Mod Menu jars in `libs/`
(26.4.173 and 22.0.0-rc.1), which aren't put in the jar either.

Install the jar plus Fabric API into a Fabric 26.4 instance. The server needs the mod. Clients
should have it for the HUD, colors and correct snow/rain visuals. Vanilla clients can still join.

### Dummy server

`runDummyServer` starts a dedicated server with fake players and prints how long its ticks take in
clear summer weather, a winter storm, a storm on deep snow, a spring thaw and while flying to new
land (lines starting with `[SeasonsDummy]`). Every run starts with a new copy of the same world, kept in
the temp folder. It isn't part of the mod's jar. Add `-PwithoutSeasons` for the same run without the
mod, `-PnoMobs` for steadier timings, `-PserverMods=<folder>` to add other mods, `-Ppregen=200` to have
Distant Horizons generate far terrain meanwhile, or `-Pfar` to check whether its stored terrain follows
the seasons. The fake players have no network connection, so sending packets to real players costs extra.
