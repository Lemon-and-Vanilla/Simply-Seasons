**Seasons you can see and hear.** Snow piles up and melts away, leaves turn and fall, lakes freeze over, summer days
grow long and winter nights longer, and every season has its own weather and sounds. It never gets in your way:
by default the seasons don't freeze, starve or slow down players.

## A year in your world

🌸 **Spring**: Fresh green grass and leaves. Snow melts from the open fields first and lingers in the shade.
Flowers and grass that were buried come back where they were. Showers are frequent.

☀️ **Summer**: Long days and short nights. Dry spells broken by thunderstorms. Crickets on warm nights, and
fireflies over the grass.

🍂 **Autumn**: Leaves turn red, orange and yellow, in patches across the forest, and drift down. Leaf litter
builds up under the trees. Long grey spells.

❄️ **Winter**: Snow builds up layer by layer and drifts in the wind. It gathers deeper behind walls and fences,
blows in under porches, and slopes up against steps so you can still walk up them. Lakes freeze from the shallows
outwards. Leaves go dull brown and grass goes dormant in straw-colored patches. Leaves catch the snow and turn
white. A thunderstorm in the cold becomes a blizzard, with howling wind.

## How it works

One temperature drives everything. Each biome follows a smooth yearly curve, warmer in the afternoon and colder
at night, and the world reacts to it a little at a time. Seasons don't flip like a switch. Late winter is
already warming towards spring, the snow line creeps across the land, and a river through a desert stays warm.

Land you haven't visited for a while catches up when it loads. If it snowed there while you were away, the snow
is there when you arrive. If it has thawed since, it's gone.

## Works with

- **Distant Horizons**: far-away terrain follows the seasons too: snow, frozen lakes, and the grass and leaf
  colors. Without this, Distant Horizons would show last winter's snow in the middle of summer.
- **Xaero's World Map**: the map is drawn without the seasons, so it doesn't turn into a patchwork of whatever
  season you passed by in.
- **Sodium**, **Iris**, **Lithium**, **C2ME** and **ScalableLux**.
- **Mod Menu** and **Cloth Config** (both optional): change every setting in game, under Mods → Simply Seasons.

## Install

- Needs **Fabric API**.
- **On a server**, install it on the server. Players should also install it to see the colors, falling leaves and
  sounds. Players without it can still join.
- **In single player**, just install it.

## Settings

Everything can be changed: how long a season lasts (8 Minecraft days by default), the temperatures, how much
longer summer days get, how strongly the weather follows the seasons, how deep the snow gets, and every effect on
its own. Settings are in `config/simplyseasons.json`, or in game with Mod Menu and Cloth Config.

Prefer seasons that bite? Turn on **Heat and cold affect players** and you'll freeze in deep cold and get hungry
faster in great heat. Leather armor and warm blocks nearby help.

## Commands

- `/season`: the season, the day and the temperature where you stand
- `/season set <spring|summer|autumn|winter>` and `/season skip <days>` (operators)
- `/season tickrate <1-100>` (operators): snow falls and melts that many times as fast, to see a season play out
- `/season reload` (operators): reload the settings file

Press **J** for a panel that shows how the temperature where you stand is worked out, and **K** for a temperature
map of the land around you.
