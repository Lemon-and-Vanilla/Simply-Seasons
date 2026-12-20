package com.seasons.season;

import net.minecraft.ChatFormatting;

public enum Season {
    SPRING("spring", ChatFormatting.GREEN),
    SUMMER("summer", ChatFormatting.YELLOW),
    AUTUMN("autumn", ChatFormatting.GOLD),
    WINTER("winter", ChatFormatting.AQUA);

    private final String id;
    private final ChatFormatting color;

    Season(String id, ChatFormatting color) {
        this.id = id;
        this.color = color;
    }

    public String id() {
        return id;
    }

    public ChatFormatting color() {
        return color;
    }

    public String translationKey() {
        return "season.seasons." + id;
    }

    /** Year progress (0..1) at which this season begins. */
    public double startProgress() {
        return ordinal() / 4.0;
    }

    /** {@code values()} makes a new array every call; this one is shared. */
    private static final Season[] VALUES = values();

    public static Season fromProgress(double yearProgress) {
        int index = (int) (wrap(yearProgress) * 4.0);
        return VALUES[Math.min(3, Math.max(0, index))];
    }

    public static Season byId(String id) {
        for (Season s : VALUES) if (s.id.equalsIgnoreCase(id)) return s;
        return null;
    }

    static double wrap(double v) {
        v = v % 1.0;
        return v < 0 ? v + 1.0 : v;
    }
}
