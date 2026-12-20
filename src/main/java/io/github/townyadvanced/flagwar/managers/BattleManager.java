package io.github.townyadvanced.flagwar.managers;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownyEconomyHandler;
import com.palmergames.bukkit.towny.object.*;
import com.palmergames.bukkit.towny.object.economy.Account;
import io.github.townyadvanced.flagwar.BannerWarAPI;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.database.BattleDatabase;
import io.github.townyadvanced.flagwar.events.BattleResumeEvent;
import io.github.townyadvanced.flagwar.events.BattleStartEvent;
import io.github.townyadvanced.flagwar.objects.*;
import io.github.townyadvanced.flagwar.util.Broadcasts;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.jetbrains.annotations.Nullable;
import town.sheepy.townyAI.TownyAI;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class BattleManager {

    /** Holds the {@link BattleDatabase} instance. */
    private final BattleDatabase DATABASE;

    /** Holds the {@link JavaPlugin} instance. */
    private final JavaPlugin PLUGIN;

    /** Holds the {@link BukkitScheduler} instance. */
    private final BukkitScheduler SCHEDULER;

    /** Holds the {@link WaypointManager} instance. */
    private final WaypointManager WAYPOINT_MANAGER;

    /** Holds a {@link HashMap} of every {@link Battle} and its associated contested town's name. */
    private static final Map<String, Battle> ACTIVE_BATTLES = new HashMap<>();

    /** Completes after persisted battles have been processed on the server thread. */
    private final CompletableFuture<Void> battlesResumed = new CompletableFuture<>();
    private final Set<String> townsDeletedDuringStartup = new HashSet<>();

    public BattleManager(JavaPlugin plugin, BattleDatabase db, WaypointManager waypointManager) {
        DATABASE = db;
        PLUGIN = plugin;
        SCHEDULER = Bukkit.getScheduler();
        WAYPOINT_MANAGER = waypointManager;
        resumeBattles();
    }

    /**
     * Starts the last saved {@link Battle}s from the database.
     */
    private void resumeBattles() {
        ACTIVE_BATTLES.clear();

        DATABASE.getBattles().thenAcceptAsync(battleRecords -> {
            for (BattleRecord r : battleRecords) {
                try {
                    resumeBattle(r);
                } catch (RuntimeException ex) {
                    PLUGIN.getLogger().log(Level.SEVERE,
                        "Could not resume battle for " + r.contestedTown() + " (" + r.stage() + ")", ex);
                }
            }
            townsDeletedDuringStartup.clear();
            battlesResumed.complete(null);
        }, runnable -> SCHEDULER.runTask(PLUGIN, runnable)).exceptionally(ex -> {
            battlesResumed.completeExceptionally(ex);
            PLUGIN.getLogger().log(Level.SEVERE, "Could not load saved battles", ex);
            return null;
        });
    }

    private void resumeBattle(BattleRecord record) {
        String townName = record.contestedTown();
        // Towny can delete a town after the database read but before this server-thread task runs.
        if (townsDeletedDuringStartup.contains(townName)) return;
        if (record.stage() == BattleStage.END) {
            DATABASE.deleteBattle(townName);
            return;
        }
        if (TownyAPI.getInstance().getTown(townName) == null) {
            PLUGIN.getLogger().warning("Cannot resume battle for " + townName + " (" + record.stage()
                + "): Towny could not find the town. The saved record was retained.");
            return;
        }
        if (Bukkit.getWorld(record.worldID()) == null) {
            PLUGIN.getLogger().warning("Cannot resume battle for " + townName + " (" + record.stage()
                + "): world " + record.worldID() + " is unavailable. The saved record was retained.");
            return;
        }

        Battle battle = new Battle(record, this);
        ACTIVE_BATTLES.put(townName, battle);
        saveBattle(battle);
        PLUGIN.getLogger().info("Battle " + townName + " has been resumed");

        Bukkit.getPluginManager().callEvent(new BattleResumeEvent(battle));
        if (battle.getCurrentStage() == BattleStage.DORMANT) battle.retryRestoration();
    }

    /** Returns a future that completes after persisted battles are available through {@link #getActiveBattles()}. */
    public CompletableFuture<Void> whenBattlesResumed() {
        return battlesResumed;
    }

    /**
     * Returns every currently ongoing battle, dormant or not.
     */
    public static Collection<Battle> getActiveBattles() {
        return ACTIVE_BATTLES.values();
    }

    /** Returns why a nation cannot initiate a battle, or null if it can. */
    public @Nullable String getWarStartBlockReason(Nation attacker) {
        if (!battlesResumed.isDone()) return "Saved battles are still loading. Try again shortly.";
        if (battlesResumed.isCompletedExceptionally()) return "Saved battles are unavailable. You cannot start a battle right now.";
        if (attacker == null) return null;

        for (Battle battle : ACTIVE_BATTLES.values()) {
            if (battle.isActive() && (attacker.equals(battle.getAttacker()) || attacker.equals(battle.getDefender()))) {
                return "Your nation is already in a battle and cannot start another one.";
            }
        }
        return null;
    }

    /**
     * Refreshes the battles' states, waypoints, and saves them to the database.
     */
    public void updateBattles() {
        // A stage advance can remove a completed battle, so iterate over a snapshot.
        for (Battle battle : new ArrayList<>(ACTIVE_BATTLES.values())) {
            if (battle.getCurrentStage() == BattleStage.END) {
                removeBattleAndDB(battle);
                continue;
            }

            if (battle.isPendingStageAdvance()) battle.advanceStage(true);
            if (battle.getCurrentStage() == BattleStage.END) continue;

            battle.updateBossBar();

            BannerWarAPI.getAllBots().thenAccept(bots -> {
                var associated = BannerWarAPI.getAssociatedPlayers(battle);
                var notAssociated = BannerWarAPI.getNonAssociatedPlayers(battle);

                associated.removeAll(bots);
                notAssociated.removeAll(bots);

                CompletableFuture.runAsync(() -> {

                    for (String flagOwner : battle.getFlagOwners()) {

                        WAYPOINT_MANAGER.removePlayersFromWaypoint(
                            (Collection<Player>) Bukkit.getOnlinePlayers(), flagOwner
                        );

                        WAYPOINT_MANAGER.addPlayersToWaypoint(
                            associated, flagOwner
                        );
                    }
                }, runnable -> SCHEDULER.runTask(PLUGIN, runnable));
            }).exceptionally(ex -> {
                PLUGIN.getLogger().severe("Error occurred while trying to update the battle " +
                    "for " + battle.getContestedTown().getName() + ": " + ex.getMessage());
                return null;
            });

            if (battle.getHomeBlock() != null && battle.getContestedTown() != null)
                saveBattle(battle);
        }
    }

    /**
     * Begins a battle.
     * <p>
     * Logs the banner placement onto the database, puts the battle into {@link #ACTIVE_BATTLES},
     * copies the chunks of the claims of the contested town, and fires a new {@link BattleStartEvent}.
     * @param contestedTown the {@link Town} where the {@link Battle} is hosted
     * @param attacker the nation that initiated the {@link Battle}
     * @param defender the nation that houses the {@link Town} where the {@link Battle} is hosted
     */
    public void startBattle(Town contestedTown, Nation attacker, Nation defender, Resident bannerPlacer) {
        startBattle(contestedTown, attacker, defender, bannerPlacer, 0, () -> null);
    }

    /** Starts a battle from an accepted placement using the price quoted when the banner was placed. */
    public void startBattle(Town contestedTown, Nation attacker, Nation defender, Resident bannerPlacer,
                            double bannerCost, Supplier<String> placementBlockReason) {
        String townName = contestedTown.getName();
        var townyAI = Bukkit.getPluginManager().getPlugin("townyAI");
        if (townyAI != null && !townyAI.isEnabled()) {
            PLUGIN.getLogger().warning("Cannot start battle at " + townName + ": townyAI is disabled.");
            return;
        }
        CompletableFuture<Boolean> cityState = townyAI == null
            ? CompletableFuture.completedFuture(false)
            : TownyAI.getTownyAIAPI().isCityStateAsync(townName);
        cityState.thenAcceptAsync(result -> {
            if (TownyAPI.getInstance().getTown(townName) != contestedTown || getBattle(townName) != null) return;
            // Another battle may have started while the city-state lookup was pending.
            String blocked = getWarStartBlockReason(attacker);
            if (blocked == null) blocked = placementBlockReason.get();
            if (blocked != null) {
                reportBannerError(bannerPlacer, blocked);
                return;
            }

            Town bannerPlacerTown = bannerPlacer.getTownOrNull();
            Account payer = null;
            if (bannerCost > 0) {
                try {
                    if (!TownyEconomyHandler.isActive()) {
                        reportBannerError(bannerPlacer, "The war banner payment is unavailable.");
                        return;
                    }
                    payer = bannerPlacer.getAccount();
                    if (!withdrawBannerFee(payer, bannerCost)) {
                        reportBannerError(bannerPlacer, "Could not pay for the war banner.");
                        return;
                    }
                } catch (RuntimeException error) {
                    reportBannerError(bannerPlacer, "Could not pay for the war banner.");
                    throw error;
                }
            }

            Battle battle;
            try {
                battle = new Battle(attacker, defender, contestedTown, result, this, bannerPlacer);
            } catch (RuntimeException error) {
                if (payer != null) {
                    try {
                        if (!payer.deposit(bannerCost, "War - WarBannerCost refund")) {
                            PLUGIN.getLogger().severe("Could not refund the war banner fee to " + bannerPlacer.getName());
                        }
                    } catch (RuntimeException refundError) {
                        error.addSuppressed(refundError);
                    }
                }
                reportBannerError(bannerPlacer, "Could not start the battle.");
                throw error;
            }
            ACTIVE_BATTLES.put(townName, battle);
            saveBattle(battle);

            logBannerPlacer(BannerPlacerRecord.of(bannerPlacerTown));

            Bukkit.getServer().getPluginManager().callEvent(new BattleStartEvent(battle, bannerPlacerTown));
            if (battle.isRegenerationSkipped()) Broadcasts.sendWarWearinessWarning(battle);
        }, runnable -> SCHEDULER.runTask(PLUGIN, runnable)).exceptionally(error -> {
            PLUGIN.getLogger().log(Level.SEVERE, "Could not start battle at " + townName, error);
            return null;
        });
    }

    private boolean withdrawBannerFee(Account payer, double cost) {
        synchronized (payer) {
            if (!payer.canPayFromHoldings(cost)) return false;
            double balanceBefore = payer.getHoldingBalance(false);
            if (payer.withdraw(cost, "War - WarBannerCost")) return true;

            // Towny can debit the payer before a closed-economy transfer to the server account fails.
            double balanceAfter = payer.getHoldingBalance(false);
            if (balanceAfter < balanceBefore && Math.abs((balanceBefore - balanceAfter) - cost) < 0.005
                && !TownyEconomyHandler.add(payer, cost)) {
                PLUGIN.getLogger().severe("Could not reverse the failed war banner debit for " + payer.getName());
            }
            return false;
        }
    }

    private static void reportBannerError(Resident resident, String message) {
        Player player = resident.getPlayer();
        if (player != null) Broadcasts.sendErrorMessage(player, message);
    }

    /**
     * Returns the {@link Battle} associated by the specified town name.
     * @param townName the specified town name
     */
    public static Battle getBattle(String townName) {
        Battle direct = ACTIVE_BATTLES.get(townName);
        if (direct != null) return direct;
        // Towny may rename a town between periodic saves. Snapshot identity remains its UUID.
        return ACTIVE_BATTLES.values().stream()
            .filter(battle -> battle.getContestedTown().getName().equals(townName)).findFirst().orElse(null);
    }

    /** Saves identity and stage immediately, including before restoration starts. */
    public CompletableFuture<Void> saveBattle(Battle battle) {
        // A snapshot can finish after the battle was cancelled; never resurrect its database record.
        if (!ACTIVE_BATTLES.containsValue(battle)) return CompletableFuture.completedFuture(null);
        String townName = battle.getContestedTown().getName();
        for (String key : new ArrayList<>(ACTIVE_BATTLES.keySet())) {
            if (ACTIVE_BATTLES.get(key) == battle && !key.equals(townName)) {
                ACTIVE_BATTLES.remove(key);
                DATABASE.deleteBattle(key);
            }
        }
        ACTIVE_BATTLES.put(townName, battle);
        BattleRecord record = BattleRecord.of(battle);
        if (record == null) return CompletableFuture.failedFuture(new IllegalStateException("Could not record battle"));
        return DATABASE.insertOrUpdate(record).whenComplete((ignored, error) -> {
            if (error != null) PLUGIN.getLogger().log(java.util.logging.Level.SEVERE,
                "Could not persist battle " + record.contestedTown() + "; restoration will not start without its recovery record.", error);
        });
    }

    /**
     * Removes the {@link Battle} from the {@link #ACTIVE_BATTLES} map.
     * @param battle the specified {@link Battle}
     */
    public static void removeBattle(Battle battle) {
        ACTIVE_BATTLES.entrySet().removeIf(entry -> entry.getValue() == battle);
    }

    /**
     * Removes the {@link Battle} from the {@link #ACTIVE_BATTLES} map and the database.
     * @param battle the specified {@link Battle}
     * */
    public void removeBattleAndDB(Battle battle) {
        Collection<String> keys = new java.util.HashSet<>();
        ACTIVE_BATTLES.forEach((key, value) -> { if (value == battle) keys.add(key); });
        keys.add(battle.getContestedTown().getName());
        removeBattle(battle);
        keys.forEach(DATABASE::deleteBattle);
    }

    /** Retires any battle record associated with a town that Towny has deleted. */
    public void onTownDeleted(String townName) {
        if (!battlesResumed.isDone()) townsDeletedDuringStartup.add(townName);
        Battle battle = getBattle(townName);
        if (battle == null) {
            DATABASE.deleteBattle(townName);
        } else if (battle.isInactive()) {
            battle.deleteBossBar();
            removeBattleAndDB(battle);
        } else {
            battle.prematurelyEndBattle();
        }
    }

    /**
     * Removes the {@link Battle} from the {@link #ACTIVE_BATTLES} map.
     * @param town the specified {@link Battle}'s contested town.
     */
    public static void removeBattle(Town town) {
        removeBattle(town.getName());
    }

    /**
     * Removes the {@link Battle} from the {@link #ACTIVE_BATTLES} map.
     * @param townName the specified {@link Battle}'s contested town's name.
     */
    public static void removeBattle(String townName) {
        ACTIVE_BATTLES.remove(townName);
    }

    /**
     * Removes the boss bar of every {@link Battle} to prevent duplicates.
     */
    public static void deleteBossBars() {
        for (var battle : ACTIVE_BATTLES.values()) battle.deleteBossBar();

    }

    /**
     * Updates the database to store a record of this banner placement to be retrieved later.
     * @param bannerPlacerRecord the {@link BannerPlacerRecord}
     */
    public void logBannerPlacer(BannerPlacerRecord bannerPlacerRecord) {
        DATABASE.insertOrUpdate(bannerPlacerRecord);
    }

    /**
     * Registers to the relevant {@link Battle} that a {@link CellUnderAttack} was won by the attacker.
     * @param c the {@link CellUnderAttack} in question
     * @return whether the victory of this {@link CellUnderAttack} resulted in the end of the battle due to home block capturing.
     */
    public boolean registerAttackWon(CellUnderAttack c) {

        WorldCoord wc = new WorldCoord(c.getWorldName(), c.getX(), c.getZ());
        Battle battle = BannerWarAPI.getBattleAt(wc);

        if (battle == null) {
            PLUGIN.getLogger().warning("The flag placed by " + c.getNameOfFlagOwner() + " is flagging during a null battle!");
            return false;
        }

        WAYPOINT_MANAGER.deleteWaypoint(c.getNameOfFlagOwner());

        if (battle.getHomeBlockCoords().equals(wc)) {
            if (battle.isFlagging()) {
                FlagWar.recordFinalFlagSuccess(c);
                FlagWar.recordBattleMapClaim(battle, wc, c.getNameOfFlagOwner(), false);
            }
            battle.loseDefense(); // check if this code works, if not, bring it back.
            return true;
        }

        else {
            battle.removeFlag(c.getNameOfFlagOwner());
            return false;
        }
    }

    /**
     * Registers to the relevant {@link Battle} that a {@link CellUnderAttack} was lost by the attacker.
     * @param c the {@link CellUnderAttack} in question
     */
    public void registerAttackLost(Cell c) {

        TownBlock tb = TownyAPI.getInstance().getTownBlock(new WorldCoord(c.getWorldName(), c.getX(), c.getZ()));

        Battle battle = BannerWarAPI.getBattleAt(tb);
        if (battle == null) {
            PLUGIN.getLogger().warning("The flag" + c.getX() + "-" + c.getZ() + " is flagging during a null battle!");
            return;
        }

        String flagOwner = c.getAttackData().getNameOfFlagOwner();
        battle.removeFlag(flagOwner);
        WAYPOINT_MANAGER.deleteWaypoint(flagOwner);
    }

    /**
     * Registers to the relevant {@link Battle} that a {@link CellUnderAttack} has been started by the attacker.
     * @param flagBase the flag base block of the new cell
     * @param nameOfFlagOwner the name of the player who placed the flag
     */
    public void registerAttackStarted(String nameOfFlagOwner, Block flagBase) {

        Battle battle = BannerWarAPI.getBattleAt(TownyAPI.getInstance().getTownBlock(flagBase.getLocation()));
        if (battle == null) {
            PLUGIN.getLogger().warning("The flag placed by " + nameOfFlagOwner + " is flagging during a null battle!");
            return;
        }

        var cells = FlagWar.getCellsUnderAttackByPlayer(nameOfFlagOwner);
        if (!cells.isEmpty())
            WAYPOINT_MANAGER.createWaypoint(cells.get(0));

        battle.addFlag(nameOfFlagOwner);
    }
}
