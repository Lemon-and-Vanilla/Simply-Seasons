# Longer summer days, shorter winter days: a plan

**Built in 1.0.30**, as planned here, with `seasonalDayLength` on (1) by default.

This replaces the first version of the plan, which bent the sun and left the
clock alone. This one changes the speed of the clock instead, which is simpler and keeps everything in step.

## The idea

A full day still takes 20 minutes all year. Only the split between day and night changes:

| | Daytime speed | Night speed | Day | Night |
|---|---|---|---|---|
| Mid-summer | 0.8× | 1.33× | 12½ min | 7½ min |
| Spring and autumn | 1× | 1× | 10 min | 10 min |
| Mid-winter | 1.25× | 0.83× | 8 min | 12 min |

In between it drifts a little every day, like the colors do. Seasons and years stay the same length.

## How it would work

Minecraft 26.4 has a speed setting for the day clock alone (it's what `/time rate` changes). The server
sends that speed to every player's game. Twice a day, at sunrise and at sunset, the mod would set it to
the right value for the time of year.

It is not `/tick`, which speeds up or slows down the whole game. Mobs, crops, redstone and players all
keep running at normal speed.

Because the clock itself changes, everything that uses it stays together: the sun, the light, mobs
burning, beds, villagers, daylight detectors, and the mod's own temperatures.

## What has to be fixed first: the weather log

The mod keeps a log of past weather, so snow is right in places you've been away from and on far terrain.
That log only understands a clock running at whole-number speeds. At 0.8× it would add several new entries
every second instead of a few a day, so it would grow huge and slow the server down.

The fix is to let the log store speeds like 0.8, so each sunrise and sunset adds just one entry. That
means changing how the log is saved and how it's sent to players. Worlds you already have would keep
their logs.

**With 1.0.29 or older, don't leave `/time rate` on anything but 1.** From 1.0.30 any speed is fine.

## What it would change for players

- Winter nights really are longer, so there's more time for monsters. Summer is the opposite.
- The sun moves a little slower or faster across the sky.
- Sunny hours melt snow, so short winter days keep it around slightly longer.
- Redstone clocks built on daylight detectors shift with the seasons.
- Crops, animals and furnaces don't change, because they don't use the day clock.

## Smaller things to handle

- **Zombie sieges** are decided at one exact moment at midnight. A fast clock can skip over it, so the mod
  would run at normal speed for a moment around midnight.
- **Your own `/time rate`:** the mod would replace it at the next sunrise or sunset. With the mod's
  setting off, it leaves the speed alone.
- **Removing the mod:** Minecraft saves the clock speed with the world. The mod would put it back to 1
  whenever the world closes. After a crash it could stay changed, and `/time rate 1` fixes that.
- **Sleeping, `/time set` and `/season set`** jump the clock, so the speed has to be corrected right
  after a jump.

## Risks

1. **Shaders** should follow, because the clock and the sun always agree. It still needs a look with your
   shader pack.
2. **Distant Horizons** should follow too, but needs a look at dusk.
3. **The weather log** is the part most likely to go wrong, so it gets the most testing.

## Suggested order

1. Fix the weather log, and test that snow comes out the same as before at normal speed, and right at
   other speeds.
2. Add the changing day length, with one setting, `seasonalDayLength`, for how strong it is. 1 is the
   table above and 0 is Minecraft's usual days.
3. Test day and night lengths in each season, sleeping, jumping the time, reopening a world, far terrain,
   and server speed.

It would be version 1.0.30, needed on both the server and the game because the log is sent differently.

## Decided

- **How strong?** The table above: noticeable, but milder than real life in most of the US.
- **On by default?** Yes.
