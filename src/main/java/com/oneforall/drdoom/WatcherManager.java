package com.oneforall.drdoom;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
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
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Spawns and drives Dr Doom watchers.
 *
 * The watcher is a real entity, so every nearby player can see him.
 * Herobrine behaviour: he appears in the target's peripheral vision,
 * half-hidden behind cover, stands perfectly still and stares. When
 * spotted he holds the stare for a moment, strikes with green
 * lightning magic, then runs behind a tree / object and retreats
 * backwards into a wall of green smoke. Doom cannot fly. If two or
 * more players are looking at him at once, he skips the hiding and
 * retreats straight into the smoke.
 */
public final class WatcherManager {

    private enum State { WATCHING, HIDING, RETREATING }

    private static final class Watcher {
        final UUID targetId;
        final LivingEntity entity;
        /** Exact ground spot he stands on while watching - never sinks. */
        final Location anchor;
        State state = State.WATCHING;
        long spawnedAtMs = System.currentTimeMillis();
        int lookTicks;
        int multiLookTicks;
        int hideTicks;
        int retreatTicks;
        Location hideSpot;
        Vector retreatDirection;
        Location smokeCenter;
        boolean attacked;
        /** True if spawned by /drdoom spawn - exempt from the daily auto cap. */
        final boolean manual;
        /** Log entry for this visit, outcome filled in when he leaves. */
        DoomLog.Entry logEntry;
        String outcome = "vanished";
        /** Players who have looked straight at Doom while he watched. */
        final Set<UUID> seenBy = new HashSet<>();
        boolean partingMessageSent;

        Watcher(UUID targetId, LivingEntity entity, Location anchor, boolean manual) {
            this.targetId = targetId;
            this.entity = entity;
            this.anchor = anchor.clone();
            this.manual = manual;
        }
    }

    /** How often watcher logic runs. 2 ticks = 0.1s, smooth look checks. */
    private static final long TICK_INTERVAL = 2L;

    private final DrDoomPlugin plugin;
    private final DoomLog doomLog;
    private final Random random = new Random();
    private final Map<UUID, Watcher> watchersByTarget = new HashMap<>();
    private final Map<UUID, Long> cooldownUntilMs = new HashMap<>();
    private final Map<UUID, Long> joinedAtMs = new HashMap<>();
    /** Green traces left where Doom stood, fading over time. */
    private final List<Trace> traces = new ArrayList<>();

    private record Trace(Location location, long expiresAtMs) {}

    private BukkitTask tickTask;
    private BukkitTask spawnTask;

    public WatcherManager(DrDoomPlugin plugin) {
        this.plugin = plugin;
        this.doomLog = new DoomLog(plugin);
    }

    public DoomLog doomLog() {
        return doomLog;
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
            completeLog(watcher, "plugin-stop");
            watcher.entity.remove();
        }
        watchersByTarget.clear();
        traces.clear();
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
        double baseChance = cfg().getDouble("watcher.spawn-chance", 0.08);
        long now = System.currentTimeMillis();

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (watchersByTarget.size() >= max) {
                return;
            }
            if (!isEligible(player, now) || watchersByTarget.containsKey(player.getUniqueId())) {
                continue;
            }
            // Herobrine is rarer in daylight, likelier at night / low light.
            long time = player.getWorld().getTime();
            // Underground / in a cave counts as night: Doom spawns there too.
            Block atPlayer = player.getLocation().getBlock();
            boolean underground = atPlayer.getLightFromSky() <= 7
                    && atPlayer.getLightFromBlocks() <= 7;
            boolean night = (time >= 13000 && time <= 23000) || underground;
            double chance = baseChance * (night
                    ? cfg().getDouble("watcher.night-spawn-multiplier", 2.0)
                    : cfg().getDouble("watcher.day-spawn-multiplier", 0.5));
            if (random.nextDouble() < chance) {
                spawnFor(player, false);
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
        if (now < cooldownUntilMs.getOrDefault(player.getUniqueId(), 0L)) {
            return false;
        }
        // Daily cap: Doom goes to a player at most this many times a day
        // on his own (Europe/London date). Manual /drdoom spawn is exempt.
        int cap = cfg().getInt("watcher.daily-auto-cap", 2);
        return cap <= 0 || doomLog.autoCountToday(player.getUniqueId()) < cap;
    }

    /**
     * Try to place Doom about watch-distance blocks from the player,
     * somewhere he can see the player and the player could see him.
     * Returns true if he appeared.
     */
    /** Manual spawn (admin command) - exempt from the daily auto cap. */
    public boolean spawnFor(Player player) {
        return spawnFor(player, true);
    }

    public boolean spawnFor(Player player, boolean manual) {
        if (watchersByTarget.containsKey(player.getUniqueId())) {
            return false;
        }
        Location spot = findWatchSpot(player);
        if (spot == null) {
            return false;
        }

        LivingEntity doom = createDoom(spot);
        if (doom == null) {
            return false;
        }
        faceTowards(doom, player.getEyeLocation());
        Watcher watcher = new Watcher(player.getUniqueId(), doom, spot, manual);
        watcher.logEntry = doomLog.record(player.getName(), player.getUniqueId(), manual);
        watchersByTarget.put(player.getUniqueId(), watcher);
        // No spawn smoke: Herobrine is simply THERE when you notice him.
        // Only a faint, hard-to-place sound for the target.
        presenceSound(player);
        return true;
    }

    private LivingEntity createDoom(Location spot) {
        World world = spot.getWorld();
        if (world == null) {
            return null;
        }
        // Player-type entity (mannequin) wearing the Dr Doom skin - NOT a zombie.
        Mannequin doom = (Mannequin) world.spawnEntity(spot, EntityType.MANNEQUIN);
        doom.setProfile(doomProfile());
        doom.setDescription(Component.empty());
        doom.setImmovable(true);
        doom.setAI(false);              // stands still and watches
        // No gravity ever: a mannequin with gravity sinks into slopes /
        // cover blocks. All movement (hide, fly) is manual teleporting.
        doom.setGravity(false);
        doom.setVelocity(new Vector(0, 0, 0));
        doom.setSilent(true);
        doom.setInvulnerable(true);
        doom.setCollidable(false);
        doom.setCanPickupItems(false);
        doom.setPersistent(false);
        doom.setRemoveWhenFarAway(false);
        doom.getPersistentDataContainer()
                .set(plugin.watcherKey(), PersistentDataType.BYTE, (byte) 1);

        String name = cfg().getString("appearance.name", "Dr Doom");
        doom.customName(Component.text(name, NamedTextColor.GOLD, TextDecoration.BOLD));
        doom.setCustomNameVisible(cfg().getBoolean("appearance.show-nameplate", false));
        return doom;
    }

    /**
     * Dr Doom skin + normal player cape (green Migrator cape) in the
     * profile textures property, exactly like a real player's cape.
     * The textures JSON is unsigned with signatureRequired=false:
     * this is an offline-mode server and both texture URLs point at
     * textures.minecraft.net, so clients accept skin + cape from it.
     * (A signed property cannot be edited to add a cape - Mojang's
     * signature would break and the skin would be lost.)
     */
    private ResolvableProfile doomProfile() {
        String value = cfg().getString("appearance.skin-value", "");
        String signature = cfg().getString("appearance.skin-signature", "");
        UUID uuid = UUID.nameUUIDFromBytes(
                "OneForAllDrDoom".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ResolvableProfile.Builder builder = ResolvableProfile.resolvableProfile()
                .name("DrDoom")
                .uuid(uuid);
        String skinUrl = extractSkinUrl(value);
        String capeUrl = cfg().getString("appearance.cape-url",
                "http://textures.minecraft.net/texture/2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933");
        boolean cape = cfg().getBoolean("appearance.cape", true)
                && capeUrl != null && !capeUrl.isBlank() && skinUrl != null;
        if (cape) {
            String json = "{\"timestamp\":" + System.currentTimeMillis()
                    + ",\"profileId\":\"" + uuid.toString().replace("-", "") + "\""
                    + ",\"profileName\":\"DrDoom\""
                    + ",\"signatureRequired\":false"
                    + ",\"textures\":{\"SKIN\":{\"url\":\"" + skinUrl + "\"}"
                    + ",\"CAPE\":{\"url\":\"" + capeUrl + "\"}}}";
            String encoded = java.util.Base64.getEncoder().encodeToString(
                    json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            builder.addProperty(new ProfileProperty("textures", encoded, null));
        } else if (value != null && !value.isBlank()) {
            builder.addProperty(new ProfileProperty("textures", value,
                    signature == null || signature.isBlank() ? null : signature));
        }
        return builder.build();
    }

    /** Pull the SKIN url out of the signed textures value in config. */
    private String extractSkinUrl(String texturesValue) {
        if (texturesValue == null || texturesValue.isBlank()) {
            return null;
        }
        try {
            String json = new String(java.util.Base64.getDecoder().decode(texturesValue),
                    java.nio.charset.StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"SKIN\"\\s*:\\s*\\{\\s*\"url\"\\s*:\\s*\"([^\"]+)\"")
                    .matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Herobrine-style peek spot: Doom stands BEHIND a tree / object about
     * watch-distance away, half hidden, only part of him visible around
     * the cover. Falls back to an open spot only if no cover exists nearby.
     */
    private Location findWatchSpot(Player player) {
        if (cfg().getBoolean("watcher.peek-from-cover", true)) {
            Location peek = findPeekSpot(player);
            if (peek != null) {
                return peek;
            }
        }
        return findOpenSpot(player);
    }

    private Location findPeekSpot(Player player) {
        World world = player.getWorld();
        Location playerLoc = player.getLocation();
        double baseDistance = cfg().getDouble("watcher.watch-distance", 15);
        int minR = (int) Math.max(8, baseDistance - 5);
        int maxR = (int) (baseDistance + 5);
        double sideOffset = cfg().getDouble("watcher.peek-side-offset", 0.38);

        Location best = null;
        double bestScore = Double.MAX_VALUE;

        for (int dx = -maxR; dx <= maxR; dx++) {
            for (int dz = -maxR; dz <= maxR; dz++) {
                double distSq = dx * dx + dz * dz;
                if (distSq < minR * minR || distSq > maxR * maxR) {
                    continue;
                }
                int x = playerLoc.getBlockX() + dx;
                int z = playerLoc.getBlockZ() + dz;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                Location candidate = groundSpotNear(world, x, z, playerLoc.getY());
                if (candidate == null || !world.getWorldBorder().isInside(candidate)) {
                    continue;
                }
                // Cover column: one block from Doom towards the player,
                // solid at feet + head height (tree trunk, wall, rock...).
                Vector toPlayer = playerLoc.toVector().subtract(candidate.toVector());
                toPlayer.setY(0);
                if (toPlayer.lengthSquared() < 0.01) {
                    continue;
                }
                toPlayer.normalize();
                int coverX = x + (int) Math.round(toPlayer.getX());
                int coverZ = z + (int) Math.round(toPlayer.getZ());
                if (coverX == x && coverZ == z) {
                    continue;
                }
                int feetY = candidate.getBlockY();
                Block coverLow = world.getBlockAt(coverX, feetY, coverZ);
                Block coverHigh = world.getBlockAt(coverX, feetY + 1, coverZ);
                if (!coverLow.getType().isSolid() || !coverHigh.getType().isSolid()
                        || isLeaves(coverLow.getType())) {
                    continue;
                }
                // Shift sideways so half of him peeks around the cover.
                Vector side = new Vector(-toPlayer.getZ(), 0, toPlayer.getX());
                for (int sign = -1; sign <= 1; sign += 2) {
                    Location peek = candidate.clone().add(side.clone().multiply(sideOffset * sign));
                    // Side shift can cross into a neighbouring column with a
                    // different ground height - stand on that surface instead.
                    Location shiftedGround = groundSpotNear(world,
                            peek.getBlockX(), peek.getBlockZ(), candidate.getY());
                    if (shiftedGround != null
                            && Math.abs(shiftedGround.getY() - candidate.getY()) <= 1.5) {
                        peek.setY(shiftedGround.getY());
                    }
                    Location eye = eyeOf(peek);
                    Location shoulderOut = eye.clone().add(side.clone().multiply(0.38 * sign));
                    Location shoulderIn = eye.clone().add(side.clone().multiply(-0.38 * sign));
                    // Peek test: outer half visible, inner half hidden by cover.
                    if (!hasClearSight(player.getEyeLocation(), shoulderOut)
                            || hasClearSight(player.getEyeLocation(), shoulderIn)) {
                        continue;
                    }
                    boolean tooClose = false;
                    for (Player other : world.getPlayers()) {
                        if (!other.equals(player)
                                && other.getLocation().distanceSquared(peek) < 7 * 7) {
                            tooClose = true;
                            break;
                        }
                    }
                    if (tooClose) {
                        continue;
                    }
                    // Peripheral vision: prefer 45-70 degrees off the
                    // target's look direction, never dead ahead / behind.
                    double viewAngle = viewAngleDegrees(player, peek);
                    double minAngle = cfg().getDouble("watcher.spawn-min-view-angle", 35);
                    double maxAngle = cfg().getDouble("watcher.spawn-max-view-angle", 85);
                    if (viewAngle < minAngle || viewAngle > maxAngle) {
                        continue;
                    }
                    double score = Math.abs(Math.sqrt(distSq) - baseDistance)
                            + Math.abs(viewAngle - 57) * 0.35;
                    String cover = coverLow.getType().name();
                    if (cover.contains("_LOG") || cover.contains("_WOOD")
                            || cover.contains("_STEM")) {
                        score -= 6; // tree peek first, Herobrine style
                    }
                    if (score < bestScore) {
                        bestScore = score;
                        best = peek;
                    }
                }
            }
        }
        return best;
    }

    /** Open standing spot ~watch-distance away (fallback, no cover found). */
    private Location findOpenSpot(Player player) {
        World world = player.getWorld();
        double baseDistance = cfg().getDouble("watcher.watch-distance", 15);
        double jitter = cfg().getDouble("watcher.watch-distance-jitter", 2);
        Location playerLoc = player.getLocation();

        Vector look = player.getEyeLocation().getDirection();
        double lookAngle = Math.atan2(look.getZ(), look.getX());
        for (int attempt = 0; attempt < 96; attempt++) {
            // 45-70 degrees to either side of where the target is looking.
            double offset = Math.toRadians(45 + random.nextDouble() * 25)
                    * (random.nextBoolean() ? 1 : -1);
            double angle = lookAngle + offset;
            double distance = baseDistance + (random.nextDouble() * 2 - 1) * jitter;
            int x = (int) Math.floor(playerLoc.getX() + Math.cos(angle) * distance);
            int z = (int) Math.floor(playerLoc.getZ() + Math.sin(angle) * distance);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Location candidate = groundSpotNear(world, x, z, playerLoc.getY());
            if (candidate == null || !world.getWorldBorder().isInside(candidate)) {
                continue;
            }
            boolean tooCloseToSomeone = false;
            for (Player other : world.getPlayers()) {
                if (!other.equals(player)
                        && other.getLocation().distanceSquared(candidate) < 8 * 8) {
                    tooCloseToSomeone = true;
                    break;
                }
            }
            if (tooCloseToSomeone) {
                continue;
            }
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
        // Feet exactly on the block's top surface (slabs, paths, snow...),
        // not blindly y+1 which can clip into taller collision shapes.
        return new Location(world, x + 0.5, ground.getBoundingBox().getMaxY(), z + 0.5);
    }

    /** Standable spot near a reference height (works under tree canopy too). */
    private Location groundSpotNear(World world, int x, int z, double refY) {
        for (int y = (int) Math.ceil(refY) + 6; y >= (int) Math.floor(refY) - 18; y--) {
            Block ground = world.getBlockAt(x, y, z);
            if (!ground.getType().isSolid() || isLeaves(ground.getType())) {
                continue;
            }
            Block feet = world.getBlockAt(x, y + 1, z);
            Block head = world.getBlockAt(x, y + 2, z);
            if (feet.isPassable() && head.isPassable()
                    && !feet.isLiquid() && !head.isLiquid()) {
                return new Location(world, x + 0.5,
                        ground.getBoundingBox().getMaxY(), z + 0.5);
            }
        }
        // No surface fallback: if the player is in a cave, Doom must
        // find a cave spot near their height, never the surface above.
        return null;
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

    /** Angle between the player's look direction and a spot, in degrees. */
    private double viewAngleDegrees(Player player, Location spot) {
        Vector look = player.getEyeLocation().getDirection();
        look.setY(0);
        Vector toSpot = spot.toVector().subtract(player.getEyeLocation().toVector());
        toSpot.setY(0);
        if (look.lengthSquared() < 0.01 || toSpot.lengthSquared() < 0.01) {
            return 0;
        }
        double dot = look.normalize().dot(toSpot.normalize());
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot))));
    }

    /** Faint cave-like sound only the target hears when Doom appears. */
    private void presenceSound(Player player) {
        if (!cfg().getBoolean("appearance.presence-sound", true)) {
            return;
        }
        player.playSound(player.getLocation(), Sound.AMBIENT_CAVE, 0.35f, 0.6f);
    }

    // ------------------------------------------------------------------ tick

    private void tickWatchers() {
        long now = System.currentTimeMillis();
        tickTraces(now);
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
                case RETREATING -> tickRetreating(watcher, target);
            };
            if (done) {
                it.remove();
            }
        }
    }

    /** Returns true when the watcher is finished and should be forgotten. */
    private boolean tickWatching(Watcher watcher, Player target, long now) {
        LivingEntity doom = watcher.entity;
        double distance = doom.getLocation().distance(target.getLocation());

        // Sabko dikh gaya: 2+ players looking at him at once -> smoke retreat.
        int viewers = recordViewers(watcher);
        int retreatViewers = cfg().getInt("watcher.retreat-if-viewers-at-least", 2);
        if (viewers >= retreatViewers) {
            // Sabko dikh gaya - but he still holds the stare a beat first,
            // so everyone registers him before the smoke retreat
            // (the magic strike comes during the retreat, not before).
            watcher.multiLookTicks += (int) TICK_INTERVAL;
            if (watcher.multiLookTicks
                    >= cfg().getInt("watcher.look-confirm-ticks", 30)) {
                watcher.outcome = "seen-by-many";
                sendPartingMessage(watcher);
                startRetreat(watcher, target);
            }
            return false;
        }
        watcher.multiLookTicks = 0;

        if (distance < cfg().getDouble("watcher.too-close-distance", 8)) {
            watcher.outcome = "too-close";
            sendPartingMessage(watcher);
            startHide(watcher, target);
            return false;
        }
        if (distance > cfg().getDouble("watcher.too-far-distance", 48)) {
            // Even when the target runs off, Doom retreats into smoke
            // and strikes during the retreat.
            watcher.outcome = "too-far";
            sendPartingMessage(watcher);
            startRetreat(watcher, target);
            return false;
        }
        long watchMs = cfg().getLong("watcher.watch-seconds", 45) * 1000L;
        if (now - watcher.spawnedAtMs > watchMs) {
            // Watch time over unseen: smoke retreat, strike during it.
            watcher.outcome = "timeout";
            sendPartingMessage(watcher);
            startRetreat(watcher, target);
            return false;
        }

        // Stand still and stare at the target. Pin him to his ground
        // anchor so physics / collisions can never sink him into the
        // ground or shove him off his peek spot.
        if (doom.getLocation().distanceSquared(watcher.anchor) > 0.0025) {
            Location pinned = watcher.anchor.clone();
            pinned.setYaw(doom.getLocation().getYaw());
            pinned.setPitch(doom.getLocation().getPitch());
            doom.teleport(pinned);
            doom.setVelocity(new Vector(0, 0, 0));
        }
        faceTowards(doom, target.getEyeLocation());

        if (isLookingAt(target, doom)) {
            watcher.lookTicks += (int) TICK_INTERVAL;
            if (watcher.lookTicks >= cfg().getInt("watcher.look-confirm-ticks", 30)) {
                watcher.outcome = "seen";
                sendPartingMessage(watcher);
                startHide(watcher, target);
            }
        } else {
            // Stare-lock decays slowly instead of resetting: a quick
            // glance away does not save you once you have seen him.
            watcher.lookTicks = Math.max(0, watcher.lookTicks - (int) TICK_INTERVAL);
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
        if (distance > cfg().getDouble("watcher.max-spot-distance", 40)) {
            return false;
        }
        Vector toDoom = doomEye.toVector().subtract(eye.toVector()).normalize();
        Vector look = eye.getDirection().normalize();
        double angleDegrees = Math.toDegrees(Math.acos(
                Math.max(-1, Math.min(1, look.dot(toDoom)))));
        if (angleDegrees > cfg().getDouble("watcher.look-angle-degrees", 12)) {
            return false;
        }
        return canSeeDoom(player, doom);
    }

    /** True if any part of Doom is visible - he peeks from behind cover. */
    private boolean canSeeDoom(Player player, LivingEntity doom) {
        Location eye = player.getEyeLocation();
        Location doomEye = doom.getEyeLocation();
        if (hasClearSight(eye, doomEye)) {
            return true;
        }
        Vector toDoom = doomEye.toVector().subtract(eye.toVector());
        toDoom.setY(0);
        if (toDoom.lengthSquared() < 0.01) {
            return false;
        }
        toDoom.normalize();
        Vector side = new Vector(-toDoom.getZ(), 0, toDoom.getX());
        return hasClearSight(eye, doomEye.clone().add(side.clone().multiply(0.38)))
                || hasClearSight(eye, doomEye.clone().add(side.clone().multiply(-0.38)))
                || hasClearSight(eye, doom.getLocation().clone().add(0, 0.9, 0)
                        .add(side.clone().multiply(0.38)))
                || hasClearSight(eye, doom.getLocation().clone().add(0, 0.9, 0)
                        .add(side.clone().multiply(-0.38)));
    }

    /** Players looking straight at Doom right now; remembers everyone who saw him. */
    private int recordViewers(Watcher watcher) {
        int count = 0;
        for (Player player : watcher.entity.getWorld().getPlayers()) {
            if (isLookingAt(player, watcher.entity)) {
                watcher.seenBy.add(player.getUniqueId());
                count++;
            }
        }
        return count;
    }

    /**
     * Doom's parting line, sent only to players who saw him and players
     * within message-radius blocks of him - never to the whole server.
     * Sent once per watcher, when he is spotted and leaves.
     */
    private void sendPartingMessage(Watcher watcher) {
        if (watcher.partingMessageSent
                || !cfg().getBoolean("message.enabled", true)) {
            return;
        }
        watcher.partingMessageSent = true;
        LivingEntity doom = watcher.entity;
        double radius = cfg().getDouble("message.radius", 50);
        String text = cfg().getString("message.text",
                "Hell answers to me! For I am DOOM!");
        String speaker = cfg().getString("message.speaker", "Dr Doom");
        Component line = Component.text("<" + speaker + "> ", NamedTextColor.DARK_GREEN,
                        TextDecoration.BOLD)
                .append(Component.text(text, NamedTextColor.GREEN, TextDecoration.BOLD));

        Set<UUID> sent = new HashSet<>();
        for (Player player : doom.getWorld().getPlayers()) {
            boolean sawHim = watcher.seenBy.contains(player.getUniqueId());
            boolean inRadius = player.getLocation()
                    .distanceSquared(doom.getLocation()) <= radius * radius;
            if ((sawHim || inRadius) && sent.add(player.getUniqueId())) {
                player.sendMessage(line);
            }
        }
    }

    // ---------------------------------------------------------------- hiding

    /** Called when Doom is hit / spotted hard: smoke retreat, strike during it. */
    public void onSpotted(LivingEntity entity, boolean immediate) {
        for (Watcher watcher : watchersByTarget.values()) {
            if (watcher.entity.equals(entity) && watcher.state == State.WATCHING) {
                watcher.outcome = "hit";
                Player target = plugin.getServer().getPlayer(watcher.targetId);
                watcher.seenBy.add(watcher.targetId);
                sendPartingMessage(watcher);
                if (immediate) {
                    startRetreat(watcher, target);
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
            // Nothing to hide behind: straight into the smoke instead.
            startRetreat(watcher, target);
            return;
        }
        watcher.state = State.HIDING;
        watcher.hideSpot = hideSpot;
        watcher.hideTicks = 0;

        LivingEntity doom = watcher.entity;
        doom.setGravity(false);
        doom.setVelocity(new Vector(0, 0, 0));
        if (doom instanceof Mannequin mannequin) {
            mannequin.setImmovable(false);
        }
        smokeBurst(doom.getLocation().add(0, 1, 0), true);
        smokeField(doom.getLocation());
    }

    /**
     * Best nearby spot the target cannot see: behind a tree, wall or rock.
     * Prefers close spots, and cover made of logs / leaves.
     */
    private Location findHideSpot(LivingEntity doom, Player target) {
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
                Location candidate = groundSpotNear(world, x, z, doomLoc.getY());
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
        LivingEntity doom = watcher.entity;
        watcher.hideTicks += (int) TICK_INTERVAL;
        smokeField(doom.getLocation());

        // Player-type entity has no mob AI: glide-run behind cover manually.
        if (watcher.hideSpot != null) {
            Location from = doom.getLocation();
            Vector step = watcher.hideSpot.toVector().subtract(from.toVector());
            double length = step.length();
            if (length > 0.05) {
                double speed = 0.22 * cfg().getDouble("watcher.hide-speed", 1.6);
                Vector move = step.normalize().multiply(Math.min(speed, length));
                Location next = from.clone().add(move);
                // Never dip below the ground surface while running to cover
                // (straight-line interpolation cuts through slopes).
                Location surface = groundSpotNear(next.getWorld(),
                        next.getBlockX(), next.getBlockZ(), next.getY());
                if (surface != null && next.getY() < surface.getY()) {
                    next.setY(surface.getY());
                }
                doom.teleport(next);
                doom.setVelocity(new Vector(0, 0, 0));
                faceTowards(doom, next.clone().add(move).add(0, 1.62, 0));
            }
        }

        boolean reached = watcher.hideSpot != null
                && doom.getLocation().distanceSquared(watcher.hideSpot) < 1.44;
        boolean hidden = !canSeeDoom(target, doom);
        boolean timedOut = watcher.hideTicks
                >= cfg().getInt("watcher.hide-timeout-ticks", 40);

        // Behind cover (or out of time): retreat into the smoke, despawn.
        if ((reached && hidden) || timedOut) {
            startRetreat(watcher, target);
        }
        return false;
    }

    // ------------------------------------------------------- magic + retreat

    /**
     * Green lightning from Doom's hand into the watched player, fired
     * DURING the smoke retreat (retreat starts first, then he strikes
     * from inside the smoke): 1 heart of magic damage plus ~5 blocks
     * of knockback away from Doom, no fire, no real lightning.
     * Once per watcher. Beam always visible; damage survival/adventure only.
     */
    private void magicAttack(Watcher watcher, Player target) {
        if (watcher.attacked || target == null || !target.isOnline()
                || !cfg().getBoolean("watcher.magic-attack", true)) {
            return;
        }
        watcher.attacked = true;
        LivingEntity doom = watcher.entity;
        World world = doom.getWorld();
        Location hand = doom.getEyeLocation().add(0, -0.35, 0);
        Location chest = target.getLocation().add(0, 1.1, 0);

        // Jagged green lightning beam, hand to chest.
        Particle.DustOptions green = new Particle.DustOptions(Color.fromRGB(40, 255, 90), 1.1f);
        Vector path = chest.toVector().subtract(hand.toVector());
        int segments = 26;
        for (int i = 0; i <= segments; i++) {
            double t = (double) i / segments;
            Location point = hand.clone().add(path.clone().multiply(t));
            if (i > 0 && i < segments) {
                point.add((random.nextDouble() - 0.5) * 0.45,
                        (random.nextDouble() - 0.5) * 0.45,
                        (random.nextDouble() - 0.5) * 0.45);
            }
            world.spawnParticle(Particle.DUST, point, 3, 0.05, 0.05, 0.05, 0.01, green);
            world.spawnParticle(Particle.ELECTRIC_SPARK, point, 2, 0.06, 0.06, 0.06, 0.02);
        }
        greenSmoke(chest, 24);
        world.playSound(hand, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.55f, 1.5f);
        world.playSound(chest, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.7f, 0.8f);

        // Beam + sound always show (even creative/spectator, so admins
        // testing him see the strike); damage only in survival/adventure.
        if (target.getGameMode() == GameMode.SURVIVAL
                || target.getGameMode() == GameMode.ADVENTURE) {
            double hearts = cfg().getDouble("watcher.magic-attack-hearts", 1.0);
            DeathAttribution.record(target, "Dr Doom",
                    net.kyori.adventure.text.format.NamedTextColor.GOLD);
            target.damage(hearts * 2.0, DamageSource.builder(DamageType.MAGIC)
                    .withCausingEntity(doom).withDirectEntity(doom).build());
        }

        // Knockback: shove the target ~5 blocks away from Doom with a
        // small lift so the push is felt. Applied after damage so it
        // overrides any vanilla damage knockback. Spectators excluded.
        if (target.getGameMode() != GameMode.SPECTATOR) {
            double knockbackBlocks = cfg().getDouble(
                    "watcher.magic-attack-knockback-blocks", 5.0);
            Vector push = target.getLocation().toVector()
                    .subtract(doom.getLocation().toVector());
            push.setY(0);
            if (push.lengthSquared() < 0.01) {
                push = doom.getLocation().getDirection().setY(0);
            }
            if (push.lengthSquared() < 0.01) {
                push = new Vector(1, 0, 0);
            }
            push.normalize().multiply(knockbackBlocks * 0.17);
            push.setY(0.45);
            target.setVelocity(push);
        }
    }

    /**
     * Doom cannot fly. A wall of green smoke rises behind him and he
     * walks backwards into it, covered for retreat-distance blocks,
     * then despawns inside the smoke.
     */
    private void startRetreat(Watcher watcher, Player target) {
        LivingEntity doom = watcher.entity;
        watcher.state = State.RETREATING;
        watcher.retreatTicks = 0;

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
        watcher.retreatDirection = away;

        doom.setAI(false);
        doom.setGravity(false);
        if (doom instanceof Mannequin mannequin) {
            mannequin.setImmovable(false);
        }
        if (target != null) {
            faceTowards(doom, target.getEyeLocation());
        }
        // 20x20 block area around his retreat path fills with green
        // smoke first, then he walks back through it and disappears.
        watcher.smokeCenter = doom.getLocation().add(away.clone().multiply(10));
        smokeField(watcher.smokeCenter);
        greenSmoke(doom.getLocation().add(0, 1, 0), 60);
        vanishSound(doom.getLocation());
    }

    private boolean tickRetreating(Watcher watcher, Player target) {
        LivingEntity doom = watcher.entity;
        watcher.retreatTicks += (int) TICK_INTERVAL;

        // Retreat starts first; the magic strike fires from inside the
        // smoke partway through it (default ~1s in), never before he
        // starts moving back.
        if (!watcher.attacked
                && watcher.retreatTicks >= cfg().getInt(
                        "watcher.magic-attack-delay-ticks", 20)) {
            magicAttack(watcher, target);
        }
        int totalTicks = Math.max(10, cfg().getInt("watcher.retreat-ticks", 60));
        double distance = cfg().getDouble("watcher.retreat-distance", 20);
        double step = distance / totalTicks * TICK_INTERVAL;

        Location next = doom.getLocation()
                .add(watcher.retreatDirection.clone().multiply(step));
        Location surface = groundSpotNear(next.getWorld(),
                next.getBlockX(), next.getBlockZ(), next.getY());
        boolean blocked = surface == null
                || Math.abs(surface.getY() - next.getY()) > 2.5;
        if (!blocked) {
            next.setY(surface.getY());
            doom.teleport(next);
            doom.setVelocity(new Vector(0, 0, 0));
            if (target != null && target.isOnline()) {
                faceTowards(doom, target.getEyeLocation());
            }
            if (watcher.smokeCenter != null) {
                smokeField(watcher.smokeCenter);
            }
        }

        if (blocked || watcher.retreatTicks >= totalTicks) {
            // Blocked early (e.g. cave wall): still strike before vanishing.
            if (!watcher.attacked) {
                magicAttack(watcher, target);
            }
            greenSmoke(doom.getLocation().add(0, 1, 0), 80);
            if (watcher.smokeCenter != null) {
                smokeField(watcher.smokeCenter);
            }
            finish(watcher, true);
            return true;
        }
        return false;
    }

    /**
     * Green smoke covering roughly a 20x20 block area (centred on the
     * retreat path) and ~3 blocks tall, but NOT a box: points are
     * gaussian-scattered so density is thick in the centre and thins
     * out to irregular, ragged edges, the column is tallest (~3
     * blocks) in the middle and lower at the rim, and particles have
     * varied sizes and drift upward at varied speeds like real smoke.
     */
    private void smokeField(Location center) {
        if (!cfg().getBoolean("appearance.particles", true) || center == null) {
            return;
        }
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        // Coloured dust puffs, centre-dense, rising.
        for (int i = 0; i < 300; i++) {
            double dx = clamp(random.nextGaussian() * 4.6, -11, 11);
            double dz = clamp(random.nextGaussian() * 4.6, -11, 11);
            double r = Math.sqrt(dx * dx + dz * dz);
            double maxY = 0.35 + 2.75 * Math.exp(-(r * r) / 72.0);
            double y = Math.pow(random.nextDouble(), 0.75) * maxY;
            Location point = center.clone().add(dx, y, dz);
            float size = 1.2f + random.nextFloat() * 2.3f;
            Color colour = random.nextBoolean()
                    ? Color.fromRGB(20, 200, 70)
                    : Color.fromRGB(10, 120, 45);
            // count 0 + offset = velocity: slow varied upward drift.
            world.spawnParticle(Particle.DUST, point, 0,
                    (random.nextDouble() - 0.5) * 0.03,
                    0.015 + random.nextDouble() * 0.05,
                    (random.nextDouble() - 0.5) * 0.03,
                    1.0, new Particle.DustOptions(colour, size));
        }
        // Grey-green smoke wisps on top, same irregular falloff.
        for (int i = 0; i < 130; i++) {
            double dx = clamp(random.nextGaussian() * 5.2, -11.5, 11.5);
            double dz = clamp(random.nextGaussian() * 5.2, -11.5, 11.5);
            double r = Math.sqrt(dx * dx + dz * dz);
            double maxY = 0.3 + 2.8 * Math.exp(-(r * r) / 84.0);
            double y = Math.pow(random.nextDouble(), 0.8) * maxY;
            Location point = center.clone().add(dx, y, dz);
            world.spawnParticle(Particle.SMOKE, point, 0,
                    (random.nextDouble() - 0.5) * 0.04,
                    0.02 + random.nextDouble() * 0.07,
                    (random.nextDouble() - 0.5) * 0.04,
                    1.0);
        }
        // A few stray puffs escaping past the rim so the edge looks
        // ragged and alive instead of cut off.
        for (int i = 0; i < 36; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double r = 8.5 + random.nextDouble() * 4.5;
            Location point = center.clone().add(
                    Math.cos(angle) * r,
                    random.nextDouble() * 1.6,
                    Math.sin(angle) * r);
            float size = 1.6f + random.nextFloat() * 2.0f;
            world.spawnParticle(Particle.DUST, point, 0,
                    Math.cos(angle) * 0.02,
                    0.02 + random.nextDouble() * 0.04,
                    Math.sin(angle) * 0.02,
                    1.0, new Particle.DustOptions(Color.fromRGB(15, 160, 55), size));
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    // -------------------------------------------------------------- finishing

    private void completeLog(Watcher watcher, String outcome) {
        if (watcher.logEntry == null) {
            return;
        }
        watcher.logEntry.outcome = outcome;
        watcher.logEntry.seen = !watcher.seenBy.isEmpty()
                || watcher.outcome.startsWith("seen") || watcher.outcome.equals("hit");
        watcher.logEntry.attacked = watcher.attacked;
        doomLog.save();
        watcher.logEntry = null;
    }

    /** Remove Doom and start the target's cooldown. */
    private void finish(Watcher watcher, boolean effects) {
        completeLog(watcher, watcher.outcome);
        if (effects && watcher.entity.isValid()) {
            smokeBurst(watcher.entity.getLocation().add(0, 1, 0), true);
            leaveTrace(watcher.anchor);
        }
        watcher.entity.remove();
        long cooldownMs = cfg().getLong("watcher.cooldown-seconds", 300) * 1000L;
        cooldownUntilMs.put(watcher.targetId, System.currentTimeMillis() + cooldownMs);
    }

    /** Leave a fading green trace where Doom stood. No blocks are changed. */
    private void leaveTrace(Location anchor) {
        long seconds = cfg().getLong("watcher.trace-seconds", 20);
        if (seconds <= 0 || anchor.getWorld() == null) {
            return;
        }
        traces.add(new Trace(anchor.clone().add(0, 0.15, 0),
                System.currentTimeMillis() + seconds * 1000L));
    }

    private void tickTraces(long now) {
        traces.removeIf(trace -> now > trace.expiresAtMs()
                || trace.location().getWorld() == null);
        if (!cfg().getBoolean("appearance.particles", true)) {
            return;
        }
        Particle.DustOptions green = new Particle.DustOptions(Color.fromRGB(20, 200, 70), 1.2f);
        for (Trace trace : traces) {
            trace.location().getWorld().spawnParticle(Particle.DUST,
                    trace.location(), 3, 0.35, 0.08, 0.35, 0.005, green);
        }
    }

    /** Manual despawn for a target (admin command). True if one was active. */
    public boolean despawnFor(Player player) {
        Watcher watcher = watchersByTarget.remove(player.getUniqueId());
        if (watcher == null) {
            return false;
        }
        watcher.outcome = "manual-despawn";
        finish(watcher, true);
        return true;
    }

    public int despawnAll() {
        int count = watchersByTarget.size();
        List<Watcher> all = new ArrayList<>(watchersByTarget.values());
        watchersByTarget.clear();
        all.forEach(w -> {
            w.outcome = "manual-despawn";
            finish(w, true);
        });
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

    private void faceTowards(LivingEntity doom, Location lookAt) {
        Location from = doom.getLocation();
        Vector direction = lookAt.toVector().subtract(from.clone().add(0, 1.62, 0).toVector());
        if (direction.lengthSquared() < 0.0001) {
            return;
        }
        Location facing = from.clone().setDirection(direction);
        doom.setRotation(facing.getYaw(), facing.getPitch());
        doom.setBodyYaw(facing.getYaw());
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
