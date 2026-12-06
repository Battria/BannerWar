package io.github.townyadvanced.flagwar.battle_maps;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

record TerrainPalette(Map<String, Integer> blocks, int fallback, Set<String> waterBlocks) {
    static final String RESOURCE = "battle-maps/palette.yml";
    static final int TRANSPARENT = -1;

    static TerrainPalette load(Plugin plugin) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        var file = plugin.getDataFolder().toPath().resolve(RESOURCE);
        if (Files.isRegularFile(file)) {
            yaml.load(file.toFile());
        } else {
            try (var reader = new InputStreamReader(Objects.requireNonNull(plugin.getResource(RESOURCE)), StandardCharsets.UTF_8)) {
                yaml.load(reader);
            }
        }
        Map<String, Integer> blocks = new HashMap<>();
        var groups = yaml.getConfigurationSection("base_colors");
        if (groups == null) throw new IllegalArgumentException("Missing base_colors in " + RESOURCE);
        for (String group : groups.getKeys(false)) {
            int color = MapSettings.rgb(groups.getString(group + ".color"));
            for (String block : groups.getStringList(group + ".blocks")) blocks.put(block, color);
        }
        for (String block : yaml.getStringList("transparent")) blocks.put(block, TRANSPARENT);
        var overrides = yaml.getConfigurationSection("overrides");
        if (overrides != null) for (String block : overrides.getKeys(false)) {
            String value = overrides.getString(block);
            blocks.put(block, "transparent".equals(value) ? TRANSPARENT : MapSettings.rgb(value));
        }
        return new TerrainPalette(Map.copyOf(blocks), MapSettings.rgb(yaml.getString("fallback")),
            Set.copyOf(groups.getStringList("water.blocks")));
    }

    int color(String block) { return blocks.getOrDefault(block, fallback); }

    boolean isWater(String block) { return waterBlocks.contains(block); }
}
