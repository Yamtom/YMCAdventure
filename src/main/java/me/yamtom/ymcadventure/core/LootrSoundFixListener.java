package me.yamtom.ymcadventure.core;

import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

/**
 * Нативний замінник {@code lootr_sound_fix.sk}: повертає валідні ванільні звуки
 * відкриття/закриття скриням LootrPlugin 1.3.0 на Paper 26.3.
 */
public final class LootrSoundFixListener implements Listener {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    public static boolean isLootrTitle(String plainTitle) {
        return plainTitle != null && plainTitle.contains("Скриня зі здобиччю");
    }

    private static void playChestSound(Player player, String soundKey) {
        float pitch = 0.9f + ThreadLocalRandom.current().nextFloat() * 0.1f;
        player.playSound(player.getLocation(), soundKey, SoundCategory.BLOCKS, 0.5f, pitch);
    }

    @EventHandler
    public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player
                && isLootrTitle(PLAIN.serialize(event.getView().title()))) {
            playChestSound(player, "block.chest.open");
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player
                && isLootrTitle(PLAIN.serialize(event.getView().title()))) {
            playChestSound(player, "block.chest.close");
        }
    }
}
