package io.github.townyadvanced.flagwar.util;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownyUniverse;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.config.BannerWarConfig;
import io.github.townyadvanced.flagwar.database.BattleDatabase;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.flintstqne.townyCivics.CivTech.CivTech;
import org.flintstqne.townyCivics.CivTech.CivTechRarity;
import org.flintstqne.townyCivics.CivTech.CivTechType;
import org.flintstqne.townyCivics.UpkeepAPI.UpkeepAPI;
import org.flintstqne.townyCivics.api.TownyCivicsAPI;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.regex.Pattern;

public final class CivicsUtil {

    private CivicsUtil() {}

    /** Holds the {@link TownyCivicsAPI} that this class interacts with. */
    private static TownyCivicsAPI api;
    private static UpkeepAPI upkeep;
    private static BattleDatabase battleDatabase;

    /** Holds the {@link Plugin} instance. */
    public static final Plugin PLUGIN = FlagWar.getInstance();

    /** Holds the ID of the name of the war weariness upkeep modifier. */
    public static final String WEARINESS = "War Weariness";

    private static final Pattern LEGACY_WEARINESS = Pattern.compile("War Weariness \\(-?\\p{Nd}+%\\)");

    /** Holds the ID of the Caesar cipher {@link CivTech}. */
    public static final String CAESAR_CIPHER = "bannerwar_caesar_cipher";

    /** Holds the ID of the attrition doctrine {@link CivTech}. */
    public static final String ATTRITION_DOCTRINE = "bannerwar_attrition_doctrine";

    /** Holds the ID of the war economy {@link CivTech}. */
    public static final String WAR_ECONOMY = "bannerwar_war_economy";

    /** Holds the ID of the infernal war flags {@link CivTech}. */
    public static final String INFERNAL_WARFLAGS = "bannerwar_infernal_warflags";

    /** Registers the {@link CivTech}s related to BannerWar. */
    public static void registerCivTechs() {

        api.registerCivTech(
            ATTRITION_DOCTRINE, "Attrition Doctrine",
            "Doctrine which delays your enemies' advance into your town. The attacker's flag life is extended by 10 seconds.", CivTechType.WAR, CivTechRarity.RARE);

        api.registerCivTech(
            CAESAR_CIPHER, "Caesar Cipher",
            "Encryption techniques to prevent the enemy from discovering your flag as quickly.", CivTechType.WAR, CivTechRarity.UNCOMMON);

        api.registerCivTech(
            WAR_ECONOMY, "War Economy",
            "Economic theory on wartime economies.", CivTechType.WAR, CivTechRarity.RARE);

        api.registerCivTech(
            INFERNAL_WARFLAGS, "Infernal War Flags",
            "Imbue your war flag with ancient netherite to significantly harden its second life.", CivTechType.WAR, CivTechRarity.EPIC);
    }

    /** Unregisters the {@link CivTech}s related to BannerWar. */
    public static void unRegisterCivTechs() {
        if (api == null) return;

        api.unregisterCivTech(ATTRITION_DOCTRINE);
        api.unregisterCivTech(WAR_ECONOMY);
        api.unregisterCivTech(INFERNAL_WARFLAGS);
        api.unregisterCivTech(CAESAR_CIPHER);
    }

    public static void init(BattleDatabase database) {
        battleDatabase = database;
        upkeep = UpkeepAPI.getInstance();
        migrateWeariness(TownyUniverse.getInstance(), BannerWarConfig.getCurrentTownyDay());
        api = TownyCivicsAPI.getInstance();
        registerCivTechs();
    }

    private static void migrateWeariness(TownyUniverse universe, long day) {
        for (Town town : universe.getTowns()) {
            double amount = migrateWeariness(upkeep.getUpkeepModifiers(town),
                value -> upkeep.addUpkeepModifier(town, WEARINESS, value),
                name -> upkeep.removeUpkeepModifier(town, name));
            if (amount > 0) battleDatabase.getOrRecordWearinessStart(town, day);
        }
        for (Nation nation : universe.getNations()) {
            double amount = migrateWeariness(upkeep.getNationUpkeepModifiers(nation),
                value -> upkeep.addNationUpkeepModifier(nation, WEARINESS, value),
                name -> upkeep.removeNationUpkeepModifier(nation, name));
            if (amount > 0) battleDatabase.getOrRecordWearinessStart(nation, day);
        }
    }

    private static double migrateWeariness(Map<String, Double> modifiers, DoubleConsumer store, Consumer<String> remove) {
        var legacy = modifiers.keySet().stream().filter(LEGACY_WEARINESS.asMatchPredicate()).toList();
        Double amount = modifiers.get(WEARINESS);
        if (amount == null) {
            amount = legacy.stream().mapToDouble(modifiers::get).sum();
            if (amount > 0) store.accept(amount);
        }
        // An existing stable key already includes the legacy balance if cleanup was interrupted.
        legacy.forEach(remove);
        return amount;
    }

    /**
     * Returns whether the specified {@link CivTech} is present for this {@link Resident}'s self, town or nation.
     *
     * @param ID the ID of the {@link CivTech}
     * @param r  the {@link Resident} in question
     */
    public static boolean isTechPresent(String ID, Resident r) {
        if ( r == null || r.getPlayer() == null || r.getTownOrNull() == null) return false;

        return api.isCivTechActive(r.getPlayer(), ID) || api.isCivTechActiveForTown(r.getTownOrNull(), ID);
    }

    /**
     * Returns whether the specified {@link CivTech} is present for this {@link Player}'s {@link Resident}'s self, town or nation.
     *
     * @param ID the ID of the {@link CivTech}
     * @param p  the {@link Player} in question
     */
    public static boolean isTechPresent(String ID, Player p) {
        return isTechPresent(ID, TownyAPI.getInstance().getResident(p.getUniqueId()));
    }

    /**
     * Returns whether the specified {@link CivTech} is present for this {@link Resident}'s self, town or nation.
     *
     * @param ID   the ID of the {@link CivTech}
     * @param name the name of the {@link Resident} in question
     */
    public static boolean isTechPresent(String ID, String name) {
        return isTechPresent(ID, TownyAPI.getInstance().getResident(name));
    }

    public static boolean isAutocracy(Nation nation) {
        return nation != null && api.isAutocracy(nation);
    }

    public static boolean isFederation(Nation nation) {
        return nation != null && api.isFederation(nation);
    }

    public static void increaseWeariness(Town town, double d) {
        changeTownWeariness(town, d);
    }

    public static void increaseWeariness(Resident resident, double d) {

        if (resident == null || resident.getTownOrNull() == null || resident.getTownOrNull().getNationOrNull() == null) {
            PLUGIN.getLogger().warning("Cannot increase weariness by " + d + " because their town or nation is null!");
            return;
        }

        double decimalDecrease = BannerWarConfig.getWarEconomyDecrease() / 100d;
        if (isTechPresent(WAR_ECONOMY, resident)) d = d * decimalDecrease;

        Town town = resident.getTownOrNull();
        Nation nation = town.getNationOrNull();

        if (api.isFederation(nation)) increaseWeariness(town, d);
        else increaseWeariness(nation, d);
    }

    public static void decreaseWeariness(Resident resident, double d) {
        if (resident == null || resident.getTownOrNull() == null || resident.getTownOrNull().getNationOrNull() == null) {
            PLUGIN.getLogger().warning("Cannot decrease weariness by " + d + " because their town or nation is null!");
            return;
        }

        Town town = resident.getTownOrNull();
        Nation nation = town.getNationOrNull();

        if (api.isFederation(nation)) decreaseWeariness(town, d);
        else decreaseWeariness(nation, d);
    }

    public static void decreaseWeariness(Town town, double d) {
        changeTownWeariness(town, -d);
    }

    public static void increaseWeariness(Nation nation, double d) {
        changeNationWeariness(nation, d);
    }

    public static void decreaseWeariness(Nation nation, double d) {
        changeNationWeariness(nation, -d);
    }

    public static double getWeariness(Town town) {
        return town == null ? 0 : upkeep.getModifier(town, WEARINESS);
    }

    public static double getWeariness(Nation nation) {
        return nation == null ? 0 : upkeep.getNationModifier(nation, WEARINESS);
    }

    public static double getWearinessAsPercentage(Town town) {
        return getWeariness(town) / BannerWarConfig.getBaseWearinessValue();
    }

    public static double getWearinessAsPercentage(Nation nation) {
        return getWeariness(nation) / BannerWarConfig.getBaseWearinessValue();
    }

    private static void changeTownWeariness(Town town, double points) {
        double amount = points * BannerWarConfig.getBaseWearinessValue();
        if (town == null) {
            PLUGIN.getLogger().warning("Cannot change weariness by " + amount + " because town is null!");
            return;
        }

        if (amount > 0 && upkeep.incrementModifier(town, WEARINESS, amount) > 0)
            battleDatabase.getOrRecordWearinessStart(town, BannerWarConfig.getCurrentTownyDay());
        else if (amount < 0)
            upkeep.decrementModifier(town, WEARINESS, -amount);
    }

    private static void changeNationWeariness(Nation nation, double points) {
        double amount = points * BannerWarConfig.getBaseWearinessValue();
        if (nation == null) {
            PLUGIN.getLogger().warning("Cannot change weariness by " + amount + " because nation is null!");
            return;
        }

        if (amount > 0 && upkeep.incrementNationModifier(nation, WEARINESS, amount) > 0)
            battleDatabase.getOrRecordWearinessStart(nation, BannerWarConfig.getCurrentTownyDay());
        else if (amount < 0)
            upkeep.decrementNationModifier(nation, WEARINESS, -amount);
    }
}
