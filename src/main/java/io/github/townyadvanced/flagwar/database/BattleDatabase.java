package io.github.townyadvanced.flagwar.database;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Town;
import io.github.townyadvanced.flagwar.objects.BannerPlacerRecord;
import io.github.townyadvanced.flagwar.objects.BattleRecord;
import io.github.townyadvanced.flagwar.objects.BattleStage;
import io.github.townyadvanced.flagwar.util.BattleUtil;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class BattleDatabase {

    // Stage changes must reach storage in submission order, especially before world restoration.
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "BannerWar-BattleStorage");
        thread.setDaemon(true);
        return thread;
    });

    private static final String BATTLE_COLUMNS = " (ContestedTown, Attacker, Defender, HomeX, HomeZ, StageStartTime, "
        + "CityState, Stage, World, TownBlocks, InitialMayor, Spawn, OutpostSpawns, BannerPlacer, SnapshotId, RegenerationSkipped)";

    /** Holds the name of the battle table. */
    private static final String BATTLE_TABLE = "Battle";

    /** Holds the name of the banner placer table. */
    private static final String BANNER_PLACER_TABLE = "BannerPlacer";

    // Loaded before listener registration so recovery can look up dates without database I/O.
    private final Map<UUID, Long> lastOffensiveDays = new ConcurrentHashMap<>();
    private final Map<WearinessOwner, Long> wearinessStartDays = new ConcurrentHashMap<>();

    private record WearinessOwner(UUID id, boolean nation) {}

    /** Holds the {@link DatabaseManager} instance. */
    private final DatabaseManager MANAGER;

    /** Holds the {@link Logger} of this class. */
    private final Logger LOGGER;

    public BattleDatabase(Logger logger, DatabaseManager manager) {
        this.MANAGER = manager;
        this.LOGGER = logger;
    }

    public CompletableFuture<Collection<BattleRecord>> getBattles() {
        return CompletableFuture.supplyAsync(() -> {
            Collection<BattleRecord> battles = new ArrayList<>();
            String query = "SELECT * FROM " + BATTLE_TABLE;
            try (PreparedStatement ps = MANAGER.getConnection().prepareStatement(query)) {
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        battles.add(new BattleRecord(
                            rs.getString("ContestedTown"),
                            rs.getString("Attacker"),
                            rs.getString("Defender"),
                            rs.getInt("HomeX"),
                            rs.getInt("HomeZ"),
                            rs.getLong("StageStartTime"),
                            rs.getBoolean("CityState"),
                            BattleStage.valueOf(rs.getString("Stage")),
                            UUID.fromString(rs.getString("World")),
                            BattleUtil.toWorldCoords(rs.getString("World"), rs.getString("TownBlocks")),
                            UUID.fromString(rs.getString("InitialMayor")),
                            BattleUtil.toLocation(rs.getString("Spawn")),
                            BattleUtil.toLocations(rs.getString("OutpostSpawns")),
                            TownyAPI.getInstance().getResident(rs.getString("BannerPlacer")),
                            rs.getString("SnapshotId") == null ? null : UUID.fromString(rs.getString("SnapshotId")),
                            rs.getBoolean("RegenerationSkipped")
                        ));
                    }
                    return battles;
                }
            } catch (SQLException e) {
                LOGGER.severe(e.getMessage());
                return new ArrayList<>();
            }
        }, executor);
    }

    public CompletableFuture<Void> insertBattle(BattleRecord r) {
        return CompletableFuture.runAsync(() -> {
            String query = "INSERT INTO " + BATTLE_TABLE + BATTLE_COLUMNS + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (PreparedStatement ps = MANAGER.getConnection().prepareStatement(query)) {

                ps.setString(1, r.contestedTown());
                ps.setString(2, r.attacker());
                ps.setString(3, r.defender());
                ps.setInt(4, r.homeX());
                ps.setInt(5, r.homeZ());
                ps.setLong(6, r.stageStartTime());
                ps.setBoolean(7, r.isCityState());
                ps.setString(8, r.stage().name());
                ps.setString(9, r.worldID().toString());
                ps.setString(10, BattleUtil.fromWorldCoords(r.townBlocksCoords()));
                ps.setString(11, r.initialMayorID().toString());
                ps.setString(12, BattleUtil.fromLocation(r.spawn()));
                ps.setString(13, BattleUtil.fromLocations(r.outpostSpawns()));
                ps.setString(14, r.bannerPlacer().getName());
                ps.setString(15, r.snapshotId() == null ? null : r.snapshotId().toString());
                ps.setBoolean(16, r.regenerationSkipped());

                ps.executeUpdate();

            } catch (SQLException e) {
                LOGGER.severe(e.getMessage());
            }
        }, executor);
    }

    @CanIgnoreReturnValue
    public CompletableFuture<Void> insertOrUpdate(BattleRecord r) {
        return CompletableFuture.runAsync(() -> {
            String query = "INSERT OR REPLACE INTO " + BATTLE_TABLE + BATTLE_COLUMNS + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (PreparedStatement ps = MANAGER.getConnection().prepareStatement(query)) {

                ps.setString(1, r.contestedTown());
                ps.setString(2, r.attacker());
                ps.setString(3, r.defender());
                ps.setInt(4, r.homeX());
                ps.setInt(5, r.homeZ());
                ps.setLong(6, r.stageStartTime());
                ps.setBoolean(7, r.isCityState());
                ps.setString(8, r.stage().name());
                ps.setString(9, r.worldID().toString());
                ps.setString(10, BattleUtil.fromWorldCoords(r.townBlocksCoords()));
                ps.setString(11, r.initialMayorID().toString());
                ps.setString(12, BattleUtil.fromLocation(r.spawn()));
                ps.setString(13, BattleUtil.fromLocations(r.outpostSpawns()));
                ps.setString(14, r.bannerPlacer().getName());
                ps.setString(15, r.snapshotId() == null ? null : r.snapshotId().toString());
                ps.setBoolean(16, r.regenerationSkipped());

                if (ps.executeUpdate() <= 0)
                    throw new SQLException("Failed to add battle " + r.contestedTown() + " to database!");

            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, executor);
    }

    public CompletableFuture<Void> deleteBattle(String contestedTown) {
        return CompletableFuture.runAsync(() -> {
            String query = "DELETE FROM " + BATTLE_TABLE + " WHERE ContestedTown = ?";
            try(PreparedStatement ps = MANAGER.getConnection().prepareStatement(query)) {
                ps.setString(1, contestedTown);
                ps.executeUpdate();
            }
            catch(SQLException e) {
                LOGGER.severe(e.getMessage());
            }
        }, executor);
    }

    /** Drain only database writes; these jobs never wait for the server scheduler. */
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS))
                LOGGER.warning("Battle storage did not finish within five seconds during shutdown");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public CompletableFuture<Void> reset() {
        return CompletableFuture.runAsync(() -> {
            String query = "DELETE FROM  " + BATTLE_TABLE;
            try (PreparedStatement ps = MANAGER.getConnection().prepareStatement(query)) {
                ps.executeUpdate();
            } catch (SQLException e) {
                LOGGER.severe(e.getMessage());
            }
        }, executor);
    }

    public CompletableFuture<Void> loadWearinessHistory() {
        return CompletableFuture.runAsync(() -> {
            try (Statement statement = MANAGER.getConnection().createStatement()) {
                try (ResultSet rows = statement.executeQuery("SELECT Town, AttackDay FROM " + BANNER_PLACER_TABLE)) {
                    while (rows.next())
                        lastOffensiveDays.put(UUID.fromString(rows.getString("Town")), rows.getLong("AttackDay"));
                }
                try (ResultSet rows = statement.executeQuery("SELECT Owner, IsNation, StartDay FROM WearinessStart")) {
                    while (rows.next()) {
                        var owner = new WearinessOwner(UUID.fromString(rows.getString("Owner")), rows.getBoolean("IsNation"));
                        wearinessStartDays.put(owner, rows.getLong("StartDay"));
                    }
                }
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    public Long getLastOffensiveDay(UUID townId) {
        return lastOffensiveDays.get(townId);
    }

    public long getOrRecordWearinessStart(Town town, long day) {
        return getOrRecordWearinessStart(new WearinessOwner(town.getUUID(), false), day);
    }

    public long getOrRecordWearinessStart(Nation nation, long day) {
        return getOrRecordWearinessStart(new WearinessOwner(nation.getUUID(), true), day);
    }

    private long getOrRecordWearinessStart(WearinessOwner owner, long day) {
        Long recordedDay = wearinessStartDays.putIfAbsent(owner, day);
        if (recordedDay != null) return recordedDay;

        executor.execute(() -> {
            String query = "INSERT OR IGNORE INTO WearinessStart (Owner, IsNation, StartDay) VALUES (?, ?, ?)";
            try (PreparedStatement statement = MANAGER.getConnection().prepareStatement(query)) {
                statement.setString(1, owner.id().toString());
                statement.setBoolean(2, owner.nation());
                statement.setLong(3, day);
                statement.executeUpdate();
            } catch (SQLException e) {
                LOGGER.log(Level.SEVERE, "Could not save weariness start day for " + owner.id(), e);
            }
        });
        return day;
    }

    public CompletableFuture<Void> insertOrUpdate(BannerPlacerRecord r) {
        UUID townId = r.town().getUUID();
        lastOffensiveDays.put(townId, r.dayOfAttack());
        return CompletableFuture.runAsync(() -> {
            String query = "INSERT OR REPLACE INTO " + BANNER_PLACER_TABLE + " VALUES(?,?)";
            try (PreparedStatement ps = MANAGER.getConnection().prepareStatement(query)) {

                ps.setString(1, townId.toString());
                ps.setLong(2, r.dayOfAttack());

                if (ps.executeUpdate() <= 0)
                    LOGGER.warning("Failed to add battle " + r.town().getName() + " to database!");

            } catch (SQLException e) {
                LOGGER.severe(e.getMessage());
            }
        }, executor);
    }
}
