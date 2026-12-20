package com.seasons.client;

import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import com.seasons.world.Temperature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The sound of the seasons: wind in a blizzard, a soft breeze now and then in the cold months, and
 * crickets on summer nights. Everything is quieter indoors and fades out underground. The sounds
 * are ones the game already has (see {@code assets/seasons/sounds.json}). They're played here
 * only, and never registered, so servers and other players' games don't need to know them.
 */
public final class SeasonAmbience {
    private static final SoundEvent BLIZZARD = sound("ambient.blizzard");
    private static final SoundEvent GUST = sound("ambient.blizzard_gust");
    private static final SoundEvent BREEZE = sound("ambient.breeze");
    private static final SoundEvent CRICKETS = sound("ambient.crickets");

    /** Loudness of the steady blizzard wind at its strongest, outdoors. */
    private static final float BLIZZARD_VOLUME = 0.45f;
    private static final float BREEZE_VOLUME = 0.7f;
    /** What's left of the sounds in a closed room near the surface. */
    private static final float THROUGH_WALLS = 0.18f;

    private static float outdoors;
    private static float blizzard;
    private static BlizzardWind wind;
    private static int nextBreeze = 200, nextGust = 100;

    /** For the tests: how many breezes, gusts and cricket calls have been played. */
    public static int breezes, gusts, crickets;

    private SeasonAmbience() {}

    private static SoundEvent sound(String name) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, name));
    }

    static void clear() {
        blizzard = 0f;
        outdoors = 0f;
        wind = null; // the game stops every sound when it leaves a world
        nextBreeze = 200;
    }

    static void tick(Minecraft client) {
        ClientLevel level = client.level;
        LocalPlayer player = client.player;
        if (level == null || player == null || client.isPaused()) return;
        SeasonsConfig cfg = SeasonsConfig.get();
        if (!cfg.ambientSounds || cfg.ambientVolume <= 0f || !SeasonCalendar.isActive() || !Temperature.hasSeasons(level)) {
            blizzard = 0f;
            return;
        }
        BlockPos eye = BlockPos.containing(player.getEyePosition());
        if (player.tickCount % 5 == 0) {
            outdoors = outdoors(level, eye);
            blizzard = blizzard(level, eye);
        }
        RandomSource random = level.getRandom();
        if (blizzard > 0f) {
            if (outdoors > 0f && (wind == null || wind.isStopped())) {
                wind = new BlizzardWind();
                client.getSoundManager().play(wind);
            }
            if (--nextGust <= 0) {
                nextGust = 120 + random.nextInt(200);
                gusts++;
                everywhere(client, GUST, SoundSource.WEATHER, blizzard * outdoors, 0.8f + random.nextFloat() * 0.3f);
            }
        } else if (--nextBreeze <= 0) {
            nextBreeze = 400 + random.nextInt(900);
            float volume = outdoors * BREEZE_VOLUME * (0.6f + 0.4f * random.nextFloat());
            if (coldMonths(SeasonCalendar.yearProgress()) && !player.isUnderWater()
                    && Temperature.celsiusAt(level, surface(level, eye.getX(), eye.getZ())) < 12f) {
                breezes++;
                everywhere(client, BREEZE, SoundSource.AMBIENT, volume, 0.85f + random.nextFloat() * 0.3f);
            }
        }
        chirp(client, level, eye, random);
    }

    /** Late autumn to the first days of spring. */
    private static boolean coldMonths(double progress) {
        return progress > 0.66 || progress < 0.03;
    }

    /** A few crickets somewhere in the grass around the player, each call several seconds long. */
    private static void chirp(Minecraft client, ClientLevel level, BlockPos eye, RandomSource random) {
        if (random.nextInt(60) != 0 || outdoors <= 0f) return;
        if (random.nextFloat() >= summerNight(level, eye)) return;
        double angle = random.nextDouble() * Math.PI * 2, distance = 5 + random.nextDouble() * 12;
        BlockPos spot = surface(level, eye.getX() + (int) (Math.cos(angle) * distance), eye.getZ() + (int) (Math.sin(angle) * distance));
        if (Math.abs(spot.getY() - eye.getY()) > 16 || !grassy(level.getBlockState(spot.below()))) return;
        crickets++;
        client.getSoundManager().play(new SimpleSoundInstance(CRICKETS, SoundSource.AMBIENT, outdoors * SeasonsConfig.get().ambientVolume,
                0.95f + random.nextFloat() * 0.1f, SoundInstance.createUnseededRandom(), spot));
    }

    /** A sound all around the player, rather than from one spot. */
    private static void everywhere(Minecraft client, SoundEvent sound, SoundSource source, float volume, float pitch) {
        volume *= SeasonsConfig.get().ambientVolume;
        if (volume < 0.01f) return;
        client.getSoundManager().play(new SimpleSoundInstance(sound.location(), source, volume, pitch,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true));
    }

    // ------------------------------------------------------------ where the player is

    /** The air just above the ground (or water) in this column, under any trees. */
    static BlockPos surface(ClientLevel level, int x, int z) {
        return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
    }

    static boolean grassy(BlockState ground) {
        return ground.is(Blocks.GRASS_BLOCK) || ground.is(BlockTags.DIRT);
    }

    /**
     * 1 in the open, less the more that's overhead and the less daylight gets in: about a third under a
     * wide roof with open sides, {@link #THROUGH_WALLS} in a closed room, and nothing deep underground.
     */
    static float outdoors(ClientLevel level, BlockPos eye) {
        int open = 0;
        for (int dx = -4; dx <= 4; dx += 4) {
            for (int dz = -4; dz <= 4; dz += 4) {
                if (surface(level, eye.getX() + dx, eye.getZ() + dz).getY() <= eye.getY() + 1) open++;
            }
        }
        float sky = level.getBrightness(LightLayer.SKY, eye) / 15f;
        float buried = surface(level, eye.getX(), eye.getZ()).getY() - eye.getY();
        float throughWalls = THROUGH_WALLS * Math.max(0f, Math.min(1f, 1f - (buried - 8f) / 12f));
        return Math.max(sky * (0.3f + 0.7f * open / 9f), throughWalls);
    }

    /** How hard a blizzard is blowing over the player, 0 to 1. */
    private static float blizzard(ClientLevel level, BlockPos eye) {
        if (!BlizzardVisuals.active(level, 1f)) return 0f;
        BlockPos top = new BlockPos(eye.getX(), level.getHeight(Heightmap.Types.MOTION_BLOCKING, eye.getX(), eye.getZ()), eye.getZ());
        if (level.getBiome(top).value().getPrecipitationAt(top, level.getSeaLevel()) != Biome.Precipitation.SNOW) return 0f;
        return (level.getThunderLevel(1f) - 0.5f) * 2f;
    }

    /** 0 to 1: how much this is a warm, clear summer night. Used for the crickets and the fireflies. */
    static float summerNight(ClientLevel level, BlockPos pos) {
        double progress = SeasonCalendar.yearProgress();
        float season = Math.min(1f, 2.5f * SeasonColors.bump(progress, 0.375, 0.17));
        if (season <= 0f || level.getRainLevel(1f) > 0.2f) return 0f;
        if (!level.environmentAttributes().getValue(EnvironmentAttributes.FIREFLY_BUSH_SOUNDS, pos)) return 0f; // night only
        float celsius = Temperature.celsiusAt(level, surface(level, pos.getX(), pos.getZ()));
        return season * Math.max(0f, Math.min(1f, (celsius - 10f) / 6f));
    }

    /** For the tests: loudness of the steady blizzard wind, 0 when it isn't playing. */
    public static float windForTests() {
        return wind == null || wind.isStopped() || !Minecraft.getInstance().getSoundManager().isActive(wind) ? 0f : wind.getVolume();
    }

    /** For the tests: how open it is around the player. */
    public static float outdoorsForTests() {
        return outdoors;
    }

    /** The steady wind of a blizzard. It swells and drops in gusts, and fades in and out with the storm. */
    private static final class BlizzardWind extends AbstractTickableSoundInstance {
        private float strength;
        private int age;

        BlizzardWind() {
            super(BLIZZARD, SoundSource.WEATHER, SoundInstance.createUnseededRandom());
            looping = true;
            delay = 0;
            relative = true;
            attenuation = Attenuation.NONE;
            volume = 0.001f;
            pitch = 0.65f;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (wind != this) {
                stop();
                return;
            }
            age++;
            float target = blizzard * outdoors;
            strength += (target - strength) * 0.05f;
            if (target <= 0f && strength < 0.004f) {
                stop();
                return;
            }
            // Two slow waves out of step with each other, -1 to 1.
            float gust = (float) (0.6 * Math.sin(age * 0.021) + 0.4 * Math.sin(age * 0.057 + 1.3));
            volume = strength * BLIZZARD_VOLUME * SeasonsConfig.get().ambientVolume * (0.8f + 0.2f * gust);
            pitch = 0.65f + 0.07f * gust;
        }
    }
}
