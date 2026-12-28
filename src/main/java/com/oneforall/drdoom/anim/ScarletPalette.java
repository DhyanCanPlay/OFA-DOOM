package com.oneforall.drdoom.anim;

import org.bukkit.Color;
import org.bukkit.Particle;

/**
 * Exact ScarletPalette color ramp extracted from the Scarlet Witch Fabric mod
 * (com.yashjit.scarlet.ScarletPalette).
 */
public final class ScarletPalette {
    private ScarletPalette() {}

    public static final int CORE_HEX           = 0xFFE6EC;
    public static final int PINK_HEX           = 0xFF8CAE;
    public static final int BRIGHT_SCARLET_HEX = 0xFF3355;
    public static final int SCARLET_HEX        = 0xE0143C;
    public static final int CRIMSON_HEX        = 0xA50C2C;
    public static final int WINE_HEX           = 0x5C0717;
    public static final int SHADOW_HEX         = 0x1C0307;
    public static final int GLASS_HEX          = 0xFF1A26;

    public static final Color CORE           = Color.fromRGB(CORE_HEX);
    public static final Color PINK           = Color.fromRGB(PINK_HEX);
    public static final Color BRIGHT_SCARLET = Color.fromRGB(BRIGHT_SCARLET_HEX);
    public static final Color SCARLET        = Color.fromRGB(SCARLET_HEX);
    public static final Color CRIMSON        = Color.fromRGB(CRIMSON_HEX);
    public static final Color WINE           = Color.fromRGB(WINE_HEX);
    public static final Color SHADOW         = Color.fromRGB(SHADOW_HEX);

    public static final Color[] RAMP = {
            CORE, PINK, BRIGHT_SCARLET, SCARLET, CRIMSON, WINE
    };

    public static Particle.DustOptions dust(Color color, float size) {
        return new Particle.DustOptions(color, size);
    }

    public static Particle.DustTransition transition(Color from, Color to, float size) {
        return new Particle.DustTransition(from, to, size);
    }

    /** Crisp scarlet-to-wine fade matching ChaosDust particles in the Fabric mod. */
    public static Particle.DustTransition chaosDust(float size) {
        return new Particle.DustTransition(BRIGHT_SCARLET, WINE, size);
    }

    /** Hot core-to-scarlet fade for palm flares, bolts, and beam cores. */
    public static Particle.DustTransition coreFlare(float size) {
        return new Particle.DustTransition(CORE, SCARLET, size);
    }
}
