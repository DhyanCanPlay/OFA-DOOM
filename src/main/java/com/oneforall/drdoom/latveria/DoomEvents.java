package com.oneforall.drdoom.latveria;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Story events:
 * 1) End: dragon 50% HP -> Doom aake dragon marega, egg le lega,
 *    portal magic se block, fir logo ko marega jab tak Doom mare nai.
 * 2) Nether fortress: Wanda maregi -> sab freeze, Doom 1.5x avatar
 *    me aake "Scarlet Witch, wake up. Your powers will be mine."
 *    bolke green power se Wanda ko wapas jaga dega.
 */
public final class DoomEvents {
    private final LatveriaModule plugin;
    private boolean endTriggered;
    private Mannequin endDoom;
    private Player endTarget;
    private long endDoomNextAttack;
    private final Map<Location, Material> portalBackup = new HashMap<>();
    private boolean reviveRunning;

    public DoomEvents(LatveriaModule plugin) { this.plugin = plugin; }

    // ---------- End dragon event ----------
    public void onDragonDamage(EntityDamageEvent e) {
        if (endTriggered) return;
        if (!(e.getEntity() instanceof EnderDragon dragon)) return;
        double max = dragon.getAttribute(Attribute.MAX_HEALTH).getValue();
        double after = dragon.getHealth() - e.getFinalDamage();
        if (after > max * plugin.getConfig().getDouble("events.end.dragon-hp-fraction", 0.5)) return;
        if (after <= 0) return; // players ne hi mar diya, event nai
        endTriggered = true;
        Location at = dragon.getLocation().clone();
        World world = at.getWorld();
        announce(world, "DOOM HAS COME", "The dragon is his now.");
        say(world, "Enough. This beast answers to Doom now.");
        world.playSound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f, 0.6f);
        // Doom dragon ke paas appear hoke use mar dega.
        Mannequin doom = spawnDoom(at.clone().add(6, 2, 0), 1.0);
        greenBurst(at, 240);
        Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            if (dragon.isValid() && !dragon.isDead()) {
                greenBurst(dragon.getLocation(), 300);
                dragon.setHealth(0);
            }
            // Egg Doom le lega: portal pr egg aaye to hata do.
            Bukkit.getScheduler().runTaskLater(plugin.host(), () -> stealEgg(world), 100L);
            blockPortal(world);
            startEndDoomFight(doom, world);
        }, 30L);
        plugin.getLogger().info("End event: Doom ne dragon 50% HP pr kabza kiya.");
    }

    private void stealEgg(World world) {
        int stolen = 0;
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                for (int y = 55; y <= 80; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (b.getType() == Material.DRAGON_EGG) {
                        greenBurst(b.getLocation().add(0.5, 0.5, 0.5), 80);
                        b.setType(Material.AIR);
                        stolen++;
                    }
                }
            }
        }
        say(world, "The egg is mine. Latveria thanks you for your service.");
        plugin.getLogger().info("End event: dragon egg stolen x" + stolen);
    }

    /** Portal magic se block: upar green glass + bedrock cap, Doom mare to restore. */
    private void blockPortal(World world) {
        portalBackup.clear();
        int blocked = 0;
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                for (int y = 55; y <= 75; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (b.getType() == Material.END_PORTAL) {
                        Block above = world.getBlockAt(x, y + 1, z);
                        if (above.getType() == Material.AIR) {
                            portalBackup.put(above.getLocation(), Material.AIR);
                            above.setType(Material.GREEN_STAINED_GLASS);
                            blocked++;
                        }
                    }
                }
            }
        }
        say(world, "No one leaves. Not until Doom permits it.");
        plugin.getLogger().info("End event: portal blocked cells=" + blocked);
    }

    private void unblockPortal() {
        portalBackup.forEach((loc, mat) -> loc.getBlock().setType(mat));
        portalBackup.clear();
    }

    private void startEndDoomFight(Mannequin doom, World world) {
        endDoom = doom;
        double hp = plugin.getConfig().getDouble("events.end.doom-health", 600);
        var maxHp = doom.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null) maxHp.setBaseValue(hp);
        doom.setHealth(hp);
        say(world, "Now. Kneel, or be removed.");
    }

    /** End Doom brain tick: nearest player + castle strike. */
    public void tick() {
        if (endDoom == null || !endDoom.isValid() || endDoom.isDead()) return;
        Player nearest = null;
        double best = 64;
        for (Player p : endDoom.getWorld().getPlayers()) {
            double d = p.getLocation().distance(endDoom.getLocation());
            if (d < best) { best = d; nearest = p; }
        }
        endTarget = nearest;
        if (nearest == null) return;
        greenBurst(endDoom.getLocation().add(0, 1.2, 0), 4);
        long now = System.currentTimeMillis();
        if (now >= endDoomNextAttack && best <= 24) {
            Attacks.doomCastleStrike(endDoom, nearest,
                    plugin.getConfig().getDouble("events.end.doom-hit-hearts", 8));
            endDoomNextAttack = now + 3000;
        }
    }

    /** Har-tick smooth ground movement; Doom udta nai hai. */
    public void movementTick() {
        if (endDoom == null || !endDoom.isValid() || endDoom.isDead()
                || endTarget == null || !endTarget.isOnline() || endTarget.isDead()
                || endTarget.getWorld() != endDoom.getWorld()) return;
        Location at = endDoom.getLocation();
        Location targetAt = endTarget.getLocation();
        Vector dir = targetAt.toVector().subtract(at.toVector());
        Location next = at.clone();
        double horizontal = Math.hypot(dir.getX(), dir.getZ());
        if (horizontal > 8) {
            Vector step = dir.clone().setY(0).normalize()
                    .multiply(horizontal > 24 ? 0.34 : 0.19);
            next.add(step);
        }
        double wantY = groundYNear(next, targetAt.getY());
        next.setY(at.getY() + Math.max(-0.22, Math.min(0.22, wantY - at.getY())));
        next.setYaw((float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ())));
        next.setPitch((float) -Math.toDegrees(Math.atan2(dir.getY(),
                Math.max(0.1, horizontal))));
        endDoom.teleport(next);
    }

    private double groundYNear(Location loc, double referenceY) {
        World world = loc.getWorld();
        if (world == null) return referenceY;
        int x = loc.getBlockX(), z = loc.getBlockZ();
        int top = (int) Math.floor(referenceY) + 3;
        int bottom = (int) Math.floor(referenceY) - 8;
        for (int y = top; y >= bottom; y--) {
            if (world.getBlockAt(x, y, z).getType().isSolid()
                    && !world.getBlockAt(x, y + 1, z).getType().isSolid()
                    && !world.getBlockAt(x, y + 2, z).getType().isSolid()) {
                return y + 1.0;
            }
        }
        return referenceY;
    }

    public void onEndDoomDeath(EntityDeathEvent e) {
        if (endDoom == null || !e.getEntity().equals(endDoom)) return;
        World world = e.getEntity().getWorld();
        say(world, "Impossible... Doom... does not fall...");
        unblockPortal();
        // Egg wapas: Doom mare to egg drop hoga jaha mara.
        Item egg = world.dropItemNaturally(e.getEntity().getLocation(),
                new ItemStack(Material.DRAGON_EGG));
        egg.setGlowing(true);
        endDoom = null;
        endTarget = null;
        endTriggered = false;
        plugin.getLogger().info("End event: Doom mara, portal khula, egg drop hua.");
    }

    // ---------- Nether fortress Wanda revive ----------
    public void onWandaDeath(EntityDeathEvent e) {
        if (reviveRunning) return;
        Location at = e.getEntity().getLocation().clone();
        if (at.getWorld().getEnvironment() != World.Environment.NETHER
                && !plugin.getConfig().getBoolean("events.nether.any-world-test", false)) return;
        reviveRunning = true;
        runReviveScene(at);
    }

    public void runReviveScene(Location at) {
        World world = at.getWorld();
        List<Player> frozen = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            if (p.getLocation().distance(at) <= 48) {
                frozen.add(p);
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 160, 255));
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 160, 128));
                p.setVelocity(new Vector(0, 0, 0));
                p.showTitle(Title.title(
                        Component.text("DOOM", NamedTextColor.DARK_GREEN, TextDecoration.BOLD),
                        Component.text("has come for his witch.", NamedTextColor.GREEN),
                        Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3),
                                Duration.ofMillis(800))));
            }
        }
        world.playSound(at, Sound.ENTITY_WITHER_SPAWN, 0.8f, 0.5f);
        // Doom 1.5x bada avatar, Wanda ke paas.
        Mannequin doom = spawnDoom(at.clone().add(3, 0, 0), 1.5);
        doom.setInvulnerable(true);
        greenBurst(doom.getLocation().add(0, 1, 0), 160);
        Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
            say(world, "No one kills my witch. Scarlet Witch, wake up. Your powers will be mine.");
            // Bolte bolte hi green power se jagaana shuru.
            for (int i = 0; i < 8; i++) {
                Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                    beam(doom.getEyeLocation(), at.clone().add(0, 1, 0));
                    greenBurst(at.clone().add(0, 1, 0), 60);
                    world.playSound(at, Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 0.7f);
                }, i * 10L);
            }
            Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                plugin.wanda().spawn(at.clone());
                say(world, "Rise. We will beat them soon enough.");
                greenBurst(at.clone().add(0, 1, 0), 220);
                world.playSound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.9f, 0.8f);
                // Doom gayab, freeze khatam.
                Bukkit.getScheduler().runTaskLater(plugin.host(), () -> {
                    greenBurst(doom.getLocation().add(0, 1, 0), 140);
                    doom.remove();
                    for (Player p : frozen) {
                        p.removePotionEffect(PotionEffectType.SLOWNESS);
                        p.removePotionEffect(PotionEffectType.JUMP_BOOST);
                    }
                    reviveRunning = false;
                }, 40L);
            }, 90L);
        }, 40L);
        plugin.getLogger().info("Nether revive scene chala at "
                + at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ());
    }

    // ---------- test hooks (local) ----------
    public void testEndFight(Player p) {
        endTriggered = true;
        Mannequin doom = spawnDoom(p.getLocation().clone().add(8, 0, 0), 1.0);
        startEndDoomFight(doom, p.getWorld());
        p.sendMessage("TEST End Doom fight shuru. Doom marega to egg drop + portal restore.");
    }

    public void clearAll() {
        if (endDoom != null && endDoom.isValid()) endDoom.remove();
        endDoom = null;
        endTarget = null;
        endTriggered = false;
        reviveRunning = false;
        unblockPortal();
    }

    // ---------- helpers ----------
    private Mannequin spawnDoom(Location at, double scale) {
        Mannequin doom = (Mannequin) at.getWorld().spawnEntity(at, EntityType.MANNEQUIN);
        doom.setAI(false);
        doom.setSilent(true);
        doom.setCollidable(false);
        doom.setCanPickupItems(false);
        doom.setPersistent(true);
        doom.setRemoveWhenFarAway(false);
        doom.setDescription(Component.empty());
        var kb = doom.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kb != null) kb.setBaseValue(1.0);
        var sc = doom.getAttribute(Attribute.SCALE);
        if (sc != null) sc.setBaseValue(scale);
        doom.customName(Component.text("Dr Doom", NamedTextColor.GOLD, TextDecoration.BOLD));
        doom.setCustomNameVisible(true);
        plugin.applyBossLook(doom, "doom");
        return doom;
    }

    private void announce(World world, String title, String subtitle) {
        for (Player p : world.getPlayers()) {
            p.showTitle(Title.title(
                    Component.text(title, NamedTextColor.DARK_GREEN, TextDecoration.BOLD),
                    Component.text(subtitle, NamedTextColor.GREEN, TextDecoration.BOLD),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3),
                            Duration.ofMillis(800))));
        }
    }

    private void say(World world, String line) {
        Component msg = Component.text("<Dr Doom> ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
                .append(Component.text(line, NamedTextColor.GREEN));
        for (Player p : world.getPlayers()) p.sendMessage(msg);
    }

    private void beam(Location from, Location to) {
        Vector step = to.toVector().subtract(from.toVector());
        double len = step.length();
        if (len < 0.1) return;
        step.normalize().multiply(0.4);
        Location cur = from.clone();
        for (double d = 0; d < len; d += 0.4) {
            cur.add(step);
            greenBurst(cur, 2);
        }
    }

    private void greenBurst(Location at, int count) {
        if (at.getWorld() == null) return;
        at.getWorld().spawnParticle(Particle.DUST, at, count, 0.5, 0.8, 0.5,
                new Particle.DustOptions(Color.fromRGB(30, 220, 90), 2.2f));
        at.getWorld().spawnParticle(Particle.SMOKE, at, Math.max(1, count / 4),
                0.5, 0.8, 0.5, 0.02);
    }
}
