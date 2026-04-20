package com.example.swearguard.skill;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

public class KillTrackingListener implements Listener {
    private final SkillActivationService skillService;

    public KillTrackingListener(SkillActivationService skillService) {
        this.skillService = skillService;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity().getKiller() instanceof Player killer)) {
            return;
        }

        // 检查是否是敌对生物
        if (!isHostileMob(event.getEntity().getType())) {
            return;
        }

        skillService.onPlayerKill(killer);
    }

    private boolean isHostileMob(org.bukkit.entity.EntityType type) {
        return switch (type) {
            // 主世界敌对生物
            case ZOMBIE, SKELETON, SPIDER, CAVE_SPIDER, CREEPER, ENDERMAN, WITCH,
                 PHANTOM, HUSK, STRAY, DROWNED, ZOMBIE_VILLAGER, ZOMBIFIED_PIGLIN,
                 PIGLIN, PIGLIN_BRUTE, HOGLIN, ZOGLIN,
                 // 下界敌对生物
                 BLAZE, GHAST, MAGMA_CUBE, WITHER_SKELETON,
                 // 末地敌对生物
                 SHULKER, ENDERMITE,
                 // 水下敌对生物
                 GUARDIAN, ELDER_GUARDIAN,
                 // 凋零
                 WITHER,
                 // 末影龙
                 ENDER_DRAGON,
                 // 史莱姆
                 SLIME -> true;
            default -> false;
        };
    }
}
