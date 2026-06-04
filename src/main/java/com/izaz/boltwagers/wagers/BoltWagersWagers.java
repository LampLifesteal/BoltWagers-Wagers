package com.izaz.boltwagers.wagers;

import com.izaz.boltwagers.wagers.commands.WagerCommand;
import com.izaz.boltwagers.wagers.managers.MatchManager;
import com.izaz.boltwagers.wagers.managers.RedisManager;
import com.izaz.boltwagers.wagers.utils.BungeeUtil;
import com.izaz.boltwagers.wagers.utils.MessageConfig;
import org.bukkit.plugin.java.JavaPlugin;

public class BoltWagersWagers extends JavaPlugin {

    private static BoltWagersWagers instance;
    private RedisManager redisManager;
    private MatchManager matchManager;
    private BungeeUtil bungeeUtil;
    private MessageConfig messageConfig;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();

        messageConfig = new MessageConfig(this);
        redisManager = new RedisManager(this);
        matchManager = new MatchManager(this);
        bungeeUtil = new BungeeUtil(this);

        new WagerCommand(this);

        getLogger().info("BoltWagers-Wagers has been enabled!");
    }

    @Override
    public void onDisable() {
        if (redisManager != null) {
            redisManager.disconnect();
        }
        getLogger().info("BoltWagers-Wagers has been disabled!");
    }

    public static BoltWagersWagers getInstance() {
        return instance;
    }

    public RedisManager getRedisManager() {
        return redisManager;
    }

    public MatchManager getMatchManager() {
        return matchManager;
    }

    public BungeeUtil getBungeeUtil() {
        return bungeeUtil;
    }

    public MessageConfig getMessageConfig() {
        return messageConfig;
    }
}
