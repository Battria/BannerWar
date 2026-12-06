package io.github.townyadvanced.flagwar.battle_maps;

import org.bukkit.configuration.ConfigurationSection;

record MapSettings(int size, int delay, String address, int background, int capture, int reclaim, int kill,
                   int text, int highlight, int shadow, int addressStart, int addressEnd) {
    static MapSettings read(ConfigurationSection config) {
        if (config == null) return defaults();
        MapSettings defaults = defaults();
        return new MapSettings(
            range(config.getInt("image_size", defaults.size), 128, 1024, defaults.size),
            (range(config.getInt("frame_time_ms", defaults.delay * 10), 10, 655350, defaults.delay * 10) + 5) / 10,
            config.getString("server_ip", defaults.address),
            color(config, "background", defaults.background), color(config, "capture", defaults.capture),
            color(config, "reclaim", defaults.reclaim), color(config, "kill", defaults.kill),
            color(config, "text", defaults.text), color(config, "highlight", defaults.highlight),
            color(config, "shadow", defaults.shadow), color(config, "server_ip_start", defaults.addressStart),
            color(config, "server_ip_end", defaults.addressEnd));
    }

    static MapSettings defaults() {
        return new MapSettings(360, 200, "battria.net", 0x201A20, 0xFF5555, 0x559BFF, 0xFFFFFF,
            0xE2E2E2, 0xCD2686, 0x1F0918, 0xCD2686, 0x9F2E72);
    }

    static int rgb(String value) {
        if (value == null || !value.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Expected #RRGGBB");
        return Integer.parseInt(value.substring(1), 16);
    }

    private static int color(ConfigurationSection config, String key, int fallback) {
        try { return rgb(config.getString("colors." + key)); }
        catch (IllegalArgumentException e) { return fallback; }
    }

    private static int range(int value, int min, int max, int fallback) {
        return value >= min && value <= max ? value : fallback;
    }
}
