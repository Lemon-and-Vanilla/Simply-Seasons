package com.seasons.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.context.CommandContext;
import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import com.seasons.season.Season;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.TemperatureUnits;
import com.seasons.season.SeasonState;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.Temperature;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.Arrays;

/**
 * /season                  - current season, day, and temperature where you stand
 * /season set &lt;season&gt;     - jump to the first day of a season (op)
 * /season skip &lt;days&gt;      - move the calendar forward without changing the time of day (op)
 * /season tickrate [rate]  - show, or set (op), how many times as fast snow falls, melts and freezes
 * /season reload           - reload config/simplyseasons.json (op)
 */
public final class SeasonCommand {
    private SeasonCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("season")
                .executes(SeasonCommand::query)
                .then(Commands.literal("set")
                        .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                        .then(Commands.argument("season", StringArgument.word())
                                .suggests(SuggestionProviders.serverOnly((server, ctx, b) -> SuggestionContext.suggest(
                                        Arrays.stream(Season.values()).map(Season::id), b)))
                                .executes(SeasonCommand::set)))
                .then(Commands.literal("skip")
                        .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                        .then(Commands.argument("days", IntegerArgument.integer(1))
                                .executes(SeasonCommand::skip)))
                .then(Commands.literal("tickrate")
                        .executes(SeasonCommand::showTickRate)
                        .then(Commands.argument("rate", IntegerArgument.integer(1, SeasonsConfig.MAX_TICK_RATE))
                                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                                .executes(SeasonCommand::setTickRate)))
                .then(Commands.literal("reload")
                        .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                        .executes(SeasonCommand::reload)));
    }

    public static MutableComponent seasonName(Season season) {
        String fallback = season.id().substring(0, 1).toUpperCase() + season.id().substring(1);
        return Component.translatableWithFallback(season.translationKey(), fallback).withStyle(season.color());
    }

    private static int query(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        Season season = SeasonCalendar.season();
        MutableComponent msg = Component.empty().append(seasonName(season))
                .append(Component.literal(String.format(", day %d of %d", SeasonCalendar.dayOfSeason(), SeasonCalendar.daysPerSeason()))
                        .withStyle(ChatFormatting.GRAY));

        BlockPos pos = BlockPos.containing(src.getPosition());
        float air = Temperature.celsiusAt(src.getLevel(), pos);
        msg.append(Component.literal(" | Air " + TemperatureUnits.format(air, 0)).withStyle(ChatFormatting.WHITE));
        if (SeasonsConfig.get().enablePlayerTemperature && src.getEntity() instanceof ServerPlayer player) {
            msg.append(Component.literal(" (feels like " + TemperatureUnits.format(Temperature.feltCelsius(player), 0) + ")")
                    .withStyle(ChatFormatting.GRAY));
        }
        src.sendSuccess(() -> msg, false);
        return 1;
    }

    private static int set(CommandContext<CommandSourceStack> ctx) {
        String id = StringArgument.getString(ctx, "season");
        Season season = Season.byId(id);
        if (season == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown season: " + id));
            return 0;
        }
        long time = ctx.getSource().getServer().overworld().getOverworldClockTime();
        applyOffset(ctx.getSource(), SeasonCalendar.offsetForSeasonStart(time, season));
        ctx.getSource().sendSuccess(() -> Component.literal("It is now ").append(seasonName(season)), true);
        return 1;
    }

    private static int skip(CommandContext<CommandSourceStack> ctx) {
        int days = IntegerArgument.getInteger(ctx, "days");
        long yearTicks = SeasonCalendar.yearTicks();
        long offset = Math.floorMod(SeasonCalendar.timeOffset() + days * SeasonCalendar.TICKS_PER_DAY, yearTicks);
        applyOffset(ctx.getSource(), offset);
        ctx.getSource().sendSuccess(() -> Component.literal("Skipped " + days + " day(s). It is now ")
                .append(seasonName(SeasonCalendar.season())), true);
        return 1;
    }

    private static int showTickRate(CommandContext<CommandSourceStack> ctx) {
        int rate = SeasonalWorldTicker.tickRate();
        ctx.getSource().sendSuccess(() -> Component.literal("Seasonal tick rate: " + rate + "x")
                .append(Component.literal(rate == 1 ? " (normal)" : "").withStyle(ChatFormatting.GRAY)), false);
        return rate;
    }

    private static int setTickRate(CommandContext<CommandSourceStack> ctx) {
        int rate = IntegerArgument.getInteger(ctx, "rate");
        SeasonsConfig.get().worldTickRate = rate;
        SeasonsConfig.save();
        SeasonalWorldTicker.setTickRate(rate);
        MutableComponent msg = Component.literal("Seasonal tick rate set to " + rate + "x: snow falls, melts and freezes "
                + (rate == 1 ? "at normal speed" : rate + " times as fast"));
        if (rate > 20) msg.append(Component.literal(" (high rates can slow the server)").withStyle(ChatFormatting.YELLOW));
        ctx.getSource().sendSuccess(() -> msg, true);
        return rate;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        SeasonsConfig.load();
        SeasonsMod.applyConfig(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Simply Seasons settings reloaded"), true);
        return 1;
    }

    private static void applyOffset(CommandSourceStack src, long offset) {
        SeasonState.get(src.getServer()).setTimeOffset(offset);
        SeasonsMod.applyConfig(src.getServer());
    }
}
