package com.oneforall.drdoom;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Spawns and drives Dr Doom watchers.
 *
 * The watcher is a real entity, so every nearby player can see him.
 * One player spotting him makes him run behind a tree / object, then
 * burst into green smoke and fly away. If two or more players are
 * looking at him at once, he skips the hiding and flies off at once.
 */
public final class WatcherManager {

    private enum State { WATCHING, HIDING, FLYING }

    private static final class Watcher {
        final UUID targetId;
        final Mob entity;
        State state = State.WATCHING;
        long spawnedAtMs = System.currentTimeMillis();
        int lookTicks;
        int hideTicks;
        int flyTicks;
        Location hideSpot;
        Vector flyVelocity;

        Watcher(UUID targetId, Mob entity) {
            this.targetId = targetId;
            this.entity = entity;
        }
    }

    /** How often watcher logic runs. 2 ticks = 0.1s, smooth look checks. */
    private static final long TICK_INTERVAL = 2L;

    private final DrDoomPlugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Watcher> watchersByTarget = new HashMap<>();
    private final Map<UUID, Long> cooldownUntilMs = new HashMap<>();
    private final Map<UUID, Long> joinedAtMs = new HashMap<>();

    private BukkitTask tickTask;
    private BukkitTask spawnTask;

    public WatcherManager(DrDoomPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ life

    public void start() {
        long now = System.currentTimeMillis();
        plugin.getServer().getOnlinePlayers().forEach(p -> joinedAtMs.put(p.getUniqueId(), now));

        tickTask = plugin.getServer().getScheduler()
                .runTaskTimer(plugin, this::tickWatchers, TICK_INTERVAL, TICK_INTERVAL);

        long checkTicks = Math.max(20L, cfg().getLong("watcher.spawn-check-seconds", 30) * 20L);
        spawnTask = plugin.getServer().getScheduler()
                .runTaskTimer(plugin, this::tryAutoSpawn, checkTicks, checkTicks);
    }

    public void stop() {
        if (tickTask != null) tickTask.cancel();
        if (spawnTask != null) spawnTask.cancel();
        for (Watcher watcher : watchersByTarget.values()) {
            watcher.entity.remove();
        }
        watchersByTarget.clear();
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    // --------------------------------------------------------------- spawning

    private void tryAutoSpawn() {
        if (!cfg().getBoolean("watcher.auto-spawn", true)) {
            return;
        }
        int max = cfg().getInt("watcher.max-watchers", 3);
        double chance = cfg().getDouble("watcher.spawn-chance", 0.20);
        long now = System.currentTimeMillis();

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (watchersByTarget.size() >= max) {
                return;
            }
            if (!isEligible(player, now) || watchersByTarget.containsKey(player.getUniqueId())) {
                continue;
            }
            if (random.nextDouble() < chance) {
                spawnFor(player);
            }
        }
    }

    private boolean isEligible(Player player, long now) {
        if (cfg().getBoolean("watcher.ignore-creative-spectator", true)
                && (player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR)) {
            return false;
        }
        if (cfg().getBoolean("watcher.only-overworld", true)
                && player.getWorld().getEnvironment() != World.Environment.NORMAL) {
            return false;
        }
        if (cfg().getBoolean("watcher.night-only", false)) {
            long time = player.getWorld().getTime();
            if (time < 13000 || time > 23000) {
                return false;
            }
        }
        long graceMs = cfg().getLong("watcher.join-grace-seconds", 120) * 1000L;
        long joined = joinedAtMs.computeIfAbsent(player.getUniqueId(), id -> now);
        if (now - joined < graceMs) {
            return false;
        }
        return now >= cooldownUntilMs.getOrDefault(player.getUniqueId(), 0L);
    }

    /**
     * Try to place Doom about watch-distance blocks from the player,
     * somewhere he can see the player and the player could see him.
     * Returns true if he appeared.
     */
    public boolean spawnFor(Player player) {
        if (watchersByTarget.containsKey(player.getUniqueId())) {
            return false;
        }
        Location spot = findWatchSpot(player);
        if (spot == null) {
            return false;
        }

        Mob doom = createDoom(spot);
        if (doom == null) {
            return false;
        }
        faceTowards(doom, player.getEyeLocation());
        watchersByTarget.put(player.getUniqueId(), new Watcher(player.getUniqueId(), doom));
        smokeBurst(spot.clone().add(0, 1, 0), false);
        return true;
    }

    private Mob createDoom(Location spot) {
        World world = spot.getWorld();
        if (world == null) {
            return null;
        }
        Zombie doom = (Zombie) world.spawnEntity(spot, EntityType.ZOMBIE);
        doom.setAdult();
        doom.setAI(false);              // stands still and watches
        doom.setAware(false);
        doom.setSilent(true);
        doom.setInvulnerable(true);
        doom.setCollidable(false);
        doom.setCanPickupItems(false);
        doom.setPersistent(false);
        doom.setRemoveWhenFarAway(false);
        doom.setTarget(null);
        doom.getPersistentDataContainer()
                .set(plugin.watcherKey(), PersistentDataType.BYTE, (byte) 1);

        String name = cfg().getString("appearance.name", "Dr Doom");
        doom.customName(Component.text(name, NamedTextColor.GOLD, TextDecoration.BOLD));
        doom.setCustomNameVisible(cfg().getBoolean("appearance.show-nameplate", false));

        AttributeInstance speed = doom.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            speed.setBaseValue(0.32);
        }
        AttributeInstance follow = doom.getAttribute(Attribute.FOLLOW_RANGE);
        if (follow != null) {
            follow.setBaseValue(48);
        }

        // Metal mask + green cloak colours, until the real skin phase.
        EntityEquipment equipment = doom.getEquipment();
        if (equipment != null) {
            equipment.setHelmet(new ItemStack(Material.IRON_HELMET));
            equipment.setChestplate(colouredLeather(Material.LEATHER_CHESTPLATE, 0, 90, 40));
            equipment.setLeggings(colouredLeather(Material.LEATHER_LEGGINGS, 0, 70, 32));
            equipment.setBoots(new ItemStack(Material.IRON_BOOTS));
            equipment.setHelmetDropChance(0f);
            equipment.setChestplateDropChance(0f);
            equipment.setLeggingsDropChance(0f);
            equipment.setBootsDropChance(0f);
        }
        return doom;
    }

    private ItemStack colouredLeather(Material material, int r, int g, int b) {
        ItemStack item = new ItemStack(material);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(Color.fromRGB(r, g, b));
            item.setItemMeta(meta);
        }
        return item;
    }

    /** Find a standing spot ~watch-distance from the player with clear line of sight. */
    private Location findWatchSpot(Player player) {
        World world = player.getWorld();
        double baseDistance = cfg().getDouble("watcher.watch-distance", 30);
        double jitter = cfg().getDouble("watcher.watch-distance-jitter", 2);
        Location playerLoc = player.getLocation();

        for (int attempt = 0; attempt < 48; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = baseDistance + (random.nextDouble() * 2 - 1) * jitter;
            int x = (int) Math.floor(playerLoc.getX() + Math.cos(angle) * distance);
            int z = (int) Math.floor(playerLoc.getZ() + Math.sin(angle) * distance);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Location candidate = groundSpot(world, x, z);
            if (candidate == null || !world.getWorldBorder().isInside(candidate)) {
                continue;
            }
            // Do not appear in another player's face.
            boolean tooCloseToSomeone = false;
            for (Player other : world.getPlayers()) {
                if (!other.equals(player)
                        && other.getLocation().distanceSquared(candidate) < 15 * 15) {
                    tooCloseToSomeone = true;
                    break;
                }
            }
            if (tooCloseToSomeone) {
                continue;
            }
            // He must be able to watch the player: clear line of sight both ways.
            if (hasClearSight(player.getEyeLocation(), eyeOf(candidate))) {
                return candidate;
            }
        }
        return null;
    }

    /** Feet location on solid ground at x/z, or null if not standable. */
    private Location groundSpot(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z);
        Block ground = world.getBlockAt(x, y, z);
        if (!ground.getType().isSolid() || isLeaves(ground.getType())) {
            return null;
        }
        Block feet = world.getBlockAt(x, y + 1, z);
        Block head = world.getBlockAt(x, y + 2, z);
        if (!feet.isPassable() || !head.isPassable()
                || feet.isLiquid() || head.isLiquid()) {
            return null;
        }
        return new Location(world, x + 0.5, y + 1, z + 0.5);
    }

    private Location eyeOf(Location feet) {
        return feet.clone().add(0, 1.62, 0);
    }

    private boolean isLeaves(Material material) {
        return material.name().endsWith("_LEAVES");
    }

    /** True if no block sits between the two points. */
    private boolean hasClearSight(Location from, Location to) {
        World world = from.getWorld();
        if (world == null || !world.equals(to.getWorld())) {
            return false;
        }
        Vector direction = to.toVector().subtract(from.toVector());
        double distance = direction.length();
        if (distance < 0.01) {
            return true;
        }
        RayTraceResult hit = world.rayTraceBlocks(
                from, direction.normalize(), distance, FluidCollisionMode.NEVER, true);
        return hit == null || hit.getHitBlock() == null
                || hit.getHitPosition().distance(to.toVector()) < 0.75;
    }

    // ------------------------------------------------------------------ tick

    private void tickWatchers() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Watcher>> it = watchersByTarget.entrySet().iterator();
        while (it.hasNext()) {
            Watcher watcher = it.next().getValue();
            Player target = plugin.getServer().getPlayer(watcher.targetId);

            if (!watcher.entity.isValid() || target == null || !target.isOnline()
                    || !target.getWorld().equals(watcher.entity.getWorld())) {
                finish(watcher, false);
                it.remove();
                continue;
            }

            boolean done = switch (watcher.state) {
                case WATCHING -> tickWatching(watcher, target, now);
                case HIDING -> tickHiding(watcher, target);
                case FLYING -> tickFlying(watcher);
            };
            if (done) {
                it.remove();
            }
        }
    }

    /** Returns true when the watcher is finished and should be forgotten. */
    private boolean tickWatching(Watcher watcher, Player target, long now) {
        Mob doom = watcher.entity;
        double distance = doom.getLocation().distance(target.getLocation());

        // Sabko dikh gaya: 2+ players looking at him at once -> green smoke fly.
        int viewers = countViewers(doom);
        int flyViewers = cfg().getInt("watcher.fly-if-viewers-at-least", 2);
        if (viewers >= flyViewers) {
            startFly(watcher, target);
            return false;
        }

        if (distance < cfg().getDouble("watcher.too-close-distance", 10)) {
            startHide(watcher, target);
            return false;
        }
        if (distance > cfg().getDouble("watcher.too-far-distance", 64)) {
            finish(watcher, true);
            return true;
        }
        long watchMs = cfg().getLong("watcher.watch-seconds", 45) * 1000L;
        if (now - watcher.spawnedAtMs > watchMs) {
            finish(watcher, true);
            return true;
        }

        // Stand still and stare at the target.
        faceTowards(doom, target.getEyeLocation());

        if (isLookingAt(target, doom)) {
            watcher.lookTicks += (int) TICK_INTERVAL;
            if (watcher.lookTicks >= cfg().getInt("watcher.look-confirm-ticks", 6)) {
                startHide(watcher, target);
            }
        } else {
            watcher.lookTicks = 0;
        }
        return false;
    }

    /** Is this player looking straight at Doom, with clear line of sight? */
    private boolean isLookingAt(Player player, LivingEntity doom) {
        Location eye = player.getEyeLocation();
        Location doomEye = doom.getEyeLocation();
        if (!eye.getWorld().equals(doomEye.getWorld())) {
            return false;
        }
        double distance = eye.distance(doomEye);
        if (distance > cfg().getDouble("watcher.max-spot-distance", 50)) {
            return false;
        }
        Vector toDoom = doomEye.toVector().subtract(eye.toVector()).normalize();
        Vector look = eye.getDirection().normalize();
        double angleDegrees = Math.toDegrees(Math.acos(
                Math.max(-1, Math.min(1, look.dot(toDoom)))));
        if (angleDegrees > cfg().getDouble("watcher.look-angle-degrees", 12)) {
            return false;
        }
        return player.hasLineOfSight(doom);
    }

    /** How many players are looking straight at Doom right now. */
    private int countViewers(Mob doom) {
        int count = 0;
        for (Player player : doom.getWorld().getPlayers()) {
            if (isLookingAt(player, doom)) {
                count++;
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- hiding

    /** Called when Doom is hit / spotted hard: green smoke fly, no hiding. */
    public void onSpotted(LivingEntity entity, boolean immediate) {
        for (Watcher watcher : watchersByTarget.values()) {
            if (watcher.entity.equals(entity) && watcher.state == State.WATCHING) {
                Player target = plugin.getServer().getPlayer(watcher.targetId);
                if (immediate) {
                    startFly(watcher, target);
                } else if (target != null) {
                    startHide(watcher, target);
                }
                return;
            }
        }
    }

    private void startHide(Watcher watcher, Player target) {
        Location hideSpot = findHideSpot(watcher.entity, target);
        if (hideSpot == null) {
            // Nothing to hide behind: green smoke and fly away instead.
            startFly(watcher, target);
            return;
        }
        watcher.state = State.HIDING;
        watcher.hideSpot = hideSpot;
        watcher.hideTicks = 0;

        Mob doom = watcher.entity;
        doom.setAI(true);
        doom.setAware(true);
        doom.setTarget(null);
        boolean pathing = doom.getPathfinder()
                .moveTo(hideSpot, cfg().getDouble("watcher.hide-speed", 1.6));
        if (!pathing) {
            // No path (cliff, water, fence...). Slip behind cover directly.
            smokeBurst(doom.getLocation().add(0, 1, 0), true);
            doom.teleport(hideSpot);
        }
    }

    /**
     * Best nearby spot the target cannot see: behind a tree, wall or rock.
     * Prefers close spots, and cover made of logs / leaves.
     */
    private Location findHideSpot(Mob doom, Player target) {
        World world = doom.getWorld();
        Location doomLoc = doom.getLocation();
        int radius = cfg().getInt("watcher.hide-search-radius", 9);

        Location best = null;
        double bestScore = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                double distSq = dx * dx + dz * dz;
                if (distSq < 4 || distSq > radius * radius) {
                    continue;
                }
                int x = doomLoc.getBlockX() + dx;
                int z = doomLoc.getBlockZ() + dz;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                Location candidate = groundSpot(world, x, z);
                if (candidate == null
                        || Math.abs(candidate.getY() - doomLoc.getY()) > 3) {
                    continue;
                }
                // The whole point: target must NOT see this spot.
                if (hasClearSight(target.getEyeLocation(), eyeOf(candidate))) {
                    continue;
                }
                double score = Math.sqrt(distSq);
                // Bonus if the thing blocking the view is a tree.
                Material cover = coverMaterial(target.getEyeLocation(), eyeOf(candidate));
                if (cover != null && (cover.name().contains("_LOG")
                        || cover.name().contains("_WOOD") || isLeaves(cover))) {
                    score -= 3;
                }
                // Penalty if some other player can still see the spot.
                for (Player other : world.getPlayers()) {
                    if (!other.equals(target)
                            && hasClearSight(other.getEyeLocation(), eyeOf(candidate))) {
                        score += 4;
                        break;
                    }
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
        }
        return best;
    }

    private Material coverMaterial(Location from, Location to) {
        Vector direction = to.toVector().subtract(from.toVector());
        double distance = direction.length();
        if (distance < 0.01) {
            return null;
        }
        RayTraceResult hit = from.getWorld().rayTraceBlocks(
                from, direction.normalize(), distance, FluidCollisionMode.NEVER, true);
        return hit != null && hit.getHitBlock() != null ? hit.getHitBlock().getType() : null;
    }

    private boolean tickHiding(Watcher watcher, Player target) {
        Mob doom = watcher.entity;
        doom.setTarget(null);
        watcher.hideTicks += (int) TICK_INTERVAL;

        boolean reached = watcher.hideSpot != null
                && doom.getLocation().distanceSquared(watcher.hideSpot) < 1.44;
        boolean hidden = !target.hasLineOfSight(doom);
        boolean timedOut = watcher.hideTicks
                >= cfg().getInt("watcher.hide-timeout-ticks", 40);

        // Behind cover (or out of time): green smoke, fly away, despawn.
        if ((reached && hidden) || timedOut) {
            startFly(watcher, target);
        }
        return false;
    }

    // ---------------------------------------------------------------- flying

    /** Green smoke burst, then Doom flies up and away and despawns mid-air. */
    private void startFly(Watcher watcher, Player target) {
        Mob doom = watcher.entity;
        watcher.state = State.FLYING;
        watcher.flyTicks = 0;

        Vector away;
        if (target != null && target.getWorld().equals(doom.getWorld())) {
            away = doom.getLocation().toVector()
                    .subtract(target.getLocation().toVector());
            away.setY(0);
            if (away.lengthSquared() < 0.01) {
                away = new Vector(1, 0, 0);
            }
            away.normalize();
        } else {
            away = doom.getLocation().getDirection().setY(0).normalize();
        }
        double flySpeed = cfg().getDouble("watcher.fly-speed", 0.55);
        watcher.flyVelocity = away.multiply(flySpeed)
                .add(new Vector(0, cfg().getDouble("watcher.fly-rise", 0.45), 0));

        doom.setAI(false);
        doom.setAware(false);
        doom.setGravity(false);
        doom.setTarget(null);
        faceTowards(doom, doom.getLocation().clone().add(away).add(0, 1, 0));

        greenSmoke(doom.getLocation().add(0, 1, 0), 60);
        vanishSound(doom.getLocation());
    }

    private boolean tickFlying(Watcher watcher) {
        Mob doom = watcher.entity;
        watcher.flyTicks += (int) TICK_INTERVAL;

        Location next = doom.getLocation().add(
                watcher.flyVelocity.clone().multiply(TICK_INTERVAL));
        doom.teleport(next);
        greenSmoke(next.clone().add(0, 0.6, 0), 14);

        if (watcher.flyTicks >= cfg().getInt("watcher.fly-ticks", 36)) {
            greenSmoke(next.clone().add(0, 1, 0), 70);
            finish(watcher, true);
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------- finishing

    /** Remove Doom and start the target's cooldown. */
    private void finish(Watcher watcher, boolean effects) {
        if (effects && watcher.entity.isValid()) {
            smokeBurst(watcher.entity.getLocation().add(0, 1, 0), true);
        }
        watcher.entity.remove();
        long cooldownMs = cfg().getLong("watcher.cooldown-seconds", 300) * 1000L;
        cooldownUntilMs.put(watcher.targetId, System.currentTimeMillis() + cooldownMs);
    }

    /** Manual despawn for a target (admin command). True if one was active. */
    public boolean despawnFor(Player player) {
        Watcher watcher = watchersByTarget.remove(player.getUniqueId());
        if (watcher == null) {
            return false;
        }
        finish(watcher, true);
        return true;
    }

    public int despawnAll() {
        int count = watchersByTarget.size();
        List<Watcher> all = new ArrayList<>(watchersByTarget.values());
        watchersByTarget.clear();
        all.forEach(w -> finish(w, true));
        return count;
    }

    public boolean hasWatcher(Player player) {
        return watchersByTarget.containsKey(player.getUniqueId());
    }

    public List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        watchersByTarget.forEach((targetId, watcher) -> {
            Player target = plugin.getServer().getPlayer(targetId);
            String name = target != null ? target.getName() : targetId.toString();
            double distance = target != null
                    ? watcher.entity.getLocation().distance(target.getLocation()) : -1;
            lines.add(name + " - " + watcher.state
                    + (distance >= 0 ? " - " + Math.round(distance) + " blocks" : ""));
        });
        return lines;
    }

    public void noteJoin(Player player) {
        joinedAtMs.put(player.getUniqueId(), System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- effects

    private void faceTowards(Mob doom, Location lookAt) {
        Location from = doom.getLocation();
        Vector direction = lookAt.toVector().subtract(from.clone().add(0, 1.62, 0).toVector());
        if (direction.lengthSquared() < 0.0001) {
            return;
        }
        Location facing = from.clone().setDirection(direction);
        doom.setRotation(facing.getYaw(), facing.getPitch());
    }

    private void smokeBurst(Location location, boolean green) {
        if (!cfg().getBoolean("appearance.particles", true)) {
            return;
        }
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        world.spawnParticle(Particle.SMOKE, location, 25, 0.35, 0.6, 0.35, 0.02);
        if (green) {
            greenSmoke(location, 40);
        }
    }

    /** Doom's signature green smoke. */
    private void greenSmoke(Location location, int count) {
        if (!cfg().getBoolean("appearance.particles", true)) {
            return;
        }
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        Particle.DustOptions green = new Particle.DustOptions(Color.fromRGB(20, 200, 70), 1.6f);
        world.spawnParticle(Particle.DUST, location, count, 0.4, 0.7, 0.4, 0.03, green);
        world.spawnParticle(Particle.HAPPY_VILLAGER, location,
                Math.max(4, count / 4), 0.4, 0.7, 0.4, 0.02);
        world.spawnParticle(Particle.SMOKE, location,
                Math.max(6, count / 3), 0.35, 0.6, 0.35, 0.02);
    }

    private void vanishSound(Location location) {
        if (!cfg().getBoolean("appearance.vanish-sound", true)) {
            return;
        }
        location.getWorld().playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 0.7f);
    }
}
