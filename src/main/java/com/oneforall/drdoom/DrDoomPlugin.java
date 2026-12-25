package com.oneforall.drdoom;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import com.oneforall.drdoom.anim.AnimManager;
import com.oneforall.drdoom.latveria.LatveriaModule;

/**
 * Dr Doom watcher (phase 1).
 *
 * Doom appears about 15 blocks from a player and just watches them.
 * The moment that player looks straight at him, he runs behind the
 * nearest tree / object so the player loses line of sight, then despawns.
 */
public final class DrDoomPlugin extends JavaPlugin implements Listener {

    private NamespacedKey watcherKey;
    private WatcherManager watcherManager;
    private LatveriaModule latveria;
    private AnimManager anim;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        watcherKey = new NamespacedKey(this, "watcher");
        watcherManager = new WatcherManager(this);

        removeLeftovers();

        DrDoomCommand command = new DrDoomCommand(this);
        if (getCommand("drdoom") != null) {
            getCommand("drdoom").setExecutor(command);
            getCommand("drdoom").setTabCompleter(command);
        }

        getServer().getPluginManager().registerEvents(this, this);
        watcherManager.start();

        // Resource-pack animation system bhi isi plugin me hai.
        anim = new AnimManager(this);
        anim.enable();
        if (getCommand("doomanim") != null) {
            getCommand("doomanim").setExecutor(anim);
            getCommand("doomanim").setTabCompleter(anim);
        }

        // Ek hi plugin sab karta hai: Latveria guard + Wanda boss +
        // End/Nether story events isi DrDoom plugin ke andar hai.
        latveria = new LatveriaModule(this);
        latveria.enable();
        for (String cmd : new String[] {"latveria", "wanda", "doomevent"}) {
            if (getCommand(cmd) != null) getCommand(cmd).setExecutor(latveria);
        }

        getLogger().info("Dr Doom is watching. (v" + getDescription().getVersion()
                + " - watcher + Latveria guard + Wanda boss + End/Nether events, ek hi plugin)");
    }

    @Override
    public void onDisable() {
        if (watcherManager != null) {
            watcherManager.stop();
        }
        if (latveria != null) {
            latveria.disable();
        }
        if (anim != null) {
            anim.disable();
        }
    }

    /** Remove watcher entities left behind by a crash / hard stop. */
    private void removeLeftovers() {
        getServer().getWorlds().forEach(world -> {
            for (Entity entity : world.getEntities()) {
                if (isWatcher(entity)) {
                    entity.remove();
                }
            }
        });
    }

    public boolean isWatcher(Entity entity) {
        return entity != null
                && entity.getPersistentDataContainer().has(watcherKey, PersistentDataType.BYTE);
    }

    public NamespacedKey watcherKey() {
        return watcherKey;
    }

    public AnimManager anim() { return anim; }

    public WatcherManager watcherManager() {
        return watcherManager;
    }

    /** Doom cannot be hurt. Hitting him counts as spotting him: he hides. */
    @EventHandler
    public void onWatcherDamage(EntityDamageEvent event) {
        if (!isWatcher(event.getEntity())) {
            return;
        }
        event.setCancelled(true);
        if (event.getEntity() instanceof LivingEntity living) {
            watcherManager.onSpotted(living, true);
        }
    }

    /**
     * Named death messages: Wanda/Doom/witch kills read
     * "<player> was killed by Wanda" instead of vanilla
     * "was killed by magic". Unrelated killer (player/mob) wins.
     */
    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        var cause = event.getEntity().getLastDamageCause();
        if (cause instanceof org.bukkit.event.entity.EntityDamageByEntityEvent byEntity
                && byEntity.getDamager() instanceof org.bukkit.entity.Player) {
            DeathAttribution.clear(event.getEntity());
            return;
        }
        Component msg = DeathAttribution.consumeDeathMessage(event.getEntity());
        if (msg != null) event.deathMessage(msg);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        DeathAttribution.clear(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        watcherManager.noteJoin(event.getPlayer());
    }

    /** Doom never attacks anyone in watcher phase. */
    @EventHandler
    public void onWatcherTarget(EntityTargetEvent event) {
        if (isWatcher(event.getEntity())) {
            event.setCancelled(true);
            event.setTarget(null);
        }
    }
}
