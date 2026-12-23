package com.oneforall.drdoom;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** /drdoom spawn|despawn|status|log|reload - admin testing controls. */
public final class DrDoomCommand implements CommandExecutor, TabCompleter {

    private final DrDoomPlugin plugin;

    public DrDoomCommand(DrDoomPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage("Usage: /drdoom <spawn [player]|despawn [player]|status|log|reload>");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "spawn" -> {
                Player target = resolveTarget(sender, args);
                if (target == null) {
                    return true;
                }
                if (plugin.watcherManager().hasWatcher(target)) {
                    sender.sendMessage("Dr Doom is already watching " + target.getName() + ".");
                } else if (plugin.watcherManager().spawnFor(target)) {
                    sender.sendMessage("Dr Doom is now watching " + target.getName()
                            + " from about 15 blocks away.");
                } else {
                    sender.sendMessage("No good watch spot found near " + target.getName()
                            + " (needs open ground ~15 blocks away with line of sight).");
                }
            }
            case "despawn" -> {
                if (args.length >= 2 && args[1].equalsIgnoreCase("all")) {
                    int count = plugin.watcherManager().despawnAll();
                    sender.sendMessage("Despawned " + count + " Dr Doom watcher(s).");
                    return true;
                }
                Player target = resolveTarget(sender, args);
                if (target == null) {
                    return true;
                }
                if (plugin.watcherManager().despawnFor(target)) {
                    sender.sendMessage("Dr Doom vanished from " + target.getName() + ".");
                } else {
                    sender.sendMessage("Dr Doom is not watching " + target.getName() + ".");
                }
            }
            case "status" -> {
                List<String> lines = plugin.watcherManager().statusLines();
                if (lines.isEmpty()) {
                    sender.sendMessage("Dr Doom is not watching anyone right now.");
                } else {
                    sender.sendMessage("Dr Doom watchers:");
                    lines.forEach(line -> sender.sendMessage(" - " + line));
                }
            }
            case "log" -> plugin.watcherManager().doomLog().summaryLines()
                    .forEach(sender::sendMessage);
            case "reload" -> {
                plugin.reloadConfig();
                sender.sendMessage("DrDoom config reloaded.");
            }
            default -> sender.sendMessage(
                    "Usage: /drdoom <spawn [player]|despawn [player]|status|log|reload>");
        }
        return true;
    }

    private Player resolveTarget(CommandSender sender, String[] args) {
        if (args.length >= 2) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage("Player not online: " + args[1]);
            }
            return target;
        }
        if (sender instanceof Player player) {
            return player;
        }
        sender.sendMessage("Console must name a player: /drdoom spawn <player>");
        return null;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender,
                                                @NotNull Command command,
                                                @NotNull String label,
                                                @NotNull String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String sub : List.of("spawn", "despawn", "status", "log", "reload")) {
                if (sub.startsWith(args[0].toLowerCase())) {
                    out.add(sub);
                }
            }
        } else if (args.length == 2
                && (args[0].equalsIgnoreCase("spawn") || args[0].equalsIgnoreCase("despawn"))) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.getName().toLowerCase().startsWith(args[1].toLowerCase())) {
                    out.add(player.getName());
                }
            }
            if (args[0].equalsIgnoreCase("despawn") && "all".startsWith(args[1].toLowerCase())) {
                out.add("all");
            }
        }
        return out;
    }
}
