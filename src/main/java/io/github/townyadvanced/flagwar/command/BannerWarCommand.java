package io.github.townyadvanced.flagwar.command;

import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.battle_tracking.TrackedBattleManager;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/** Administrative commands under /bannerwar. */
public final class BannerWarCommand implements TabExecutor {
    private static final String RETRY_UPLOAD = "retryupload";
    private static final String PERMISSION = "bannerwar.admin.retryupload";

    private final FlagWar plugin;
    private final TrackedBattleManager battles;
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();

    public BannerWarCommand(FlagWar plugin, TrackedBattleManager battles) {
        this.plugin = plugin;
        this.battles = battles;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            sender.sendMessage("You do not have permission to retry battle uploads.");
            return true;
        }
        if (args.length != 2 || !RETRY_UPLOAD.equalsIgnoreCase(args[0])) return false;

        long battleId;
        try {
            battleId = Long.parseLong(args[1]);
            if (battleId <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            sender.sendMessage("Enter a positive battle ID.");
            return true;
        }

        if (!pending.add(battleId)) {
            sender.sendMessage("A retry for battle " + battleId + " is already running.");
            return true;
        }
        sender.sendMessage("Retrying the website upload for battle " + battleId + ".");
        battles.retryUpload(battleId).whenComplete((mapsUploaded, failure) -> {
            pending.remove(battleId);
            plugin.getScheduler().runGlobal(task -> {
                if (failure != null) {
                    Throwable error = failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause() : failure;
                    sender.sendMessage(error.getMessage());
                } else {
                    String maps = mapsUploaded ? "Replay maps uploaded." : "No saved replay maps were available.";
                    sender.sendMessage("Battle " + battleId + " result uploaded. " + maps);
                }
            });
        });
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                               @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1 && sender.hasPermission(PERMISSION)
            && RETRY_UPLOAD.startsWith(args[0].toLowerCase(Locale.ROOT))) {
            return List.of(RETRY_UPLOAD);
        }
        return List.of();
    }
}
