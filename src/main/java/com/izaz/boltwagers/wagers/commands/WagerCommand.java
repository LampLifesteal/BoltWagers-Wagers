package com.izaz.boltwagers.wagers.commands;

import com.izaz.boltwagers.wagers.BoltWagersWagers;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

public class WagerCommand implements CommandExecutor {

    private final BoltWagersWagers plugin;

    public WagerCommand(BoltWagersWagers plugin) {
        this.plugin = plugin;
        plugin.getCommand("wager").setExecutor(this);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("boltwagers.admin")) {
            sender.sendMessage(ChatColor.translateAlternateColorCodes('&', plugin.getMessageConfig().get("no-permission")));
            return true;
        }

        if (args.length == 1) {
            if (args[0].equalsIgnoreCase("reload")) {
                plugin.reloadConfig();
                sender.sendMessage(ChatColor.GREEN + "BoltWagers-Wagers config reloaded!");
                return true;
            } else if (args[0].equalsIgnoreCase("version")) {
                sender.sendMessage(ChatColor.AQUA + "BoltWagers-Wagers v" + plugin.getDescription().getVersion() + " by " + plugin.getDescription().getAuthors().get(0));
                return true;
            }
        }

        sender.sendMessage(ChatColor.AQUA + "Wagers Admin: /wager <reload|version>");
        return true;
    }
}
