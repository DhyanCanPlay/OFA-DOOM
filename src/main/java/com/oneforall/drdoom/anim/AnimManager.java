package com.oneforall.drdoom.anim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.oneforall.drdoom.DrDoomPlugin;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Apna resource-pack animation system, DrDoom plugin ke andar hi.
 *
 * Model: Blockbench-style bone hierarchy (models/*.bbmodel in repo),
 * har bone ek ItemDisplay hai jiska item model resource pack se aata hai
 * (assets/drdoom/items/<kind>.json, bone custom_model_data string se
 * select hota hai). Animation: keyframe tracks (rotation degrees +
 * position blocks), smoothstep interpolation, crossfade between clips.
 *
 * Pack jar ke andar embedded hai; enable pr
 * plugins/DrDoom/drdoom-resourcepack.zip me generate hota hai.
 * animations.pack-url set ho to /doomanim pack se player ko bheja ja
 * sakta hai. Bina pack ke bone items paper jaise dikhenge, isliye
 * boss pr auto-attach sirf animations.enabled=true pr hota hai.
 */
public final class AnimManager implements CommandExecutor, TabCompleter, Listener {

    private static final UUID PACK_UUID = UUID.nameUUIDFromBytes(
            "drdoom-resourcepack".getBytes(StandardCharsets.UTF_8));
    private static final String DEFAULT_PACK_URL =
            "https://raw.githubusercontent.com/DhyanCanPlay/OFA-DOOM/wanda-animations/drdoom-resourcepack.zip";
    private static final String DEFAULT_PACK_SHA1 =
            "0bf8c9322b1c9feeb9225e0461f4014aa32e0ee9";

    private final DrDoomPlugin plugin;
    private final NamespacedKey boneKey;
    private final WandaVfx wandaVfx;
    private final Map<String, ModelDef> models = new LinkedHashMap<>();
    private final List<Instance> instances = new ArrayList<>();
    private final Map<UUID, Instance> byHost = new HashMap<>();
    private final List<WandaRig> wandaRigs = new ArrayList<>();
    private final Map<UUID, WandaRig> wandaByHost = new HashMap<>();
    private final List<DyingWanda> dyingWandas = new ArrayList<>();
    private BukkitTask tickTask;
    private BukkitTask demoTask;
    private int demoStep;
    private File packFile;
    private String packSha1 = "";

    private static final class DyingWanda {
        final WandaRig rig;
        int ticksLeft;
        DyingWanda(WandaRig rig, int ticksLeft) { this.rig = rig; this.ticksLeft = ticksLeft; }
    }

    private record BoneDef(String name, String parent, float[] pivot) {}
    private record Key(double time, float[] rot, float[] pos) {}
    private record Clip(String name, double length, boolean loop,
                        Map<String, List<Key>> tracks) {}
    private record ModelDef(String kind, List<BoneDef> bones,
                            Map<String, Clip> clips, Map<String, String> aliases) {}

    /** Ek animated model jo world me khada hai (demo ya host se attached). */
    public static final class Instance {
        final String kind;
        final Map<String, ItemDisplay> bones = new LinkedHashMap<>();
        Entity host;
        Location base;
        float yaw;
        float scale;
        String clip = "idle";
        String prevClip;
        long clipStartTick;
        long blendStartTick = -100;
        boolean oneShot;
        boolean demo;
        Vector3f lastHeadOffset = new Vector3f();
        Location lastHostLoc;

        Instance(String kind) { this.kind = kind; }
        public String kind() { return kind; }
        public String clip() { return clip; }
        public int boneCount() {
            int n = 0;
            for (ItemDisplay d : bones.values()) if (d.isValid()) n++;
            return n;
        }
    }

    public AnimManager(DrDoomPlugin plugin) {
        this.plugin = plugin;
        this.boneKey = new NamespacedKey(plugin, "anim_bone");
        this.wandaVfx = new WandaVfx(this.boneKey);
    }

    public WandaVfx wandaVfx() { return wandaVfx; }

    public WandaRig wandaRig(Entity host) {
        return host == null ? null : wandaByHost.get(host.getUniqueId());
    }

    // ------------------------------------------------------------ lifecycle
    public void enable() {
        loadModel("doom");
        loadModel("wanda");
        removeLeftovers();
        generatePack();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        if (autoAttachEnabled() && plugin.getConfig().getBoolean("animations.pack-auto-send", true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) sendPackTo(p);
            }, 20L);
        }
        plugin.getLogger().info("Anim system ready: models=" + models.keySet()
                + " pack=" + (packFile == null ? "FAILED" : packFile.getName())
                + " sha1=" + effectivePackSha1()
                + " auto-attach=" + plugin.getConfig().getBoolean("animations.enabled", false)
                + " auto-send=" + plugin.getConfig().getBoolean("animations.pack-auto-send", true));
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (!autoAttachEnabled()) return;
        if (!plugin.getConfig().getBoolean("animations.pack-auto-send", true)) return;
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) sendPackTo(p);
        }, 10L);
    }

    public void disable() {
        if (tickTask != null) tickTask.cancel();
        if (demoTask != null) demoTask.cancel();
        for (Instance in : new ArrayList<>(instances)) remove(in, false);
        instances.clear();
        byHost.clear();
        for (WandaRig rig : new ArrayList<>(wandaRigs)) removeWanda(rig, false);
        wandaRigs.clear();
        wandaByHost.clear();
        for (DyingWanda dw : dyingWandas) dw.rig.remove();
        dyingWandas.clear();
        wandaVfx.clearAll();
    }

    private void loadModel(String kind) {
        try (InputStream in = plugin.getResource("animations/" + kind + ".json")) {
            if (in == null) {
                plugin.getLogger().warning("animations/" + kind + ".json jar me nai hai");
                return;
            }
            JsonObject root = JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            List<BoneDef> bones = new ArrayList<>();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("bones").entrySet()) {
                JsonObject b = e.getValue().getAsJsonObject();
                String parent = b.get("parent").isJsonNull() ? null : b.get("parent").getAsString();
                bones.add(new BoneDef(e.getKey(), parent, vec(b.getAsJsonArray("pivot"))));
            }
            Map<String, Clip> clips = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("animations").entrySet()) {
                JsonObject a = e.getValue().getAsJsonObject();
                Map<String, List<Key>> tracks = new HashMap<>();
                for (Map.Entry<String, JsonElement> t : a.getAsJsonObject("tracks").entrySet()) {
                    List<Key> keys = new ArrayList<>();
                    for (JsonElement k : t.getValue().getAsJsonArray()) {
                        JsonArray ka = k.getAsJsonArray();
                        keys.add(new Key(ka.get(0).getAsDouble(),
                                vec(ka.get(1).getAsJsonArray()), vec(ka.get(2).getAsJsonArray())));
                    }
                    keys.sort(Comparator.comparingDouble(Key::time));
                    tracks.put(t.getKey(), keys);
                }
                clips.put(e.getKey(), new Clip(e.getKey(), a.get("length").getAsDouble(),
                        a.get("loop").getAsBoolean(), tracks));
            }
            Map<String, String> aliases = new HashMap<>();
            if (root.has("aliases")) {
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("aliases").entrySet()) {
                    aliases.put(e.getKey(), e.getValue().getAsString());
                }
            }
            models.put(kind, new ModelDef(kind, bones, clips, aliases));
        } catch (Exception ex) {
            plugin.getLogger().warning("Anim model " + kind + " load fail: " + ex.getMessage());
        }
    }

    private static float[] vec(JsonArray a) {
        return new float[]{a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()};
    }

    /** Jar ke resourcepack/ folder se zip generate karo data folder me. */
    private void generatePack() {
        try {
            File jar = new File(getClass().getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            packFile = new File(plugin.getDataFolder(), "drdoom-resourcepack.zip");
            plugin.getDataFolder().mkdirs();
            int count = 0;
            try (JarFile jf = new JarFile(jar);
                 ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(packFile))) {
                List<JarEntry> sorted = new ArrayList<>();
                var entries = jf.entries();
                while (entries.hasMoreElements()) {
                    JarEntry e = entries.nextElement();
                    if (e.getName().startsWith("resourcepack/") && !e.isDirectory()) sorted.add(e);
                }
                sorted.sort(Comparator.comparing(JarEntry::getName));
                for (JarEntry e : sorted) {
                    ZipEntry entry = new ZipEntry(e.getName().substring("resourcepack/".length()));
                    entry.setTime(1766707200000L); // fixed: sha1 har restart pr same
                    zip.putNextEntry(entry);
                    try (InputStream in = jf.getInputStream(e)) { in.transferTo(zip); }
                    zip.closeEntry();
                    count++;
                }
            }
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            packSha1 = HexFormat.of().formatHex(md.digest(java.nio.file.Files.readAllBytes(packFile.toPath())));
            plugin.getLogger().info("Resource pack generated: " + packFile.getPath()
                    + " (" + count + " files, " + packFile.length() + " bytes)");
        } catch (Exception ex) {
            packFile = null;
            plugin.getLogger().warning("Resource pack generate fail: " + ex.getMessage());
        }
    }

    private String effectivePackUrl() {
        String cfg = plugin.getConfig().getString("animations.pack-url", "");
        if (cfg != null && !cfg.isBlank()) return cfg.trim();
        return DEFAULT_PACK_URL;
    }

    private String effectivePackSha1() {
        String cfg = plugin.getConfig().getString("animations.pack-sha1", "");
        if (cfg != null && cfg.trim().length() == 40) return cfg.trim().toLowerCase(Locale.ROOT);
        String url = effectivePackUrl();
        if (url.equals(DEFAULT_PACK_URL)) return DEFAULT_PACK_SHA1;
        return packSha1;
    }

    private void removeLeftovers() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e.getPersistentDataContainer().has(boneKey, PersistentDataType.STRING)) e.remove();
            }
        }
    }

    // ------------------------------------------------------------ public API
    public boolean autoAttachEnabled() {
        return plugin.getConfig().getBoolean("animations.enabled", false);
    }

    /** Demo/standalone model spawn karo. */
    public Instance spawn(String kind, Location at, float yaw) {
        if ("wanda".equalsIgnoreCase(kind)) {
            WandaRig rig = spawnWanda(at, yaw);
            if (rig == null) return null;
            Instance stub = new Instance("wanda");
            stub.base = at.clone();
            stub.yaw = yaw;
            return stub;
        }
        ModelDef def = models.get(kind);
        if (def == null || at.getWorld() == null) return null;
        at.getChunk().load();
        Instance in = new Instance(kind);
        in.base = at.clone();
        in.yaw = yaw;
        in.scale = (float) plugin.getConfig().getDouble("animations.scale." + kind, 1.0);
        buildBones(in, def, at);
        instances.add(in);
        play(in, "spawn");
        return in;
    }

    /** Spawn standalone Wanda procedural Fabric rig (slim skin + 3D tiara + spring cloak + arm magic). */
    public WandaRig spawnWanda(Location at, float yaw) {
        if (at == null || at.getWorld() == null) return null;
        float sc = (float) plugin.getConfig().getDouble("animations.scale.wanda", 1.0);
        boolean glow = plugin.getConfig().getBoolean("animations.glow", false);
        WandaRig rig = new WandaRig(boneKey, at, yaw, sc, glow);
        wandaRigs.add(rig);
        return rig;
    }

    /** Boss entity pr animated model chipkao (config enabled ho tabhi). */
    public Instance attach(Entity host, String kind) {
        if (!autoAttachEnabled() || host == null) return null;
        return attachInternal(host, kind);
    }

    /** Player pr disguise model chipkao (command se, config gate nai). */
    public Instance attachPlayer(Player player, String kind) {
        if (player == null) return null;
        Instance in = attachInternal(player, kind);
        if (in != null) {
            // Asli player body + armour dusro ko nai dikhega, sirf model.
            player.setVisibleByDefault(false);
            player.setInvisible(true);
        }
        return in;
    }

    private Instance attachInternal(Entity host, String kind) {
        detach(host);
        if ("wanda".equalsIgnoreCase(kind)) {
            WandaRig rig = spawnWanda(host.getLocation(), host.getLocation().getYaw());
            if (rig == null) return null;
            rig.setHost(host);
            wandaByHost.put(host.getUniqueId(), rig);
            if (plugin.getConfig().getBoolean("animations.hide-host", true)) {
                host.setInvisible(true);
            }
            Instance stub = new Instance("wanda");
            stub.host = host;
            stub.base = host.getLocation();
            return stub;
        }
        Instance in = spawn(kind, host.getLocation(), host.getLocation().getYaw());
        if (in == null) return null;
        in.host = host;
        in.lastHostLoc = host.getLocation();
        byHost.put(host.getUniqueId(), in);
        if (plugin.getConfig().getBoolean("animations.hide-host", true)) {
            host.setInvisible(true);
        }
        return in;
    }

    public void detach(Entity host) {
        if (host == null) return;
        WandaRig wr = wandaByHost.remove(host.getUniqueId());
        if (wr != null) {
            removeWanda(wr, true);
            if (host.isValid()) host.setInvisible(false);
            if (host instanceof Player p) p.setVisibleByDefault(true);
        }
        Instance in = byHost.remove(host.getUniqueId());
        if (in != null) {
            remove(in, true);
            if (host.isValid()) host.setInvisible(false);
            if (host instanceof Player p) p.setVisibleByDefault(true);
        }
    }

    /** Hand Wanda's rig over to a 32-tick dramatic death collapse + mist dissolve after boss death. */
    public void playWandaDeath(Entity host) {
        if (host == null) return;
        WandaRig rig = wandaByHost.remove(host.getUniqueId());
        if (rig == null) return;
        wandaRigs.remove(rig);
        rig.setHost(null);
        rig.setHidden(false);
        rig.triggerDeath(32);
        wandaVfx.spawnMistBurst(rig.base().clone().add(0, 0.4, 0), 8, 2.0f);
        wandaVfx.spawnShockwave(rig.base().clone().add(0, 0.2, 0), 6.0f, 18);
        dyingWandas.add(new DyingWanda(rig, 32));
    }

    public boolean hasDisguise(Player player) {
        return player != null
                && (byHost.containsKey(player.getUniqueId()) || wandaByHost.containsKey(player.getUniqueId()));
    }

    /** Host pr animation chalao (cast/slash/slam/chaos/grab/hex/rift...). */
    public boolean playOnHost(Entity host, String clip) {
        if (host == null) return false;
        WandaRig wr = wandaByHost.get(host.getUniqueId());
        if (wr != null) return wr.playClip(clip);
        Instance in = byHost.get(host.getUniqueId());
        return in != null && play(in, clip);
    }

    public boolean play(Instance in, String clipName) {
        ModelDef def = models.get(in.kind);
        if (def == null) return false;
        String name = def.aliases().getOrDefault(clipName.toLowerCase(Locale.ROOT),
                clipName.toLowerCase(Locale.ROOT));
        Clip clip = def.clips().get(name);
        if (clip == null) return false;
        if (in.clip.equals(name) && clip.loop()) return true;
        in.prevClip = in.clip;
        in.clip = name;
        in.oneShot = !clip.loop();
        in.clipStartTick = Bukkit.getCurrentTick();
        in.blendStartTick = Bukkit.getCurrentTick();
        return true;
    }

    public void clearDemo() {
        if (demoTask != null) { demoTask.cancel(); demoTask = null; }
        for (Instance in : new ArrayList<>(instances)) {
            if (in.demo) remove(in, true);
        }
        for (WandaRig rig : new ArrayList<>(wandaRigs)) {
            if (rig.demo()) removeWanda(rig, true);
        }
    }

    private void removeWanda(WandaRig rig, boolean fromList) {
        rig.remove();
        if (rig.host() != null) {
            wandaByHost.remove(rig.host().getUniqueId());
            if (rig.host() instanceof Player p) {
                p.setVisibleByDefault(true);
                if (p.isValid()) p.setInvisible(false);
            }
        }
        if (fromList) wandaRigs.remove(rig);
    }

    private void remove(Instance in, boolean fromList) {
        for (ItemDisplay d : in.bones.values()) if (d.isValid()) d.remove();
        in.bones.clear();
        if (in.host != null) {
            byHost.remove(in.host.getUniqueId());
            if (in.host instanceof Player p) {
                p.setVisibleByDefault(true);
                if (p.isValid()) p.setInvisible(false);
            }
        }
        if (fromList) instances.remove(in);
    }

    private void buildBones(Instance in, ModelDef def, Location at) {
        World world = at.getWorld();
        int brightness = plugin.getConfig().getInt("animations.brightness", 15);
        boolean glow = plugin.getConfig().getBoolean("animations.glow", false);
        for (BoneDef bone : def.bones()) {
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            meta.setItemModel(new NamespacedKey("drdoom", in.kind));
            var cmd = meta.getCustomModelDataComponent();
            cmd.setStrings(List.of(bone.name()));
            meta.setCustomModelDataComponent(cmd);
            item.setItemMeta(meta);
            ItemDisplay display = world.spawn(at, ItemDisplay.class, d -> {
                d.setItemStack(item);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setBillboard(Display.Billboard.FIXED);
                d.setViewRange(2.0f);
                d.setShadowRadius(0.35f);
                d.setShadowStrength(0.6f);
                d.setInterpolationDuration(2);
                d.setTeleportDuration(2);
                if (brightness >= 0) {
                    d.setBrightness(new Display.Brightness(
                            Math.min(15, brightness), Math.min(15, brightness)));
                }
                if (glow) {
                    d.setGlowing(true);
                    d.setGlowColorOverride(in.kind.equals("wanda")
                            ? Color.fromRGB(255, 40, 80) : Color.fromRGB(40, 220, 110));
                }
                d.setPersistent(true);
                d.getPersistentDataContainer().set(boneKey, PersistentDataType.STRING,
                        in.kind + ":" + bone.name());
            });
            in.bones.put(bone.name(), display);
        }
    }

    // ------------------------------------------------------------ tick / pose
    private void tick() {
        long now = Bukkit.getCurrentTick();
        for (Instance in : new ArrayList<>(instances)) {
            if (in.host != null) {
                if (!in.host.isValid()) { detach(in.host); continue; }
                Location hl = in.host.getLocation();
                double speed = in.lastHostLoc == null ? 0
                        : hl.distanceSquared(in.lastHostLoc);
                in.lastHostLoc = hl.clone();
                in.base = hl;
                in.yaw = hl.getYaw();
                if (!in.oneShot) {
                    play(in, speed > 0.004 ? "walk" : "idle");
                }
            }
            ModelDef def = models.get(in.kind);
            if (def == null) continue;
            // Chunk unload pr bone gayab ho jaye to chunk wapas load
            // hote hi rebuild kar do (demo khada rahega).
            if (in.base.getWorld() != null
                    && in.base.getWorld().isChunkLoaded(in.base.getBlockX() >> 4, in.base.getBlockZ() >> 4)
                    && in.boneCount() < def.bones().size()) {
                for (Entity e : in.base.getWorld().getNearbyEntities(in.base, 4, 4, 4)) {
                    String tag = e.getPersistentDataContainer()
                            .get(boneKey, PersistentDataType.STRING);
                    if (tag != null && tag.startsWith(in.kind + ":")) e.remove();
                }
                buildBones(in, def, in.base);
            }
            Clip clip = def.clips().get(in.clip);
            if (clip == null) continue;
            double t = (now - in.clipStartTick) / 20.0;
            if (in.oneShot && t >= clip.length()) {
                in.oneShot = false;
                play(in, "idle");
                clip = def.clips().get(in.clip);
                t = 0;
            }
            Map<String, float[]> pose = sample(def, clip, t);
            // crossfade pichhle clip se
            double blend = Math.min(1.0, (now - in.blendStartTick) / 4.0);
            if (blend < 1.0 && in.prevClip != null && def.clips().containsKey(in.prevClip)) {
                Map<String, float[]> prev = sample(def, def.clips().get(in.prevClip),
                        (now - in.clipStartTick) / 20.0 + 10.0);
                for (Map.Entry<String, float[]> e : pose.entrySet()) {
                    float[] p = prev.get(e.getKey());
                    if (p == null) continue;
                    float[] cur = e.getValue();
                    for (int i = 0; i < 6; i++) {
                        cur[i] = (float) (p[i] + (cur[i] - p[i]) * blend);
                    }
                }
            }
            applyPose(in, def, pose);
        }

        // Tick procedural Fabric-exact Wanda rigs
        for (WandaRig rig : new ArrayList<>(wandaRigs)) {
            if (rig.host() != null && !rig.host().isValid()) {
                detach(rig.host());
                continue;
            }
            rig.tick();
            wandaVfx.tickAmbient(rig);
        }

        // Tick dying Wanda collapse/dissolve rigs
        for (var it = dyingWandas.iterator(); it.hasNext(); ) {
            DyingWanda dw = it.next();
            dw.rig.tick();
            dw.ticksLeft--;
            if (dw.ticksLeft <= 0) {
                wandaVfx.spawnMistBurst(dw.rig.base(), 5, 1.4f);
                dw.rig.remove();
                it.remove();
            }
        }

        // Tick all world Wanda VFX (bolts, tendrils, shockwaves, shields, sigils, beams, mist, hex dome)
        wandaVfx.tick();
    }

    /** Pose: bone -> [rx,ry,rz,tx,ty,tz]. */
    private Map<String, float[]> sample(ModelDef def, Clip clip, double time) {
        double t = clip.loop()
                ? ((time % clip.length()) + clip.length()) % clip.length()
                : Math.min(time, clip.length());
        Map<String, float[]> pose = new HashMap<>();
        for (BoneDef b : def.bones()) pose.put(b.name(), new float[6]);
        pose.put("__root", new float[6]);
        for (Map.Entry<String, List<Key>> e : clip.tracks().entrySet()) {
            List<Key> keys = e.getValue();
            if (keys.isEmpty()) continue;
            Key a = keys.get(0), b = keys.get(keys.size() - 1);
            if (t <= a.time()) { b = a; }
            else if (t >= b.time()) { a = b; }
            else {
                for (int i = 0; i + 1 < keys.size(); i++) {
                    if (t >= keys.get(i).time() && t <= keys.get(i + 1).time()) {
                        a = keys.get(i); b = keys.get(i + 1); break;
                    }
                }
            }
            double span = Math.max(1e-6, b.time() - a.time());
            double f = Math.max(0, Math.min(1, (t - a.time()) / span));
            f = f * f * (3 - 2 * f); // smoothstep
            float[] out = pose.computeIfAbsent(e.getKey(), k -> new float[6]);
            for (int i = 0; i < 3; i++) {
                out[i] = (float) (a.rot()[i] + (b.rot()[i] - a.rot()[i]) * f);
                out[3 + i] = (float) (a.pos()[i] + (b.pos()[i] - a.pos()[i]) * f);
            }
        }
        return pose;
    }

    private void applyPose(Instance in, ModelDef def, Map<String, float[]> pose) {
        float[] root = pose.getOrDefault("__root", new float[6]);
        Matrix4f rootM = new Matrix4f()
                .translate(root[3], root[4], root[5])
                .rotateY((float) Math.toRadians(-in.yaw))
                .rotateYXZ((float) Math.toRadians(root[1]),
                        (float) Math.toRadians(root[0]),
                        (float) Math.toRadians(root[2]))
                .scale(in.scale);
        Map<String, Matrix4f> world = new HashMap<>();
        for (BoneDef bone : def.bones()) {
            float[] p = pose.getOrDefault(bone.name(), new float[6]);
            Matrix4f parent = bone.parent() == null ? rootM : world.get(bone.parent());
            Matrix4f m = new Matrix4f(parent)
                    .translate(bone.pivot()[0] + p[3], bone.pivot()[1] + p[4],
                            bone.pivot()[2] + p[5])
                    .rotateYXZ((float) Math.toRadians(p[1]),
                            (float) Math.toRadians(p[0]),
                            (float) Math.toRadians(p[2]));
            world.put(bone.name(), m);
            ItemDisplay display = in.bones.get(bone.name());
            if (display == null || !display.isValid()) continue;
            if (!display.getLocation().getWorld().equals(in.base.getWorld())
                    || display.getLocation().distanceSquared(in.base) > 0.0001) {
                Location at = in.base.clone();
                at.setYaw(0); at.setPitch(0);
                display.teleport(at);
            }
            Vector3f translation = m.getTranslation(new Vector3f());
            Quaternionf rotation = m.getUnnormalizedRotation(new Quaternionf());
            Vector3f scale = m.getScale(new Vector3f());
            display.setInterpolationDelay(0);
            display.setTransformation(new Transformation(
                    translation, rotation, scale, new Quaternionf()));
            if (bone.name().equals("head")) in.lastHeadOffset = translation;
        }
    }

    // ------------------------------------------------------------ demo
    private void startDemo(Location centre, float yaw) {
        clearDemo();
        double rad = Math.toRadians(yaw);
        double sideX = Math.cos(rad), sideZ = Math.sin(rad);
        Instance doom = spawn("doom", centre.clone().add(sideX * 1.6, 0, sideZ * 1.6), yaw);
        WandaRig wanda = spawnWanda(centre.clone().add(-sideX * 1.6, 0.8, -sideZ * 1.6), yaw);
        if (doom != null) doom.demo = true;
        if (wanda != null) {
            wanda.setDemo(true);
            wanda.setPhase2(true);
        }
        String[][] steps = {
                {"idle", "levitate"}, {"cast", "strike"}, {"slash", "gather"},
                {"slam", "burst"}, {"revive", "hold"}, {"walk", "shield"},
                {"cast", "tear"}, {"idle", "found"}, {"cast", "beam"}, {"idle", "meditate"},
        };
        demoStep = 0;
        demoTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            String[] step = steps[demoStep % steps.length];
            demoStep++;
            if (doom != null && doom.boneCount() > 0) play(doom, step[0]);
            if (wanda != null && wanda.validPartCount() > 0) {
                wanda.playClip(step[1]);
                demoWandaFx(wanda, step[1]);
            }
        }, 40L, 54L);
    }

    private void demoWandaFx(WandaRig wanda, String clip) {
        switch (clip) {
            case "strike" -> wandaVfx.spawnPalmRelease(wanda.rightPalmWorld());
            case "gather" -> wandaVfx.spawnGatherKnot(wanda, 20);
            case "burst" -> wandaVfx.spawnShockwave(wanda.base(), 4.2f, 14);
            case "shield" -> wandaVfx.spawnShield(wanda, wanda.forward(), 26);
            case "tear" -> wandaVfx.spawnMistBurst(wanda.base(), 5, 1.4f);
            case "found" -> wandaVfx.spawnHexSigil(wanda.base().clone().add(0, -0.7, 0), 3.2f, 44, true);
            case "beam" -> wandaVfx.spawnMagicBeam(
                    wanda::rightPalmWorld,
                    () -> wanda.rightPalmWorld().add(wanda.forward().x * 6, 0, wanda.forward().z * 6),
                    0.55f, 24);
            default -> {}
        }
    }

    public List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Anim: models=" + models.keySet()
                + " doomInstances=" + instances.size()
                + " wandaRigs=" + wandaRigs.size()
                + " activeVfx=" + wandaVfx.activeCount()
                + " auto-attach=" + autoAttachEnabled()
                + " pack=" + (packFile == null ? "none" : packFile.length() + "B")
                + " sha1=" + packSha1);
        for (Instance in : instances) {
            lines.add(" - " + in.kind + " clip=" + in.clip
                    + " bones=" + in.boneCount() + "/" + models.get(in.kind).bones().size()
                    + " host=" + (in.host == null ? "demo" : in.host.getType())
                    + " at=" + in.base.getBlockX() + "," + in.base.getBlockY() + "," + in.base.getBlockZ()
                    + " headOffset=" + String.format(Locale.ROOT, "%.2f,%.2f,%.2f",
                            in.lastHeadOffset.x, in.lastHeadOffset.y, in.lastHeadOffset.z));
        }
        for (WandaRig rig : wandaRigs) {
            lines.add(" - wanda(fabric-rig) clip=" + rig.clip()
                    + " parts=" + rig.validPartCount() + "/" + rig.totalPartCount()
                    + " phase2=" + rig.isPhase2()
                    + " host=" + (rig.host() == null ? "demo" : rig.host().getType())
                    + " at=" + rig.base().getBlockX() + "," + rig.base().getBlockY() + "," + rig.base().getBlockZ());
        }
        return lines;
    }

    // ------------------------------------------------------------ command
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("Usage: /doomanim <me doom|wanda|off | anim <clip> | demo|spawn|play|clear|status|pack> ...");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "me" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Ye player command hai, console se /doomanim player <name> <doom|wanda|off>"); return true; }
                disguise(sender, p, args.length > 1 ? args[1] : "");
            }
            case "player" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /doomanim player <name> <doom|wanda|off>"); return true; }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) { sender.sendMessage("Player nai mila: " + args[1]); return true; }
                disguise(sender, target, args[2]);
            }
            case "anim" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Ye player command hai."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /doomanim anim <levitate|strike|gather|burst|hold|raise|beam|control|tear|shield|found|meditate|death>"); return true; }
                boolean ok = playOnHost(p, args[1]);
                if (ok) {
                    WandaRig wr = wandaByHost.get(p.getUniqueId());
                    if (wr != null) demoWandaFx(wr, args[1].toLowerCase(Locale.ROOT));
                }
                sender.sendMessage(ok
                        ? "Animation: " + args[1]
                        : "Pehle /doomanim me doom ya wanda karo, fir anim chalega.");
            }
            case "status" -> statusLines().forEach(sender::sendMessage);
            case "clear" -> { clearDemo(); sender.sendMessage("Anim demo clear."); }
            case "demo" -> {
                Location at = parseLocation(sender, args, 1);
                if (at == null) return true;
                float yaw = args.length > 5 ? parseFloat(args[5], 0)
                        : (sender instanceof Player p ? p.getLocation().getYaw() : 0);
                startDemo(at, yaw);
                sender.sendMessage("Anim demo: Doom + Wanda at "
                        + at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ()
                        + " (pack chahiye warna paper dikhega)");
            }
            case "spawn" -> {
                if (args.length < 2) { sender.sendMessage("Usage: /doomanim spawn <doom|wanda> [x y z yaw]"); return true; }
                Location at = parseLocation(sender, args, 2);
                if (at == null) return true;
                float yaw = args.length > 6 ? parseFloat(args[6], 0)
                        : (sender instanceof Player p ? p.getLocation().getYaw() : 0);
                String kind = args[1].toLowerCase(Locale.ROOT);
                if ("wanda".equals(kind)) {
                    WandaRig rig = spawnWanda(at, yaw);
                    if (rig == null) { sender.sendMessage("Wanda spawn fail."); return true; }
                    rig.setDemo(true);
                    sender.sendMessage("Spawned Fabric-rig Wanda parts=" + rig.validPartCount());
                    return true;
                }
                Instance in = spawn(kind, at, yaw);
                if (in == null) { sender.sendMessage("Model nai mila: " + args[1]); return true; }
                in.demo = true;
                sender.sendMessage("Spawned animated " + in.kind + " bones=" + in.boneCount());
            }
            case "play" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /doomanim play <doom|wanda|all> <anim>"); return true; }
                int n = 0;
                for (Instance in : instances) {
                    if (args[1].equalsIgnoreCase("all") || in.kind.equalsIgnoreCase(args[1])) {
                        if (play(in, args[2])) n++;
                    }
                }
                if (args[1].equalsIgnoreCase("all") || args[1].equalsIgnoreCase("wanda")) {
                    for (WandaRig rig : wandaRigs) {
                        if (rig.playClip(args[2])) {
                            demoWandaFx(rig, args[2].toLowerCase(Locale.ROOT));
                            n++;
                        }
                    }
                }
                sender.sendMessage("Playing " + args[2] + " on " + n + " model(s).");
            }
            case "pack" -> sendPack(sender, args);
            default -> sender.sendMessage("Usage: /doomanim <me|player|anim|demo|spawn|play|clear|status|pack> ...");
        }
        return true;
    }

    private void disguise(CommandSender sender, Player target, String kindArg) {
        String kind = kindArg.toLowerCase(Locale.ROOT);
        if (kind.equals("off") || kind.equals("none") || kind.equals("clear")) {
            detach(target);
            sender.sendMessage(target.getName() + " disguise off.");
            target.sendMessage("Disguise off.");
            return;
        }
        if (!kind.equals("doom") && !kind.equals("wanda")) {
            sender.sendMessage("Usage: /doomanim me <doom|wanda|off>");
            return;
        }
        // Pack pehle bhej do taaki model sahi dikhe.
        sendPackTo(target);
        Instance in = attachPlayer(target, kind);
        if (in == null) { sender.sendMessage("Model nai mila: " + kind); return; }
        WandaRig wr = wandaByHost.get(target.getUniqueId());
        int count = wr != null ? wr.validPartCount() : in.boneCount();
        sender.sendMessage(target.getName() + " ab " + kind + " hai, parts=" + count
                + ". Animation: /doomanim anim cast|slash|slam (doom), strike|gather|burst|hold|raise|beam|control|tear|shield|found|meditate (wanda). Off: /doomanim me off");
        if (!sender.equals(target)) target.sendMessage("Tu ab " + kind + " hai. Off: /doomanim me off");
    }

    private void sendPackTo(Player target) {
        String url = effectivePackUrl();
        String sha = effectivePackSha1();
        if (url == null || url.isBlank() || sha == null || sha.length() != 40) return;
        target.addResourcePack(PACK_UUID, url, HexFormat.of().parseHex(sha),
                "One For All SMP - Doom & Wanda models",
                plugin.getConfig().getBoolean("animations.pack-force", false));
    }

    private void sendPack(CommandSender sender, String[] args) {
        String url = effectivePackUrl();
        String sha = effectivePackSha1();
        Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1])
                : (sender instanceof Player p ? p : null);
        if (url == null || url.isBlank()) {
            sender.sendMessage(Component.text("Pack ready hai: plugins/DrDoom/drdoom-resourcepack.zip"
                    + " sha1=" + sha + " — config me animations.pack-url set karo"
                    + " (hosted URL) fir /doomanim pack se bheja jayega.", NamedTextColor.YELLOW));
            return;
        }
        if (target == null) { sender.sendMessage("Player nai mila."); return; }
        byte[] hash = HexFormat.of().parseHex(sha);
        target.addResourcePack(PACK_UUID, url, hash,
                "One For All SMP - Doom & Wanda models",
                plugin.getConfig().getBoolean("animations.pack-force", false));
        sender.sendMessage("Pack bheja " + target.getName() + " ko.");
    }

    private Location parseLocation(CommandSender sender, String[] args, int from) {
        if (args.length >= from + 3) {
            World world = sender instanceof Player p ? p.getWorld()
                    : Bukkit.getWorlds().get(0);
            try {
                return new Location(world, Double.parseDouble(args[from]),
                        Double.parseDouble(args[from + 1]), Double.parseDouble(args[from + 2]));
            } catch (NumberFormatException ex) {
                sender.sendMessage("Coords galat hai.");
                return null;
            }
        }
        if (sender instanceof Player p) {
            return p.getLocation().add(p.getLocation().getDirection().multiply(4));
        }
        sender.sendMessage("Console se coords do: x y z [yaw]");
        return null;
    }

    private static float parseFloat(String s, float fallback) {
        try { return Float.parseFloat(s); } catch (NumberFormatException e) { return fallback; }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("me", "anim", "demo", "spawn", "play", "clear", "status", "pack");
        if (args.length == 2 && args[0].equals("me")) return List.of("doom", "wanda", "off");
        if (args.length == 2 && args[0].equals("anim")) {
            return List.of("idle", "levitate", "strike", "gather", "burst", "hold", "raise",
                    "beam", "control", "tear", "shield", "found", "meditate", "death",
                    "walk", "cast", "slash", "slam", "chaos", "grab", "hex", "rift", "revive");
        }
        if (args.length == 2 && (args[0].equals("spawn") || args[0].equals("play"))) {
            return List.of("doom", "wanda", "all");
        }
        if (args.length == 3 && args[0].equals("play")) {
            if (args[1].equalsIgnoreCase("wanda")) {
                return List.of("levitate", "strike", "gather", "burst", "hold", "raise",
                        "beam", "control", "tear", "shield", "found", "meditate", "spawn", "death");
            }
            ModelDef def = models.get(args[1].toLowerCase(Locale.ROOT));
            return def == null ? List.of("idle", "cast") : new ArrayList<>(def.clips().keySet());
        }
        return List.of();
    }
}
