package me.yamtom.ymcadventure.core;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Нативний замінник скрипту {@code adventure_welcome.sk}: сезонні привітання,
 * повідомлення входу/виходу, MOTD та команда {@code /welcome [first]}.
 */
public final class WelcomeListener implements Listener, CommandExecutor {

    private static final ZoneId KYIV_ZONE = ZoneId.of("Europe/Kyiv");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final JavaPlugin plugin;
    private final String mapUrl;

    public WelcomeListener(JavaPlugin plugin, String mapUrl) {
        this.plugin = plugin;
        this.mapUrl = (mapUrl == null || mapUrl.isBlank()) ? "https://ymc.dynmap.me" : mapUrl;
    }

    public static int dateKey(LocalDate date) {
        return date.getYear() * 10000 + date.getMonthValue() * 100 + date.getDayOfMonth();
    }

    public static String seasonHeader(LocalDate date) {
        int d = dateKey(date);
        if (d < 20261225) return "&e&lПролог";
        if (d <= 20270228) return "&6&lСезон I";
        if (d >= 20270301 && d <= 20270531) return "&a&lСезон II";
        if (d >= 20270601 && d <= 20270831) return "&b&lСезон III";
        if (d >= 20270901 && d <= 20271130) return "&d&lСезон IV";
        if (d >= 20271201 && d <= 20271231) return "&f&lСезон V";
        return "&6&lYMC Adventure";
    }

    public static String seasonName(LocalDate date) {
        int d = dateKey(date);
        if (d <= 20270228) return "&6The First Hearth";
        if (d >= 20270301 && d <= 20270531) return "&aThe Roads of Spring";
        if (d >= 20270601 && d <= 20270831) return "&bBeyond the Horizon";
        if (d >= 20270901 && d <= 20271130) return "&dThe Forgotten Kingdoms";
        if (d >= 20271201 && d <= 20271231) return "&fThe Longest Night";
        return "&eAdventure SMP";
    }

    private static Component c(String legacy) {
        return LEGACY.deserialize(legacy);
    }

    public void sendWelcome(Player player, boolean isFirst) {
        LocalDate today = LocalDate.now(KYIV_ZONE);
        int d = dateKey(today);
        String header = seasonHeader(today);
        String name = seasonName(today);

        if (isFirst) {
            Title.Times times = Title.Times.times(
                    Duration.ofMillis(750), Duration.ofMillis(5000), Duration.ofMillis(1250));
            player.showTitle(Title.title(c("&6&lYMC Adventure"), c(name), times));
            player.sendActionBar(c(header + " &8· &7Ласкаво просимо, &e" + player.getName() + "&7!"));
            player.playSound(player.getLocation(), "block.note_block.chime", SoundCategory.MASTER, 0.7f, 1.0f);

            player.sendMessage(Component.empty());
            player.sendMessage(c("&8&m--------------------------------------------"));
            player.sendMessage(c("  &6✦ &fЛаскаво просимо вперше на &6&lYMC Adventure&f, &e" + player.getName() + "&f!"));
            if (d >= 20261225 && d <= 20270228) {
                player.sendMessage(c("  &fЗараз триває сезон: &6&lThe First Hearth &7(25.12.2026 – 28.02.2027)"));
                player.sendMessage(c("  &7Час перших вогнищ, виживання, таборування та експедицій."));
                player.sendMessage(c("  &7Уся здобич у скринях структур — індивідуальна (Lootr)."));
            } else if (d < 20261225) {
                player.sendMessage(c("  &7Сезон &6&lI. The First Hearth &7стартує &e25.12.2026 &7(до 28.02.2027)!"));
                player.sendMessage(c("  &7Поки триває підготовка — освоюйте землі та готуйте перше вогнище."));
            } else {
                player.sendMessage(c("  &fПоточний сезон: " + header + " &8· " + name));
            }
            player.sendMessage(c("  &7Межа відкритого світу: &e2 000 × 2 000"));
            player.sendMessage(c("  &7Інтерактивна карта: &b" + mapUrl));
            player.sendMessage(c("&8&m--------------------------------------------"));
            player.sendMessage(Component.empty());
        } else {
            Title.Times times = Title.Times.times(
                    Duration.ofMillis(500), Duration.ofMillis(3000), Duration.ofMillis(1000));
            player.showTitle(Title.title(c(header), c(name), times));
            player.sendActionBar(c("&7З поверненням, &e" + player.getName() + "&7!"));
            player.playSound(player.getLocation(), "block.note_block.pling", SoundCategory.MASTER, 0.45f, 1.25f);

            player.sendMessage(Component.empty());
            player.sendMessage(c("&8[&6YMC&8] &fЗ поверненням, &e" + player.getName() + "&f!"));
            if (d >= 20261225 && d <= 20270228) {
                player.sendMessage(c("&7  Вогнище ще горить: триває &6The First Hearth &8(до 28.02.2027)&7."));
            } else if (d < 20261225) {
                player.sendMessage(c("&7  Скоро старт &6The First Hearth &8(25.12.2026 – 28.02.2027)&7."));
            } else {
                player.sendMessage(c("&7  Сезон: " + header + " &8· " + name));
            }
            player.sendMessage(c("&7  Карта світу: &b" + mapUrl));
            player.sendMessage(Component.empty());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        boolean isFirst = !player.hasPlayedBefore();
        if (isFirst) {
            event.joinMessage(c("&6✦ &e" + player.getName() + " &fвперше ступає на землі &6&lYMC Adventure&f!"));
        } else {
            event.joinMessage(c("&a+ &e" + player.getName() + " &7повернувся в експедицію."));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                sendWelcome(player, isFirst);
            }
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        event.quitMessage(c("&c- &7" + event.getPlayer().getName() + " покинув експедицію."));
    }

    @EventHandler
    public void onPing(ServerListPingEvent event) {
        event.motd(c("&6&lYMC Adventure SMP\n&eSeason I: &fThe First Hearth"));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Команда доступна лише гравцю.");
            return true;
        }
        boolean first = args.length > 0 && "first".equalsIgnoreCase(args[0]);
        sendWelcome(player, first);
        return true;
    }
}
