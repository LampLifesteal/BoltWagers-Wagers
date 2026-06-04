package com.izaz.boltwagers.wagers.utils;

import com.izaz.boltwagers.wagers.BoltWagersWagers;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;

public class MessageConfig {

    private final BoltWagersWagers plugin;
    private FileConfiguration config;
    private File file;

    public MessageConfig(BoltWagersWagers plugin) {
        this.plugin = plugin;
        load();
    }

    public void load() {
        file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            file.getParentFile().mkdirs();
            plugin.saveResource("messages.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
    }

    public String get(String path) {
        return config.getString(path, "&cMessage missing: " + path);
    }
}
