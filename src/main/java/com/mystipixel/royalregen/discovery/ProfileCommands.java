package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalregen.RoyalRegenPlugin;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** {@code /royalregen old-data, skyblock-removed} and {@code hand-back}: for a server that adds or removes RoyalSkyblock. */
public final class ProfileCommands {

    private static final int LISTED = 50;

    private final RoyalRegenPlugin plugin;

    public ProfileCommands(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
    }

    public void run(CommandSender sender, String[] args) {
        DiscoveryStorage storage = plugin.discovery().storage();
        if (storage == null) {
            plugin.messages().reply(sender, "admin.profiles.no-storage");
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "old-data" -> oldData(sender, storage, args);
            case "skyblock-removed" -> removed(sender, storage.scope(), args.length > 1
                    && args[1].equalsIgnoreCase("confirm"));
            default -> handBack(sender, storage, args);
        }
    }

    private void oldData(CommandSender sender, DiscoveryStorage storage, String[] args) {
        if (args.length > 1) {
            UUID player = known(sender, args[1]);
            if (player != null) {
                storage.scope().moveOldData(player)
                        .whenComplete((outcome, failure) -> report(sender, outcome, failure, player));
            }
            return;
        }
        storage.scope().oldData(LISTED).whenCompleteAsync((players, failure) -> {
            if (failure != null) {
                failed(sender, failure);
            } else if (players.isEmpty()) {
                plugin.messages().reply(sender, "admin.profiles.old-data-none");
            } else {
                plugin.messages().reply(sender, "admin.profiles.old-data-list", "%players%",
                        players.stream().map(ProfileCommands::name).collect(Collectors.joining(", ")));
            }
        }, storage.db().mainThread());
    }

    private void removed(CommandSender sender, ProfileScope scope, boolean confirmed) {
        if (!confirmed) {
            plugin.messages().reply(sender, "admin.profiles.removed-explain");
            return;
        }
        try {
            if (scope.confirmRemoval(sender.getName())) {
                plugin.messages().reply(sender, "admin.profiles.removed-confirmed");
            } else {
                plugin.messages().reply(sender, "admin.profiles.still-here");
            }
        } catch (IOException failure) {
            failed(sender, failure);
        }
    }

    private void handBack(CommandSender sender, DiscoveryStorage storage, String[] args) {
        if (args.length < 2) {
            plugin.messages().reply(sender, "admin.profiles.hand-back-usage");
            return;
        }
        UUID player = known(sender, args[1]);
        if (player == null) {
            return;
        }
        UUID profile = id(args.length > 2 ? args[2] : null);
        if (profile != null) {
            storage.scope().handBack(player, profile)
                    .whenComplete((outcome, failure) -> report(sender, outcome, failure, player));
            return;
        }
        storage.db().submit("profiles of " + player, () -> storage.table().profilesOf(player))
                .whenCompleteAsync((found, failure) -> {
                    if (failure != null) {
                        failed(sender, failure);
                    } else if (found.isEmpty()) {
                        plugin.messages().reply(sender, "admin.profiles.nothing", "%player%", name(player));
                    } else {
                        plugin.messages().reply(sender, "admin.profiles.hand-back-list", "%player%", name(player),
                                "%profiles%", found.stream().map(UUID::toString).collect(Collectors.joining(", ")));
                    }
                }, storage.db().mainThread());
    }

    private void report(CommandSender sender, ProfileScope.Outcome outcome, Throwable failure, UUID player) {
        if (failure != null) {
            failed(sender, failure);
            return;
        }
        String name = name(player);
        switch (outcome) {
            case MOVED -> plugin.messages().reply(sender, "admin.profiles.moved", "%player%", name);
            case NOTHING_THERE -> plugin.messages().reply(sender, "admin.profiles.nothing", "%player%", name);
            case NO_PROFILE_FOR_IT -> plugin.messages().reply(sender, "admin.profiles.no-profile", "%player%", name);
            case BUSY, ON_ANOTHER_SERVER -> plugin.messages().reply(sender, "admin.profiles.busy", "%player%", name);
            case NOT_NOW -> plugin.messages().reply(sender, "admin.profiles.not-now");
            case FAILED -> plugin.messages().reply(sender, "admin.profiles.failed");
        }
    }

    private void failed(CommandSender sender, Throwable failure) {
        plugin.getLogger().log(Level.SEVERE, "A staff command about profiles failed", failure);
        plugin.messages().reply(sender, "admin.profiles.failed");
    }

    private UUID known(CommandSender sender, String typed) {
        Player online = Bukkit.getPlayerExact(typed);
        OfflinePlayer who = online != null ? online : Bukkit.getOfflinePlayerIfCached(typed);
        // the list shows an id for somebody whose name isn't known here
        UUID player = who != null ? who.getUniqueId() : id(typed);
        if (player == null) {
            plugin.messages().reply(sender, "admin.profiles.never-here", "%player%", typed);
        }
        return player;
    }

    private static UUID id(String typed) {
        try {
            return typed == null ? null : UUID.fromString(typed);
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }

    private static String name(UUID player) {
        String name = Bukkit.getOfflinePlayer(player).getName();
        return name == null ? player.toString() : name;
    }
}
