package com.oneforall.drdoom.latveria;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import com.oneforall.drdoom.DeathAttribution;

/**
 * Reusable custom attacks for Latveria guards. Every guard type calls
 * one of these; the same attacks can be reused by future events/bosses
 * without copying code. Damage is in hearts, converted to HP here.
 */
public final class Attacks {
    private Attacks() {}

    /** Latverian witch: purple chaos bolt, one hit = 4 hearts (config). */
    public static void witchBolt(LivingEntity caster, LivingEntity target, double hearts) {
        beam(caster, target, Color.fromRGB(150, 60, 220));
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_WITCH_THROW, 1f, 0.7f);
        hit(caster, target, hearts, 0.55);
    }

    /** Dr Doom: green lightning strike + knockback. */
    public static void doomLightning(LivingEntity caster, LivingEntity target, double hearts) {
        beam(caster, target, Color.fromRGB(40, 230, 90));
        target.getWorld().strikeLightningEffect(target.getLocation());
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.7f, 1.2f);
        hit(caster, target, hearts, 0.9);
    }

    /** Dr Doom magic blade: green energy blade wave slash. */
    public static void magicBlade(LivingEntity caster, LivingEntity target, double hearts) {
        Location from = caster.getEyeLocation();
        Location to = target.getLocation().add(0, 1.1, 0);
        Vector dir = to.toVector().subtract(from.toVector());
        double len = Math.max(0.1, dir.length());
        dir.normalize();
        Vector side = dir.clone().crossProduct(new Vector(0, 1, 0)).normalize();
        for (double d = 0; d <= len; d += 0.35) {
            double width = Math.sin(Math.PI * d / len) * 1.6;
            for (double w = -width; w <= width; w += 0.35) {
                Location at = from.clone().add(dir.clone().multiply(d))
                        .add(side.clone().multiply(w));
                at.getWorld().spawnParticle(Particle.DUST, at, 1, 0.03, 0.03, 0.03,
                        new Particle.DustOptions(Color.fromRGB(40, 255, 110), 1.9f));
            }
        }
        target.getWorld().playSound(to, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.2f, 0.55f);
        target.getWorld().playSound(to, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 0.5f);
        hit(caster, target, hearts, 0.75);
    }

    /**
     * Castle-mode Doom: SIRF EK attack. Magic blade wave + green lightning
     * ek sath, itna heavy ki bina full diamond/netherite armour wala
     * normal player ek hit me mar jaye (17 hearts raw; full diamond
     * armour reduction ke baad ~9 hearts padta hai, banda bach jata hai).
     */
    public static void doomCastleStrike(LivingEntity caster, LivingEntity target, double hearts) {
        Location to = target.getLocation().add(0, 1.1, 0);
        // blade wave visual (damage sirf ek baar, neeche)
        Location from = caster.getEyeLocation();
        Vector dir = to.toVector().subtract(from.toVector());
        double len = Math.max(0.1, dir.length());
        dir.normalize();
        Vector side = dir.clone().crossProduct(new Vector(0, 1, 0)).normalize();
        for (double d = 0; d <= len; d += 0.35) {
            double width = Math.sin(Math.PI * d / len) * 1.8;
            for (double w = -width; w <= width; w += 0.35) {
                Location at = from.clone().add(dir.clone().multiply(d))
                        .add(side.clone().multiply(w));
                at.getWorld().spawnParticle(Particle.DUST, at, 1, 0.03, 0.03, 0.03,
                        new Particle.DustOptions(Color.fromRGB(40, 255, 110), 2.1f));
            }
        }
        target.getWorld().strikeLightningEffect(target.getLocation());
        target.getWorld().playSound(to, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.3f, 0.5f);
        target.getWorld().playSound(to, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.9f, 1.1f);
        hit(caster, target, hearts, 1.0);
    }

    /**
     * Wanda guard: red chaos blast. Knockback jaan-bujh kar bohot kam
     * hai aur levitation/slow nai hai, taaki player paas jaakar use
     * melee attack kar sake. Witches ka attack unchanged hai.
     */
    public static void wandaChaos(LivingEntity caster, LivingEntity target, double hearts) {
        beam(caster, target, Color.fromRGB(230, 30, 40));
        Location at = target.getLocation().add(0, 1, 0);
        target.getWorld().spawnParticle(Particle.DUST, at, 60, 0.6, 0.8, 0.6,
                new Particle.DustOptions(Color.fromRGB(230, 30, 40), 2.2f));
        target.getWorld().playSound(at, Sound.ENTITY_EVOKER_CAST_SPELL, 1f, 0.6f);
        hit(caster, target, hearts, 0.12, 0.12);
    }

    private static void hit(LivingEntity caster, LivingEntity target, double hearts, double knock) {
        hit(caster, target, hearts, knock, 0.42);
    }

    private static void hit(LivingEntity caster, LivingEntity target, double hearts,
                            double knock, double lift) {
        DeathAttribution.recordCaster(caster, target);
        target.damage(hearts * 2.0, caster);
        Vector away = target.getLocation().toVector()
                .subtract(caster.getLocation().toVector()).setY(0);
        if (away.lengthSquared() > 0.01) {
            target.setVelocity(away.normalize().multiply(knock).setY(lift));
        }
    }

    private static void beam(LivingEntity caster, LivingEntity target, Color color) {
        Location from = caster.getEyeLocation();
        Location to = target.getLocation().add(0, 1.1, 0);
        Vector step = to.toVector().subtract(from.toVector());
        double len = step.length();
        if (len < 0.1) return;
        step.normalize().multiply(0.45);
        Location cur = from.clone();
        for (double d = 0; d < len; d += 0.45) {
            cur.add(step);
            cur.getWorld().spawnParticle(Particle.DUST, cur, 2, 0.05, 0.05, 0.05,
                    new Particle.DustOptions(color, 1.6f));
        }
    }
}
