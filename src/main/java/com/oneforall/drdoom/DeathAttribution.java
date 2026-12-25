package com.oneforall.drdoom;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * Named death messages for Doom/Wanda/witch kills.
 *
 * Vanilla magic damage only says "was killed by magic" even when a
 * causing entity is set, so every custom hit records who dealt it.
 * PlayerDeathEvent then rewrites the message to e.g.
 * "LocalHost was killed by Wanda". The short window also covers
 * follow-on deaths from the same move (slam fall damage, Hex wither,
 * knockback into a fall).
 */
public final class DeathAttribution {
    private record Hit(String attacker, NamedTextColor color, long at) {}

    private static final long WINDOW_MS = 10_000L;
    private static final Map<UUID, Hit> LAST_HIT = new ConcurrentHashMap<>();

    private DeathAttribution() {}

    public static void record(Player victim, String attacker, NamedTextColor color) {
        if (victim == null || attacker == null || attacker.isBlank()) return;
        LAST_HIT.put(victim.getUniqueId(),
                new Hit(attacker, color, System.currentTimeMillis()));
    }

    /** Record from the caster entity's custom name (guard attacks). */
    public static void recordCaster(LivingEntity caster, LivingEntity target) {
        if (!(target instanceof Player player) || caster == null) return;
        String name = caster.customName() == null ? ""
                : PlainTextComponentSerializer.plainText().serialize(caster.customName());
        switch (name) {
            case "Wanda", "Wanda Maximoff" -> record(player, "Wanda", NamedTextColor.RED);
            case "Dr Doom" -> record(player, "Dr Doom", NamedTextColor.GOLD);
            case "Latverian Witch" ->
                    record(player, "Latverian Witch", NamedTextColor.LIGHT_PURPLE);
            default -> { /* not one of ours; leave attribution alone */ }
        }
    }

    /**
     * Death message component if this player was hit by one of ours
     * recently, else null (vanilla message stays). Consumes the record.
     */
    public static Component consumeDeathMessage(Player victim) {
        Hit hit = LAST_HIT.remove(victim.getUniqueId());
        if (hit == null || System.currentTimeMillis() - hit.at() > WINDOW_MS) return null;
        return Component.text(victim.getName() + " was killed by ")
                .append(Component.text(hit.attacker(), hit.color()));
    }

    public static void clear(Player victim) {
        if (victim != null) LAST_HIT.remove(victim.getUniqueId());
    }
}
