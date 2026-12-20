package io.github.townyadvanced.flagwar.config;

import com.palmergames.bukkit.util.Colors;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.objects.BattleStage;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

public class BannerWarConfig {

    private BannerWarConfig() {}

    /** {@link Plugin} instance, used internally. */
    private static final Plugin PLUGIN = FlagWar.getInstance();

    /** Holds an instance of FlagWar's logger. */
    private static final Logger LOGGER = PLUGIN.getLogger();

    public static long getCurrentTownyDay() {
        return PLUGIN.getConfig().getLong("universe.current_day");
    }

    public static void incrementTownyDay() {
        PLUGIN.getConfig().set("universe.current_day", getCurrentTownyDay() + 1);
        PLUGIN.saveConfig();
    }

    public static int getExtraFlagLives() {
        return PLUGIN.getConfig().getInt("flag_lives.count");
    }

    public static int getFlagLifeTimeIncrease() {
        return PLUGIN.getConfig().getInt("flag_lives.lifetime_increase");
    }

    public static int getCycleSpeedSeconds() {
        return PLUGIN.getConfig().getInt("clock.cycle_speed");
    }

    /** Maximum horizontal side; narrower batches can extend further vertically within the volume budget. */
    public static int getWorldEditBatchSize() {
        return Math.max(16, Math.min(128, PLUGIN.getConfig().getInt("worldedit.batch_size", 64)));
    }

    /** Defaults to the old cube's volume for configurations predating the explicit block budget. */
    public static long getWorldEditMaxBlocksPerBatch() {
        long side = getWorldEditBatchSize();
        return Math.max(4096L, Math.min(2_097_152L,
            PLUGIN.getConfig().getLong("worldedit.max_blocks_per_batch", side * side * side)));
    }

    /**
     * Returns the {@link Material} parsed from the string at the plugin's YAML configuration file.
     * @param dir the directory where the {@link Material} resides
     * @param defaultMat the default {@link Material} to be returned if the directory contains an empty string or null
     * @throws IllegalArgumentException the directory may contain a value that cannot be parsed to a {@link Material}.
     */
    private static Material getMaterial(String dir, Material defaultMat) throws IllegalArgumentException {
        String matString = PLUGIN.getConfig().getString(dir);

        if (matString == null || matString.isEmpty()) return defaultMat;

        return Material.valueOf(matString.toUpperCase(Locale.ROOT));
    }

    public static Material getFlagLifePaymentItem() {
        Material m;

        try {
            m = getMaterial("flag_lives.item_of_payment", Material.GOLD_INGOT);
        } catch (IllegalArgumentException e) {
            LOGGER.warning("Invalid item of payment material. Using gold ingot instead.");
            return Material.GOLD_INGOT;
        }

        return m;
    }

    public static Material getInfernalWarFlagMaterial() {
        Material m;

        try {
            m = getMaterial("civics.civtechs.infernal_warflags.material", Material.ANCIENT_DEBRIS);
        } catch (IllegalArgumentException e) {
            LOGGER.warning("Invalid infernal war flag material. Using ancient debris instead.");
            return Material.ANCIENT_DEBRIS;
        }

        return m;
    }

    public static int getCaesarCipherDelay() {
        return PLUGIN.getConfig().getInt("civics.civtechs.caesar_cipher.delay");
    }

    public static int getAttritionFlagLifeTimeIncrease() {
        return PLUGIN.getConfig().getInt("civics.civtechs.attrition_doctrine.lifetime_increase");
    }

    public static int getInfernalLifeTimeIncrease() {
        return PLUGIN.getConfig().getInt("civics.civtechs.infernal_warflags.lifetime_increase");
    }

    public static int getFlagLifePrice(int n) {
        int base = PLUGIN.getConfig().getInt("flag_lives.base_price");
        return (int) (base * Math.round(Math.pow(2, n))); // 2 ^ n is a bitwise operation, so use Math.pow().
    }

    /**
     * Returns the integer value at the specified directory path, where the root is the war weariness percentage values.
     * @param dir the specified directory path
     */
    private static int getFromWeariness(String dir) {
        return PLUGIN.getConfig().getInt("civics.war_weariness." + dir);
    }

    public static int getBaseWearinessValue() {
        return getFromWeariness("base_price");
    }

    public static int getFlagPlaceAttackerIncrease() {
        return getFromWeariness("flag_place.attacker_increase");
    }

    private static int getFlagDefendWeariness(String dir) {
        return getFromWeariness("flag_defend." + dir);
    }

    private static int getBattleDefenseWon(String dir) {
        return getFromWeariness("defense_won." + dir);
    }

    private static int getBattleDefenseLost(String dir) {
        return getFromWeariness("defense_lost." + dir);
    }

    public static int getFlagDefendAttackerWeariness() {
        return getFlagDefendWeariness("attacker_increase");
    }

    public static int getFlagDefendDefenderWeariness() {
        return getFlagDefendWeariness("defender_decrease");
    }

    public static int getFlagWinAttackerIncrease() {
        return getFromWeariness("flag_win.attacker_increase");
    }

    public static int getDefenseWonAttackerIncrease(boolean isAutocracy) {
        if (isAutocracy)
            return getBattleDefenseWon("attacker.autocracy_increase");

        else
            return getBattleDefenseWon("attacker.non_autocracy_increase");

    }

    public static int getDefenseWonDefenderDecrease(boolean isAutocracy) {
        if (isAutocracy)
            return getBattleDefenseWon("defender.autocracy_decrease");

        else
            return getBattleDefenseWon("defender.non_autocracy_decrease");

    }

    public static int getDefenseLostAttackerDecrease(boolean isAutocracy) {
        if (isAutocracy)
            return getBattleDefenseLost("attacker.autocracy_decrease");

        else
            return 0; // no set config values for non-autocracy decrease

    }

    public static int getDefenseLostDefenderIncrease(boolean isAutocracy) {
        if (isAutocracy)
            return getBattleDefenseLost("defender.autocracy_increase");

        else
            return getBattleDefenseLost("defender.non_autocracy_increase");

    }

    public static int getTownLeaveWearinessThreshold() {
        return getFromWeariness("town_leave_threshold");
    }

    public static int getNoRegenerationWearinessThreshold() {
        return PLUGIN.getConfig().getInt("civics.war_weariness.no_regeneration_threshold", 500);
    }

    public static int getNewDayWearinessDecrease() {
        return getFromWeariness("new_day.guaranteed_decrease");
    }

    public static int getInactiveWearinessDecrease() {
        return PLUGIN.getConfig().getInt("civics.war_weariness.new_day.inactive_decrease", 8);
    }

    public static int getWearinessInactivityDays() {
        return getFromWeariness("new_day.days_until_expired");
    }

    public static double getWarEconomyDecrease() {
        return PLUGIN.getConfig().getInt("civics.civtechs.war_economy.percentage_weariness_decrease");
    }

    public static double getTimeMultiplier(BattleStage stage) {
        double out = PLUGIN.getConfig().getDouble("battle.timing_multipliers." + stage.name().toLowerCase(Locale.ROOT));

        if (out <= 0) {
            LOGGER.warning("Configured multiplier " + out + " for battle stage " + stage.name() + " not suitable! Returning 1.0 instead.");
            return 1.0;
        }

        return out;
    }

    public static Material getInvincibilityMaterial() {
        Material m;

        try {
            m = getMaterial("flag_lives.invincibility_material", Material.BEDROCK);
        } catch (IllegalArgumentException e) {
            LOGGER.warning("Invalid invincible flag material. Using bedrock instead.");
            return Material.ANCIENT_DEBRIS;
        }

        return m;

    }

    public static long getInvincibilityDuration() {
        return PLUGIN.getConfig().getLong("flag_lives.invincibility_duration");
    }

    public static Duration getTimeUntilNoMoreLives() {
        return Duration.ofSeconds(PLUGIN.getConfig().getLong("flag_lives.time_until_no_more_lives"));
    }

    public static Set<Material> getBlacklistedMaterials() {

        String dir = "universe.blacklisted_materials";

        var raw = PLUGIN.getConfig().getStringList(dir);
        HashSet<Material> out = new HashSet<>();

        for (var element : raw) {
            Material mat = Material.matchMaterial(element.toUpperCase(Locale.ROOT));

            if (mat == null) {
                LOGGER.warning("Invalid blacklisted material: " + element + ". Please check your configuration file at '" + dir + "'.");
                continue;
            }
            out.add(mat);
        }


        return out;
    }

    public static ChatColor getBracketColor() {
        try {
            return ChatColor.valueOf(PLUGIN.getConfig().getString("universe.bracket_color").toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            PLUGIN.getLogger().warning("Could not find color for brackets! " + e.getMessage() + ". Will use DARK_PURPLE as a default.");
            return ChatColor.DARK_PURPLE;
        }
    }

    public static ChatColor getNameColor() {
        try {
            return ChatColor.valueOf(PLUGIN.getConfig().getString("universe.name_color").toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            PLUGIN.getLogger().warning("Could not find color for name! " + e.getMessage() + ". Will use YELLOW as a default.");
            return ChatColor.YELLOW;
        }
    }

    /** Prefix name color, supporting both legacy color names and #RRGGBB values. */
    public static String getNameColorCode() {
        String color = PLUGIN.getConfig().getString("universe.name_color", "#792A31");
        if (color.matches("#[0-9a-fA-F]{6}")) return Colors.translateColorCodes("&" + color);
        return getNameColor().toString();
    }

    public static String getBroadcasterName() {
        return PLUGIN.getConfig().getString("universe.prefix_name");
    }
}
