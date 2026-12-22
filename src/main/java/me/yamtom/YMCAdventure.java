package me.yamtom;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class YMCAdventure extends JavaPlugin {
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendMessage("YMC Adventure v" + getDescription().getVersion());
        sender.sendMessage("Карта світу: https://ymc.dynmap.me");
        return true;
    }
}
