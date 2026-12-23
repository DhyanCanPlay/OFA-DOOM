package com.oneforall.drdoom;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent log of every Dr Doom visit: who he went to, when,
 * manual or auto, and what happened. Stored in
 * plugins/DrDoom/doom-log.yml so it survives restarts.
 * The daily auto cap is counted from this log, by Europe/London date.
 */
public final class DoomLog {

    public static final ZoneId ZONE = ZoneId.of("Europe/London");
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZONE);

    /** One visit. Outcome starts "watching" and is filled in at the end. */
    public static final class Entry {
        public final long atMs;
        public final String player;
        public final UUID uuid;
        public final boolean manual;
        public String outcome = "watching";
        public boolean seen;
        public boolean attacked;

        Entry(long atMs, String player, UUID uuid, boolean manual) {
            this.atMs = atMs;
            this.player = player;
            this.uuid = uuid;
            this.manual = manual;
        }

        LocalDate date() {
            return Instant.ofEpochMilli(atMs).atZone(ZONE).toLocalDate();
        }
    }

    private final DrDoomPlugin plugin;
    private final File file;
    private final List<Entry> entries = new ArrayList<>();

    public DoomLog(DrDoomPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "doom-log.yml");
        load();
    }

    private void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        for (Map<?, ?> raw : yml.getMapList("visits")) {
            try {
                Entry e = new Entry(
                        ((Number) raw.get("at-ms")).longValue(),
                        String.valueOf(raw.get("player")),
                        UUID.fromString(String.valueOf(raw.get("uuid"))),
                        Boolean.TRUE.equals(raw.get("manual")));
                Object outcome = raw.get("outcome");
                e.outcome = outcome == null ? "watching" : String.valueOf(outcome);
                e.seen = Boolean.TRUE.equals(raw.get("seen"));
                e.attacked = Boolean.TRUE.equals(raw.get("attacked"));
                entries.add(e);
            } catch (Exception ex) {
                plugin.getLogger().warning("Skipping bad doom-log entry: " + raw);
            }
        }
        plugin.getLogger().info("Doom log loaded: " + entries.size() + " visit(s) on record.");
    }

    /** Record a visit the moment Doom appears, so the cap survives a restart mid-visit. */
    public Entry record(String player, UUID uuid, boolean manual) {
        Entry e = new Entry(System.currentTimeMillis(), player, uuid, manual);
        entries.add(e);
        save();
        return e;
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("note", "Every Dr Doom visit. manual=true means /drdoom spawn (no daily cap).");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Entry e : entries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", TS.format(Instant.ofEpochMilli(e.atMs)));
            m.put("at-ms", e.atMs);
            m.put("player", e.player);
            m.put("uuid", e.uuid.toString());
            m.put("manual", e.manual);
            m.put("outcome", e.outcome);
            m.put("seen", e.seen);
            m.put("attacked", e.attacked);
            out.add(m);
        }
        yml.set("visits", out);
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save doom-log.yml: " + ex.getMessage());
        }
    }

    /** Auto (non-manual) visits to this player today, Europe/London date. */
    public int autoCountToday(UUID uuid) {
        LocalDate today = LocalDate.now(ZONE);
        int count = 0;
        for (Entry e : entries) {
            if (!e.manual && e.uuid.equals(uuid) && e.date().equals(today)) {
                count++;
            }
        }
        return count;
    }

    public List<String> summaryLines() {
        LocalDate today = LocalDate.now(ZONE);
        Map<String, int[]> allTime = new LinkedHashMap<>(); // name -> [auto, manual]
        Map<String, int[]> todayCounts = new LinkedHashMap<>();
        for (Entry e : entries) {
            allTime.computeIfAbsent(e.player, k -> new int[2])[e.manual ? 1 : 0]++;
            if (e.date().equals(today)) {
                todayCounts.computeIfAbsent(e.player, k -> new int[2])[e.manual ? 1 : 0]++;
            }
        }
        List<String> lines = new ArrayList<>();
        lines.add("Dr Doom visits total: " + entries.size()
                + " | players visited: " + allTime.size());
        lines.add("Today (" + today + ", Europe/London):");
        if (todayCounts.isEmpty()) {
            lines.add(" - nobody yet");
        } else {
            todayCounts.forEach((name, c) -> lines.add(
                    " - " + name + ": " + c[0] + " auto, " + c[1] + " manual"));
        }
        lines.add("All time:");
        if (allTime.isEmpty()) {
            lines.add(" - nobody yet");
        } else {
            allTime.forEach((name, c) -> lines.add(
                    " - " + name + ": " + (c[0] + c[1]) + " (" + c[0] + " auto, " + c[1] + " manual)"));
        }
        return lines;
    }
}
