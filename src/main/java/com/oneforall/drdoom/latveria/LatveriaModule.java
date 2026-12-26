package com.oneforall.drdoom.latveria;

import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import com.oneforall.drdoom.DeathAttribution;
import com.oneforall.drdoom.DrDoomPlugin;
import org.bukkit.command.CommandExecutor;
import org.bukkit.util.Vector;

/**
 * Latveria guard force around the One For All tower.
 * Square guard zone (few chunks each side), green smoke trail border,
 * entry title + Doom line, force deploys in a circle around the
 * intruder: Latverian witches + Dr Doom + Wanda, custom attacks.
 */
public final class LatveriaModule implements Listener, CommandExecutor {
    private final DrDoomPlugin host;
    public LatveriaModule(DrDoomPlugin host) { this.host = host; }
    public DrDoomPlugin host() { return host; }
    public org.bukkit.configuration.file.FileConfiguration getConfig() { return host.getConfig(); }
    public java.util.logging.Logger getLogger() { return host.getLogger(); }
    private java.io.File getDataFolder() { return host.getDataFolder(); }
    private NamespacedKey guardKey;
    private final Set<UUID> inside = new HashSet<>();
    private final Map<UUID, Long> lastTrigger = new HashMap<>();
    private final Map<UUID, Force> forces = new HashMap<>();
    private WandaBoss wanda;
    private DoomEvents events;
    public WandaBoss wanda() { return wanda; }
    /** Boss look (skin profile + dyed armour) Wanda/Doom events ke liye. */
    public void applyBossLook(Mannequin m, String kind) { applyLook(m, kind); }

    private static final class Force {
        final UUID target;
        final List<LivingEntity> guards = new ArrayList<>();
        final Map<UUID, Long> nextAttack = new HashMap<>();
        long expiresAt;
        long enteredAt;
        boolean wandaSent;
        boolean primeWanda;
        boolean doomPrahar;
        boolean healPhase;
        boolean healUsed;
        long nextSmokeDamage;
        LivingEntity doom;
        Location testCentre;
        final List<LivingEntity> healWitches = new ArrayList<>();
        Force(UUID target) { this.target = target; }
    }

    public void enable() {
        guardKey = new NamespacedKey(host, "latveria_guard");
        Bukkit.getPluginManager().registerEvents(this, host);
        removeStaleGuards();
        Bukkit.getScheduler().runTaskTimer(host, this::tick, 20L, 10L);
        wanda = new WandaBoss(this);
        events = new DoomEvents(this);
        Bukkit.getScheduler().runTaskTimer(host, () -> { wanda.tick(); events.tick(); }, 20L, 5L);
        // Movement har tick: chhote steps, atak-atak teleport nai.
        Bukkit.getScheduler().runTaskTimer(host, () -> {
            movementTick();
            if (wanda != null) wanda.movementTick();
            if (events != null) events.movementTick();
        }, 20L, 1L);
        getLogger().info("Latveria module enabled (inside DrDoom). Zone centre "
                + cfgInt("zone.centre-x", 2755) + "," + cfgInt("zone.centre-z", 9740)
                + " half-size " + cfgInt("zone.half-size", 160));
    }

    public void disable() {
        for (Force f : forces.values()) removeGuards(f);
        forces.clear();
        if (wanda != null) wanda.kill(false);
        if (events != null) events.clearAll();
    }

    /** Restart ke baad bache persistent guards saaf karo. */
    private void removeStaleGuards() {
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getPersistentDataContainer().has(guardKey, PersistentDataType.STRING)) {
                    entity.remove();
                }
            }
        }
    }

    @EventHandler public void onChunkLoad(ChunkLoadEvent e) {
        Set<UUID> active = new HashSet<>();
        for (Force f : forces.values()) {
            for (LivingEntity guard : f.guards) active.add(guard.getUniqueId());
        }
        for (Entity entity : e.getChunk().getEntities()) {
            if (entity.getPersistentDataContainer().has(guardKey, PersistentDataType.STRING)
                    && !active.contains(entity.getUniqueId())) {
                entity.remove();
            }
        }
    }

    @EventHandler public void onAnyDamage(EntityDamageEvent e) {
        // Safety net: NPC kabhi suffocation se nai marega; movement
        // SafeMove se clear rakha jata hai, ye dusri deewaar hai.
        if (e.getCause() == EntityDamageEvent.DamageCause.SUFFOCATION
                && (e.getEntity().getPersistentDataContainer().has(guardKey, PersistentDataType.STRING)
                    || (wanda != null && wanda.isBoss(e.getEntity()))
                    || (events != null && events.isEventDoom(e.getEntity())))) {
            e.setCancelled(true);
            return;
        }
        if (wanda != null && wanda.isBoss(e.getEntity())
                && e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            e.setCancelled(true);
            return;
        }
        if (wanda != null && wanda.isBoss(e.getEntity())
                && e instanceof EntityDamageByEntityEvent by) {
            Player attacker = null;
            if (by.getDamager() instanceof Player pl) attacker = pl;
            else if (by.getDamager() instanceof org.bukkit.entity.Projectile proj
                    && proj.getShooter() instanceof Player pl) attacker = pl;
            if (attacker != null) wanda.onDamagedBy(attacker, e.getDamage());
        }
        if (events != null) events.onDragonDamage(e);
    }

    @EventHandler public void onAnyDeath(EntityDeathEvent e) {
        if (wanda != null && wanda.isBoss(e.getEntity())) {
            // Doom ka dialogue, Wanda jaha bhi mare.
            Component doomLine = Component.text("<Dr Doom> ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
                    .append(Component.text("No one kills my witch.", NamedTextColor.GREEN));
            for (Player pl : e.getEntity().getWorld().getPlayers()) {
                if (pl.getLocation().distance(e.getEntity().getLocation()) <= 64) pl.sendMessage(doomLine);
            }
            wanda.onDeath();
            if (events != null) events.onWandaDeath(e);
        }
        if (events != null) events.onEndDoomDeath(e);
    }

    private int cfgInt(String path, int def) { return getConfig().getInt(path, def); }
    private double cfgDbl(String path, double def) { return getConfig().getDouble(path, def); }

    private boolean inZone(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        if (!loc.getWorld().getName().equals(getConfig().getString("zone.world", "world"))) return false;
        int half = cfgInt("zone.half-size", 160);
        return Math.abs(loc.getX() - cfgInt("zone.centre-x", 2755)) <= half
                && Math.abs(loc.getZ() - cfgInt("zone.centre-z", 9740)) <= half;
    }

    // ---------- entry detection ----------
    @EventHandler public void onMove(PlayerMoveEvent e) {
        if (e.getFrom().getBlockX() == e.getTo().getBlockX()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        checkEntry(e.getPlayer());
    }
    @EventHandler public void onJoin(PlayerJoinEvent e) { checkEntry(e.getPlayer()); }
    @EventHandler public void onTeleport(PlayerTeleportEvent e) {
        // Bed/home/door TP: Wanda/guards peeche nai ayenge.
        if (wanda != null && wanda.active() && e.getTo() != null
                && wanda.entity().getWorld() != e.getTo().getWorld()) {
            wanda.forget(e.getPlayer());
        } else if (wanda != null && wanda.active() && e.getTo() != null
                && e.getTo().distance(wanda.entity().getLocation()) > 64) {
            wanda.forget(e.getPlayer());
        }
        Bukkit.getScheduler().runTask(host, () -> checkEntry(e.getPlayer()));
    }
    @EventHandler public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        // Death ke baad bed pr respawn: Wanda waha nai ayegi.
        if (wanda != null && wanda.active()) wanda.forget(e.getPlayer());
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        inside.remove(e.getPlayer().getUniqueId());
        Force f = forces.remove(e.getPlayer().getUniqueId());
        if (f != null) removeGuards(f);
    }

    private void checkEntry(Player player) {
        boolean now = inZone(player.getLocation());
        boolean was = inside.contains(player.getUniqueId());
        if (now && !was) {
            inside.add(player.getUniqueId());
            onEnter(player);
        } else if (!now && was) {
            inside.remove(player.getUniqueId());
            Force f = forces.remove(player.getUniqueId());
            if (f != null) removeGuards(f);
        }
    }

    private void onEnter(Player player) {
        if (player.hasPermission("latveria.bypass")) return;
        long now = System.currentTimeMillis();
        long last = lastTrigger.getOrDefault(player.getUniqueId(), 0L);
        if (now - last < cfgInt("zone.retrigger-seconds", 300) * 1000L) return;
        lastTrigger.put(player.getUniqueId(), now);

        player.showTitle(Title.title(
                Component.text(getConfig().getString("zone.title", "ENTERING LATVERIA"),
                        NamedTextColor.DARK_GREEN, TextDecoration.BOLD),
                Component.text(getConfig().getString("zone.subtitle", "DOOM IS WATCHING"),
                        NamedTextColor.GREEN, TextDecoration.BOLD),
                Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(800))));
        player.sendMessage(Component.text("<Dr Doom> ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
                .append(Component.text(getConfig().getString("zone.doom-line",
                        "You dare enter Latveria uninvited?"), NamedTextColor.GREEN)));
        player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.5f, 0.6f);
        deploy(player);
        getLogger().info(player.getName() + " entered Latveria, guard force deployed.");
    }

    // ---------- force ----------
    private void deploy(Player target) {
        Force old = forces.remove(target.getUniqueId());
        if (old != null) removeGuards(old);
        Force force = new Force(target.getUniqueId());
        force.enteredAt = System.currentTimeMillis();
        force.expiresAt = force.enteredAt
                + cfgInt("force.lifetime-seconds", 300) * 1000L;
        // Pehle sirf Doom + kuch witches. Wanda escalation hai:
        // banda 30 second ke andar green area se nai nikla to Wanda
        // ayegi aur maujooda witches despawn ho jayengi.
        int witches = cfgInt("force.initial-witches", 2);
        int total = witches + 1; // + Doom
        spawnCircle(force, target.getLocation(), total,
                i -> i == 0 ? "doom" : "witch");
        forces.put(target.getUniqueId(), force);
    }

    private void spawnCircle(Force force, Location centre, int total,
                             java.util.function.IntFunction<String> kindFor) {
        double radius = cfgDbl("force.circle-radius", 12);
        for (int i = 0; i < total; i++) {
            double angle = (Math.PI * 2 * i) / total;
            String kind = kindFor.apply(i);
            Location spot = centre.clone().add(
                    Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            // Castle ke paas highest-block/roof par snap mat karo.
            // Witches/Wanda player ke level se upar udti hui ayengi;
            // Doom player ke aas-paas wali floor height par rahega.
            spot.setY(kind.equals("doom")
                    ? groundYNear(spot, centre.getY())
                    : centre.getY() + flyHeight(kind));
            Location safeSpot = SafeMove.liftToClear(spot);
            LivingEntity guard = spawnGuard(safeSpot != null ? safeSpot : spot, kind);
            if (guard != null) {
                force.guards.add(guard);
                if (kind.equals("doom")) force.doom = guard;
            }
        }
    }

    private double flyHeight(String kind) {
        return switch (kind) {
            case "wanda" -> 1.7;
            case "witch" -> 2.1;
            default -> 0.0;
        };
    }

    /**
     * Reference height ke aas-paas wali floor dhundo. Highest block
     * use karne se castle ke paas NPC roof par teleport ho jata tha,
     * isliye player ko lagta tha guards despawn ho gaye.
     */
    private double groundYNear(Location loc, double referenceY) {
        return SafeMove.groundYNear(loc, referenceY);
    }

    /** Escalation: 30s andar raha to Wanda; witches despawn. */
    private void escalationTick(Force f, Player target, long now) {
        // 2 minute se zyada andar raha to Doom ka prahar shuru.
        if (!f.doomPrahar && now - f.enteredAt
                >= cfgInt("force.doom-prahar-seconds", 120) * 1000L
                && inZone(target.getLocation())) {
            f.doomPrahar = true;
            target.showTitle(Title.title(
                    Component.text("DOOM KA PRAHAR", NamedTextColor.DARK_GREEN, TextDecoration.BOLD),
                    Component.text("You were warned.", NamedTextColor.GREEN, TextDecoration.BOLD),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2),
                            Duration.ofMillis(600))));
            target.sendMessage(Component.text("<Dr Doom> ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
                    .append(Component.text("Enough. Doom himself will end this.",
                            NamedTextColor.GREEN)));
            target.playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f, 0.7f);
            if (f.doom != null) host.anim().playOnHost(f.doom, "slam");
            getLogger().info(target.getName() + " 2 minute se andar hai, Doom ka prahar shuru.");
        }
        if (f.wandaSent) return;
        long afterMs = cfgInt("force.wanda-escalation-seconds", 30) * 1000L;
        if (now - f.enteredAt < afterMs || !inZone(target.getLocation())) return;
        f.wandaSent = true;
        // Wanda aayi matlab koi witch nai rahegi, aur ye halki
        // guard-Wanda nai hai: prime Wanda, wahi Nether wala full
        // boss (800 HP, saare moves, bossbar, music).
        despawnWitches(f, target);
        sendPrimeWanda(f, target.getLocation());
        f.expiresAt = Math.max(f.expiresAt, now
                + cfgInt("force.lifetime-seconds", 300) * 1000L);
        target.sendMessage(Component.text("<Wanda> ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("You stayed too long. Now you answer to me.",
                        NamedTextColor.RED)));
        target.playSound(target.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 1f, 0.6f);
        getLogger().info(target.getName()
                + " 30s se andar hai, witches despawn, PRIME Wanda boss deployed.");
    }

    private void despawnWitches(Force f, Player target) {
        List<LivingEntity> witches = new ArrayList<>();
        for (LivingEntity guard : f.guards) {
            String kind = guard.getPersistentDataContainer()
                    .getOrDefault(guardKey, PersistentDataType.STRING, "");
            if (kind.equals("witch")) witches.add(guard);
        }
        for (LivingEntity witch : witches) {
            if (witch.isValid()) {
                witch.getWorld().spawnParticle(Particle.DUST,
                        witch.getLocation().add(0, 1, 0), 70, 0.5, 0.9, 0.5,
                        new Particle.DustOptions(Color.fromRGB(150, 60, 220), 2.2f));
                witch.remove();
            }
            f.guards.remove(witch);
            f.nextAttack.remove(witch.getUniqueId());
        }
        f.healWitches.clear();
        if (f.healPhase) endHealPhase(f, target, false);
    }

    /** Prime Wanda: Nether wala full boss, Latveria escalation me. */
    private void sendPrimeWanda(Force f, Location centre) {
        Location at = centre.clone().add(8, flyHeight("wanda"), 0);
        Location safeAt = SafeMove.liftToClear(at);
        wanda.spawn(safeAt != null ? safeAt : centre.clone().add(0, flyHeight("wanda"), 0));
        f.primeWanda = true;
        getLogger().info("Prime Wanda boss deployed in Latveria, witches=0, HP="
                + getConfig().getDouble("wanda.max-health", 800));
    }

    private LivingEntity spawnGuard(Location spot, String kind) {
        World world = spot.getWorld();
        if (world == null) return null;
        Mannequin guard = (Mannequin) world.spawnEntity(spot, EntityType.MANNEQUIN);
        guard.setAI(false);
        guard.setGravity(false);
        guard.setImmovable(true);
        guard.setSilent(true);
        guard.setCollidable(false);
        guard.setCanPickupItems(false);
        // Chunk unload par guard gayab na ho; stale cleanup enable/chunk-load par hai.
        guard.setPersistent(true);
        guard.setRemoveWhenFarAway(false);
        guard.setDescription(Component.empty());
        guard.getPersistentDataContainer().set(guardKey, PersistentDataType.STRING, kind);
        double hp = kind.equals("doom") ? 100.0 : 40.0;
        var maxHp = guard.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (maxHp != null) maxHp.setBaseValue(hp);
        guard.setHealth(hp);
        String name;
        NamedTextColor color;
        switch (kind) {
            case "doom" -> { name = "Dr Doom"; color = NamedTextColor.GOLD; }
            case "wanda" -> { name = "Wanda"; color = NamedTextColor.RED; }
            default -> { name = "Latverian Witch"; color = NamedTextColor.LIGHT_PURPLE; }
        }
        guard.customName(Component.text(name, color, TextDecoration.BOLD));
        guard.setCustomNameVisible(true);
        applyLook(guard, kind);
        if (kind.equals("doom")) host.anim().attach(guard, "doom");
        // green smoke arrival
        world.spawnParticle(Particle.DUST, spot.clone().add(0, 1, 0), 80, 0.5, 1.0, 0.5,
                new Particle.DustOptions(Color.fromRGB(30, 200, 80), 2.4f));
        world.spawnParticle(Particle.SMOKE, spot.clone().add(0, 1, 0), 30, 0.5, 1.0, 0.5, 0.02);
        return guard;
    }

    private void applyLook(Mannequin guard, String kind) {
        ResolvableProfile profile = profileFor(kind);
        if (profile != null) guard.setProfile(profile);
        EntityEquipment eq = guard.getEquipment();
        if (eq == null) return;
        // Doom/Wanda sirf skin pr rahenge, leather armour nai.
        // Witches (aur Doom ka heal-phase witch disguise) purple leather me.
        if (kind.equals("doom") || kind.equals("wanda")) {
            eq.setHelmet(null);
            eq.setChestplate(null);
            eq.setLeggings(null);
            eq.setBoots(null);
            return;
        }
        Color dye = Color.fromRGB(90, 30, 140);
        eq.setHelmet(dyed(Material.LEATHER_HELMET, dye));
        eq.setChestplate(dyed(Material.LEATHER_CHESTPLATE, dye));
        eq.setLeggings(dyed(Material.LEATHER_LEGGINGS, dye));
        eq.setBoots(dyed(Material.LEATHER_BOOTS, dye));
    }

    private ItemStack dyed(Material mat, Color dye) {
        ItemStack item = new ItemStack(mat);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(dye);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** Skin profile: Doom reuses DrDoom plugin config; witch/Wanda from config URLs. */
    private ResolvableProfile profileFor(String kind) {
        String skinUrl = null;
        String name = switch (kind) {
            case "doom" -> "DrDoom";
            case "wanda" -> "Wanda";
            default -> "LatverianWitch";
        };
        if (kind.equals("doom")) {
            File f = new File(getDataFolder(), "config.yml");
            if (f.exists()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                skinUrl = extractSkinUrl(y.getString("appearance.skin-value", ""));
            }
        } else {
            skinUrl = getConfig().getString("skins." + kind + "-url", "");
            if (skinUrl != null && skinUrl.isBlank()) skinUrl = null;
        }
        if (skinUrl == null) return null;
        UUID uuid = UUID.nameUUIDFromBytes(("OneForAll" + name).getBytes(StandardCharsets.UTF_8));
        String model = getConfig().getString("skins." + kind + "-model", "");
        String metadata = model != null && model.equalsIgnoreCase("slim")
                ? ",\"metadata\":{\"model\":\"slim\"}" : "";
        String json = "{\"timestamp\":" + System.currentTimeMillis()
                + ",\"profileId\":\"" + uuid.toString().replace("-", "") + "\""
                + ",\"profileName\":\"" + name + "\",\"signatureRequired\":false"
                + ",\"textures\":{\"SKIN\":{\"url\":\"" + skinUrl + "\"" + metadata + "}}}";
        String encoded = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        return ResolvableProfile.resolvableProfile().name(name).uuid(uuid)
                .addProperty(new ProfileProperty("textures", encoded, null)).build();
    }

    private String extractSkinUrl(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            String json = new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("\"SKIN\"\\s*:\\s*\\{\\s*\"url\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
            return m.find() ? m.group(1) : null;
        } catch (IllegalArgumentException e) { return null; }
    }

    private void removeGuards(Force f) {
        if (f.primeWanda && wanda != null && wanda.active()) wanda.kill(false);
        f.primeWanda = false;
        for (LivingEntity g : f.guards) if (g.isValid()) g.remove();
        f.guards.clear();
        f.healWitches.clear();
        f.nextAttack.clear();
    }

    // ---------- tick: border trail + guard AI ----------
    private void tick() {
        borderTrail();
        long now = System.currentTimeMillis();
        List<UUID> done = new ArrayList<>();
        for (Force f : forces.values()) {
            Player target = Bukkit.getPlayer(f.target);
            if (target == null) { // console test force: live until expiry
                if (now > f.expiresAt) { removeGuards(f); done.add(f.target); }
                continue;
            }
            if (!target.isOnline() || target.isDead()
                    || !inZone(target.getLocation())) {
                if (f.healPhase) endHealPhase(f, target, true);
                removeGuards(f);
                done.add(f.target);
                continue;
            }
            // Zone/castle ke andar rehte hue force expire nai hogi.
            // Pehle 90s lifetime ki wajah se guards beech fight me
            // despawn ho sakte the.
            f.expiresAt = Math.max(f.expiresAt, now + 30000L);
            f.guards.removeIf(g -> !g.isValid() || g.isDead());
            escalationTick(f, target, now);
            healPhaseTick(f, target);
            for (LivingEntity guard : new ArrayList<>(f.guards)) {
                aura(guard);
                long next = f.nextAttack.getOrDefault(guard.getUniqueId(), 0L);
                if (now >= next && guard.getWorld() == target.getWorld()
                        && guard.getLocation().distance(target.getLocation()) <= 28) {
                    String kind = guard.getPersistentDataContainer()
                            .getOrDefault(guardKey, PersistentDataType.STRING, "witch");
                    attack(guard, target);
                    // Wanda ko melee window do; witches ka cadence unchanged.
                    long cooldown = kind.equals("wanda")
                            ? 3800 + (long) (Math.random() * 1400)
                            : 2600 + (long) (Math.random() * 1600);
                    f.nextAttack.put(guard.getUniqueId(), now + cooldown);
                }
            }
        }
        done.forEach(forces::remove);
    }

    private void attack(LivingEntity guard, Player target) {
        String kind = guard.getPersistentDataContainer()
                .getOrDefault(guardKey, PersistentDataType.STRING, "witch");
        switch (kind) {
            case "doom" -> {
                Force f = forces.get(target.getUniqueId());
                if (f != null && f.healPhase) return;
                if (f == null || !f.doomPrahar) return; // prahar 2 minute baad
                // Castle mode: Doom ka sirf EK attack, heavy wala.
                Attacks.doomCastleStrike(guard, target,
                        cfgDbl("force.doom-castle-hit-hearts", 17.0));
            }
            case "wanda" -> Attacks.wandaChaos(guard, target, cfgDbl("force.wanda-hit-hearts", 3.0));
            default -> Attacks.witchBolt(guard, target, cfgDbl("force.witch-hit-hearts", 0.5));
        }
    }

    /**
     * Heal phase: Doom low HP -> witches aage, Doom halka peeche,
     * 20 block radius green smoke, Doom witch disguise me heal hota
     * rahega jab tak summon ki hui witches mari nai jati.
     * Player fail (die/leave) ho jaye to Doom full HP wapas.
     */
    private void healPhaseTick(Force f, Player target) {
        // Prime Wanda active hai to Doom heal-witches summon nai
        // karega: Wanda ke sath koi witch nai honi chahiye.
        if (f.primeWanda && wanda != null && wanda.active()) return;
        LivingEntity doom = f.doom;
        if (doom == null || !doom.isValid() || doom.isDead()) return;
        if (!f.healPhase && !f.healUsed && doom.getHealth() <= 30.0) {
            startHealPhase(f, target);
        }
        if (!f.healPhase) return;
        f.healWitches.removeIf(g -> !g.isValid() || g.isDead());
        smokeFill(doom.getLocation(), 20);
        // Green smoke halka damage: half heart per 1.5s andar rehne pr
        long nowMs = System.currentTimeMillis();
        if (nowMs >= f.nextSmokeDamage
                && target.getLocation().distance(doom.getLocation()) <= 20) {
            DeathAttribution.record(target, "Dr Doom", NamedTextColor.GOLD);
            target.damage(cfgDbl("force.smoke-damage-hearts", 0.5) * 2.0, doom);
            f.nextSmokeDamage = nowMs + 1500;
        }
        if (f.healWitches.isEmpty()) {
            endHealPhase(f, target, false);
        } else {
            doom.setHealth(Math.min(100.0, doom.getHealth() + 0.5));
        }
    }

    private void startHealPhase(Force f, Player target) {
        LivingEntity doom = f.doom;
        f.healPhase = true;
        f.healUsed = true;
        // Doom halka sa peeche
        Vector back = doom.getLocation().toVector()
                .subtract(target.getLocation().toVector()).setY(0);
        if (back.lengthSquared() > 0.01) {
            Location retreat = doom.getLocation().clone()
                    .add(back.normalize().multiply(8));
            retreat.setY(groundYNear(retreat, target.getLocation().getY()));
            doom.teleport(SafeMove.resolve(doom.getLocation(), retreat));
        }
        // Witches aage flying circle me summon
        Location centre = target.getLocation();
        for (int i = 0; i < 5; i++) {
            double angle = (Math.PI * 2 * i) / 5;
            Location spot = centre.clone().add(
                    Math.cos(angle) * 7, flyHeight("witch"), Math.sin(angle) * 7);
            Location safeSpot = SafeMove.liftToClear(spot);
            LivingEntity witch = spawnGuard(safeSpot != null ? safeSpot : spot, "witch");
            if (witch != null) {
                f.guards.add(witch);
                f.healWitches.add(witch);
            }
        }
        // Disguise me animated Doom model hata do, warna pehchan ho jayegi.
        host.anim().detach(doom);
        doom.setInvisible(false);
        // Disguise: Doom witch jesa dikhega
        if (doom instanceof Mannequin m) {
            ResolvableProfile witchProfile = profileFor("witch");
            if (witchProfile != null) m.setProfile(witchProfile);
            applyLook(m, "witch");
        }
        doom.customName(Component.text("Latverian Witch",
                NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        doom.setInvulnerable(true);
        smokeFill(doom.getLocation(), 20);
        target.sendMessage(Component.text("<Dr Doom> ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
                .append(Component.text("My witches shall shield me. Find me among them, if you can.",
                        NamedTextColor.GREEN)));
        getLogger().info("Heal phase started for " + target.getName());
    }

    private void endHealPhase(Force f, Player target, boolean playerFailed) {
        LivingEntity doom = f.doom;
        f.healPhase = false;
        if (doom == null || !doom.isValid()) return;
        if (playerFailed) doom.setHealth(100.0);
        doom.setInvulnerable(false);
        if (doom instanceof Mannequin m) {
            ResolvableProfile doomProfile = profileFor("doom");
            if (doomProfile != null) m.setProfile(doomProfile);
            applyLook(m, "doom");
        }
        doom.customName(Component.text("Dr Doom", NamedTextColor.GOLD, TextDecoration.BOLD));
        host.anim().attach(doom, "doom");
        if (target != null && target.isOnline()) {
            target.sendMessage(Component.text("<Dr Doom> ", NamedTextColor.DARK_GREEN, TextDecoration.BOLD)
                    .append(Component.text(playerFailed
                            ? "Doom endures. Latveria remains mine."
                            : "You found me. It changes nothing.",
                            NamedTextColor.GREEN)));
        }
        getLogger().info("Heal phase ended, playerFailed=" + playerFailed
                + " doomHP=" + doom.getHealth());
    }

    /** 20 block radius me pura green smoke bhar do. */
    private void smokeFill(Location centre, int radius) {
        World world = centre.getWorld();
        if (world == null) return;
        for (int i = 0; i < 260; i++) {
            double angle = Math.random() * Math.PI * 2;
            double r = Math.sqrt(Math.random()) * radius;
            Location at = centre.clone().add(Math.cos(angle) * r,
                    Math.random() * 4.0, Math.sin(angle) * r);
            world.spawnParticle(Particle.DUST, at, 2, 0.6, 0.8, 0.6,
                    new Particle.DustOptions(Color.fromRGB(30, 210, 85), 2.6f));
            if (i % 3 == 0) world.spawnParticle(Particle.SMOKE, at, 1, 0.5, 0.7, 0.5, 0.01);
        }
    }

    /**
     * Har-tick smooth movement. Witches/Wanda udti hain, Doom ground
     * par rehta hai. Pehle movement har 10 tick par 0.55 block ka
     * teleport-step tha aur groundSpot castle roof par snap karta tha;
     * dono ki wajah se NPC atak-atak/gayab lagte the.
     */
    private void movementTick() {
        long now = System.currentTimeMillis();
        for (Force f : forces.values()) {
            Player target = Bukkit.getPlayer(f.target);
            Location anchor = target != null && target.isOnline() && !target.isDead()
                    ? target.getLocation() : f.testCentre;
            if (anchor == null || anchor.getWorld() == null) continue;
            List<LivingEntity> guards = new ArrayList<>(f.guards);
            for (int i = 0; i < guards.size(); i++) {
                LivingEntity guard = guards.get(i);
                if (!guard.isValid() || guard.isDead()) continue;
                if (guard.getWorld() != anchor.getWorld()
                        || guard.getLocation().distance(anchor) > 64) {
                    // Player bed/door TP ho gaya: guard peeche nai
                    // jayega, force tick use saaf kar dega.
                    continue;
                }
                moveGuardSmooth(guard, anchor, i, guards.size(), now);
            }
        }
    }

    private Location desiredGuardSpot(LivingEntity guard, Location anchor,
                                      int index, int total, long now) {
        String kind = guard.getPersistentDataContainer()
                .getOrDefault(guardKey, PersistentDataType.STRING, "witch");
        double radius = switch (kind) {
            case "doom" -> 10.0;
            case "wanda" -> 8.5;
            default -> 7.5;
        };
        double phase = (guard.getUniqueId().hashCode() & 1023) / 1023.0 * Math.PI * 2;
        double angle = (Math.PI * 2 * index / Math.max(1, total))
                + phase * 0.15 + now / 14000.0;
        Location desired = anchor.clone().add(
                Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
        if (kind.equals("doom")) {
            desired.setY(groundYNear(desired, anchor.getY()));
        } else {
            double bob = Math.sin(now / 430.0 + phase) * 0.24;
            desired.setY(anchor.getY() + flyHeight(kind) + bob);
        }
        faceLocation(desired, anchor.clone().add(0, 1.2, 0));
        return desired;
    }

    private void moveGuardSmooth(LivingEntity guard, Location anchor,
                                 int index, int total, long now) {
        String kind = guard.getPersistentDataContainer()
                .getOrDefault(guardKey, PersistentDataType.STRING, "witch");
        Location current = guard.getLocation();
        Location desired = desiredGuardSpot(guard, anchor, index, total, now);
        double anchorDistance = current.distance(anchor);
        if (anchorDistance > 42) {
            // Player castle ki taraf tez gaya ho to guard peeche chunk
            // me atka/despawn nai hoga; smoke ke sath catch-up karega.
            guard.getWorld().spawnParticle(Particle.DUST,
                    current.clone().add(0, 1, 0), 45, 0.45, 0.8, 0.45,
                    new Particle.DustOptions(Color.fromRGB(30, 210, 85), 2.0f));
            guard.teleport(SafeMove.resolve(current, desired));
            return;
        }
        Vector delta = desired.toVector().subtract(current.toVector());
        double length = delta.length();
        Location next = current.clone();
        if (length > 0.03) {
            double maxStep = switch (kind) {
                case "doom" -> 0.18;
                case "wanda" -> 0.22;
                default -> 0.24;
            };
            if (anchorDistance > 24) maxStep *= 1.8;
            next.add(delta.normalize().multiply(Math.min(maxStep, length)));
        }
        faceLocation(next, anchor.clone().add(0, 1.2, 0));
        guard.teleport(SafeMove.resolve(current, next));
    }

    private void faceLocation(Location from, Location to) {
        Vector dir = to.toVector().subtract(from.toVector());
        from.setYaw((float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ())));
        double horizontal = Math.max(0.1, Math.hypot(dir.getX(), dir.getZ()));
        from.setPitch((float) -Math.toDegrees(Math.atan2(dir.getY(), horizontal)));
    }

    private void aura(LivingEntity guard) {
        String kind = guard.getPersistentDataContainer()
                .getOrDefault(guardKey, PersistentDataType.STRING, "witch");
        Color c = switch (kind) {
            case "doom" -> Color.fromRGB(30, 220, 90);
            case "wanda" -> Color.fromRGB(230, 30, 40);
            default -> Color.fromRGB(150, 60, 220);
        };
        guard.getWorld().spawnParticle(Particle.DUST,
                guard.getLocation().add(0, 1.2, 0), 4, 0.35, 0.6, 0.35,
                new Particle.DustOptions(c, 1.5f));
    }

    /** Green smoke trail along the square border, near players only. */
    private void borderTrail() {
        World world = Bukkit.getWorld(getConfig().getString("zone.world", "world"));
        if (world == null) return;
        int cx = cfgInt("zone.centre-x", 2755), cz = cfgInt("zone.centre-z", 9740);
        int half = cfgInt("zone.half-size", 160);
        for (Player p : world.getPlayers()) {
            Location pl = p.getLocation();
            if (Math.abs(pl.getX() - cx) > half + 48 || Math.abs(pl.getZ() - cz) > half + 48) continue;
            for (int d = -half; d <= half; d += 4) {
                borderPoint(world, cx + d, cz - half, pl);
                borderPoint(world, cx + d, cz + half, pl);
                borderPoint(world, cx - half, cz + d, pl);
                borderPoint(world, cx + half, cz + d, pl);
            }
        }
    }

    private void borderPoint(World world, int x, int z, Location near) {
        if (Math.abs(x - near.getX()) > 40 || Math.abs(z - near.getZ()) > 40) return;
        double y = near.getY() + 0.4 + Math.random() * 1.6;
        Location at = new Location(world, x + 0.5, y, z + 0.5);
        world.spawnParticle(Particle.DUST, at, 2, 0.3, 0.5, 0.3,
                new Particle.DustOptions(Color.fromRGB(30, 210, 85), 2.0f));
        if (Math.random() < 0.35) {
            world.spawnParticle(Particle.SMOKE, at, 1, 0.2, 0.4, 0.2, 0.01);
        }
    }

    @EventHandler
    public void onGuardHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity guard)) return;
        String kind = guard.getPersistentDataContainer().get(guardKey, PersistentDataType.STRING);
        if (kind == null || !(e.getDamager() instanceof Player p)) return;
        if (kind.equals("wanda")) {
            // Har sword hit par instant counter-blast hoga to player
            // Wanda ke paas ruk hi nai payega. Counter bhi cooldown par.
            Force f = forces.get(p.getUniqueId());
            long now = System.currentTimeMillis();
            if (f != null && now < f.nextAttack.getOrDefault(guard.getUniqueId(), 0L)) return;
            attack(guard, p);
            if (f != null) f.nextAttack.put(guard.getUniqueId(), now + 4200L);
            return;
        }
        // Witches/Doom ka purana counter behaviour unchanged.
        attack(guard, p);
    }

    // ---------- command ----------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("wanda")) return wandaCommand(sender, args);
        if (command.getName().equalsIgnoreCase("doomevent")) return eventCommand(sender, args);
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        switch (sub) {
            case "status" -> {
                int guards = forces.values().stream().mapToInt(f -> f.guards.size()).sum();
                long witches = forces.values().stream().flatMap(f -> f.guards.stream())
                        .filter(g -> "witch".equals(g.getPersistentDataContainer()
                                .get(guardKey, PersistentDataType.STRING))).count();
                long wandas = forces.values().stream().flatMap(f -> f.guards.stream())
                        .filter(g -> "wanda".equals(g.getPersistentDataContainer()
                                .get(guardKey, PersistentDataType.STRING))).count()
                        + (wanda != null && wanda.active() ? 1 : 0);
                sender.sendMessage("Latveria (DrDoom): zone centre " + cfgInt("zone.centre-x", 2755)
                        + "," + cfgInt("zone.centre-z", 9740) + " half " + cfgInt("zone.half-size", 160)
                        + " | forces " + forces.size() + " | guards alive " + guards
                        + " | witches " + witches + " | wanda " + wandas
                        + " | primeWanda " + (wanda != null && wanda.active()
                                ? "active HP=" + Math.round(wanda.entity().getHealth()) : "inactive")
                        + " | inside " + inside.size()
                        + " | doomPraharSeconds " + cfgInt("force.doom-prahar-seconds", 120));
            }
            case "deploy" -> {
                if (sender instanceof Player p) { deploy(p); sender.sendMessage("Force deployed."); }
                else sender.sendMessage("Player only. Use /latveria test from console.");
            }
            case "clear" -> {
                forces.values().forEach(this::removeGuards);
                forces.clear();
                sender.sendMessage("All guard forces cleared.");
            }
            case "test" -> {
                // Console test: deploy force at tower entrance, count, report.
                World world = Bukkit.getWorld(getConfig().getString("zone.world", "world"));
                if (world == null) { sender.sendMessage("World not found."); return true; }
                Location centre = new Location(world,
                        cfgInt("zone.centre-x", 2755), 96, cfgInt("zone.centre-z", 9740) + 45);
                Force f = new Force(UUID.randomUUID());
                f.enteredAt = System.currentTimeMillis();
                f.expiresAt = System.currentTimeMillis() + 30000;
                f.testCentre = centre.clone();
                int total = cfgInt("force.initial-witches", 2) + 1;
                for (int i = 0; i < total; i++) {
                    double angle = (Math.PI * 2 * i) / total;
                    String kind = i == 0 ? "doom" : "witch";
                    Location spot = centre.clone().add(
                            Math.cos(angle) * cfgDbl("force.circle-radius", 12), 0,
                            Math.sin(angle) * cfgDbl("force.circle-radius", 12));
                    spot.setY(kind.equals("doom")
                            ? groundYNear(spot, centre.getY())
                            : centre.getY() + flyHeight(kind));
                    LivingEntity g = spawnGuard(spot, kind);
                    if (g != null) {
                        f.guards.add(g);
                        if (kind.equals("doom")) f.doom = g;
                    }
                }
                forces.put(f.target, f);
                sender.sendMessage("TEST force deployed at " + centre.getBlockX() + ","
                        + centre.getBlockY() + "," + centre.getBlockZ()
                        + " guards=" + f.guards.size() + " (auto-clear 30s)");
                getLogger().info("TEST force deployed guards=" + f.guards.size());
            }
            case "primetest" -> {
                // Console verify: Doom+witches, fir 3s baad witches
                // despawn + prime Wanda boss. Status me witches 0 dikhna chahiye.
                World world = Bukkit.getWorld(getConfig().getString("zone.world", "world"));
                if (world == null) { sender.sendMessage("World not found."); return true; }
                Location centre = new Location(world,
                        cfgInt("zone.centre-x", 2755), 96, cfgInt("zone.centre-z", 9740) + 45);
                Force f = new Force(UUID.randomUUID());
                f.enteredAt = System.currentTimeMillis();
                f.expiresAt = System.currentTimeMillis() + 120000;
                f.testCentre = centre.clone();
                spawnCircle(f, centre, cfgInt("force.initial-witches", 2) + 1,
                        i -> i == 0 ? "doom" : "witch");
                forces.put(f.target, f);
                sender.sendMessage("PRIMETEST force deployed guards=" + f.guards.size()
                        + ", prime Wanda in 3s (witches despawn honge)");
                Bukkit.getScheduler().runTaskLater(host, () -> {
                    f.wandaSent = true;
                    despawnWitches(f, null);
                    sendPrimeWanda(f, centre);
                    getLogger().info("PRIMETEST escalation done: guards=" + f.guards.size()
                            + " primeWandaActive=" + wanda.active());
                }, 60L);
            }
            case "healtest" -> {
                for (Force f : forces.values()) {
                    if (f.doom != null && f.doom.isValid()) {
                        f.doom.setHealth(25.0);
                        sender.sendMessage("Doom HP set 25, heal phase next tick (needs player target).");
                    }
                }
            }
            default -> sender.sendMessage("Usage: /latveria <status|deploy|clear|test|primetest|healtest>");
        }
        return true;
    }

    private boolean wandaCommand(CommandSender sender, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        switch (sub) {
            case "spawn" -> {
                if (sender instanceof Player p) {
                    wanda.spawn(p.getLocation().clone().add(6, flyHeight("wanda"), 0));
                    sender.sendMessage("Wanda boss spawned. HP "
                            + getConfig().getDouble("wanda.max-health", 800));
                } else {
                    World world = Bukkit.getWorld(getConfig().getString("zone.world", "world"));
                    if (world == null) { sender.sendMessage("World not found."); return true; }
                    Location at = new Location(world,
                            cfgInt("zone.centre-x", 2755), 96 + flyHeight("wanda"),
                            cfgInt("zone.centre-z", 9740) + 45);
                    wanda.spawn(at);
                    sender.sendMessage("TEST Wanda spawned at " + at.getBlockX() + ","
                            + at.getBlockY() + "," + at.getBlockZ());
                }
            }
            case "kill" -> { wanda.kill(true); sender.sendMessage("Wanda despawned, cleanup done."); }
            case "status" -> sender.sendMessage("Wanda active=" + wanda.active()
                    + (wanda.active() ? " HP=" + Math.round(wanda.entity().getHealth()) : "")
                    + " arrowDodgesLastMinute=" + wanda.antiBowUsedLastMinute() + "/2");
            default -> sender.sendMessage("Usage: /wanda <spawn|kill|status>");
        }
        return true;
    }

    private boolean eventCommand(CommandSender sender, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "status";
        switch (sub) {
            case "endtest" -> {
                if (sender instanceof Player p) events.testEndFight(p);
                else sender.sendMessage("Player only.");
            }
            case "nethertest" -> {
                if (sender instanceof Player p) {
                    events.runReviveScene(p.getLocation().clone().add(4, 0, 0));
                    sender.sendMessage("TEST Nether revive scene chala.");
                } else sender.sendMessage("Player only.");
            }
            case "clear" -> { events.clearAll(); sender.sendMessage("Events cleared, portal restored."); }
            default -> sender.sendMessage("Usage: /doomevent <endtest|nethertest|clear>");
        }
        return true;
    }
}
