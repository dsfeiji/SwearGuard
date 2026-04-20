package com.example.swearguard.skill;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class DeathListener implements Listener {
    private final DeathStateManager deathStateManager;

    public DeathListener(DeathStateManager deathStateManager) {
        this.deathStateManager = deathStateManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerLethalDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }

        if (deathStateManager.isInDeathState(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }

        double finalDamage = event.getFinalDamage();
        if (finalDamage <= 0) {
            return;
        }
        if (player.getHealth() - finalDamage > 0) {
            return;
        }

        boolean convertedToDowned = deathStateManager.enterDownedState(player, player.getLocation());
        if (convertedToDowned) {
            event.setCancelled(true);
            player.setVelocity(player.getVelocity().zero());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDownedPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!deathStateManager.isInDeathState(player.getUniqueId())) {
            return;
        }

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }

        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) {
            return;
        }

        Location locked = from.clone();
        locked.setYaw(to.getYaw());
        locked.setPitch(to.getPitch());
        event.setTo(locked);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        deathStateManager.removeDeathState(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (deathStateManager.consumeSuppressDropsOnNextDeath(event.getEntity().getUniqueId())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
            event.setKeepInventory(false);
            event.getEntity().sendMessage("§c团灭惩罚：物品已直接消失。");
        }
        deathStateManager.removeDeathState(event.getEntity().getUniqueId());
    }
}
