package com.example.swearguard.skill;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class DeathStateManager {
    private static final long REVIVE_READY_DELAY_MS = 2_000L;
    private static final double DEFAULT_REVIVE_RANGE = 6.0D;

    private final JavaPlugin plugin;
    private final SkillActivationService skillService;
    private final Map<UUID, DeathInfo> deathStates = new ConcurrentHashMap<>();
    private final Set<UUID> suppressDropsOnNextDeath = ConcurrentHashMap.newKeySet();

    public DeathStateManager(JavaPlugin plugin, SkillActivationService skillService) {
        this.plugin = plugin;
        this.skillService = skillService;
    }

    public boolean isInDeathState(UUID playerId) {
        return deathStates.containsKey(playerId);
    }

    // Lethal damage is converted to "downed" state instead of death.
    public boolean enterDownedState(Player player, Location downedLocation) {
        UUID playerId = player.getUniqueId();
        if (isInDeathState(playerId)) {
            return true;
        }

        PlayerSkillProfile profile = skillService.getOrCreateProfile(playerId);
        if (!profile.canRespawn()) {
            player.sendMessage("§c你已用完复活次数，本次将正常死亡。");
            return false;
        }

        deathStates.put(playerId, new DeathInfo(downedLocation.clone(), System.currentTimeMillis()));

        player.setHealth(Math.max(1.0D, Math.min(player.getHealth(), 1.0D)));
        player.setFireTicks(0);
        player.setFallDistance(0F);
        applyDownedEffects(player);

        player.sendMessage("§c你已倒地，等待队友使用【复活】技能救援。");
        player.sendMessage("§7你不能自救，也不能移动。");
        plugin.getLogger().info("Player downed: " + player.getName() + " at " + formatLocation(downedLocation));

        if (areAllCombatPlayersDowned()) {
            triggerTeamWipeElimination();
        }
        return true;
    }

    public boolean tryReviveBySkill(Player rescuer, double range) {
        if (isInDeathState(rescuer.getUniqueId())) {
            rescuer.sendMessage("§c你当前处于倒地状态，无法施救。");
            return false;
        }

        double reviveRange = range > 0 ? range : DEFAULT_REVIVE_RANGE;
        Player target = findNearestDownedTeammate(rescuer, reviveRange);
        if (target == null) {
            rescuer.sendMessage("§e附近没有可救援的倒地队友。");
            return false;
        }
        return reviveTarget(rescuer, target);
    }

    private boolean reviveTarget(Player rescuer, Player target) {
        UUID targetId = target.getUniqueId();
        DeathInfo info = deathStates.get(targetId);
        if (info == null) {
            rescuer.sendMessage("§e目标不在倒地状态。");
            return false;
        }

        long elapsed = System.currentTimeMillis() - info.downedAtMs();
        if (elapsed < REVIVE_READY_DELAY_MS) {
            long waitMs = REVIVE_READY_DELAY_MS - elapsed;
            rescuer.sendMessage("§e目标刚倒地，请 " + ((waitMs + 999) / 1000) + " 秒后再救援。");
            return false;
        }

        PlayerSkillProfile profile = skillService.getOrCreateProfile(targetId);
        if (!profile.canRespawn()) {
            deathStates.remove(targetId);
            clearDownedEffects(target);
            rescuer.sendMessage("§c该玩家复活次数已耗尽，无法救援。");
            return false;
        }

        profile.incrementRespawnCount();
        int remainingRespawns = profile.getRemainingRespawns();

        Location reviveLocation = findSafeRespawnLocation(info.downedLocation());
        deathStates.remove(targetId);
        clearDownedEffects(target);
        target.teleport(reviveLocation);
        target.setHealth(Math.max(1.0D, Math.min(target.getMaxHealth(), 10.0D)));
        target.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100, 2, false, false, true));
        target.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 120, 0, false, false, true));

        rescuer.sendMessage("§a你成功救起了 " + target.getName() + "。");
        target.sendMessage("§a你被队友 " + rescuer.getName() + " 救起了。");
        target.sendMessage("§e剩余复活次数: §c" + remainingRespawns);
        plugin.getLogger().info("Player revived: target=" + target.getName() + ", by=" + rescuer.getName()
                + ", remainingRespawns=" + remainingRespawns);
        return true;
    }

    private Player findNearestDownedTeammate(Player rescuer, double range) {
        Player nearest = null;
        double nearestDistance = Double.MAX_VALUE;

        for (UUID targetId : deathStates.keySet()) {
            if (targetId.equals(rescuer.getUniqueId())) {
                continue;
            }

            Player target = Bukkit.getPlayer(targetId);
            if (target == null || !target.isOnline()) {
                continue;
            }
            if (!target.getWorld().equals(rescuer.getWorld())) {
                continue;
            }

            double distance = target.getLocation().distance(rescuer.getLocation());
            if (distance > range || distance >= nearestDistance) {
                continue;
            }

            nearestDistance = distance;
            nearest = target;
        }
        return nearest;
    }

    private boolean areAllCombatPlayersDowned() {
        var participants = Bukkit.getOnlinePlayers().stream()
                .filter(this::isCombatParticipant)
                .toList();
        if (participants.isEmpty()) {
            return false;
        }
        for (Player participant : participants) {
            if (!deathStates.containsKey(participant.getUniqueId())) {
                return false;
            }
        }
        return true;
    }

    private void triggerTeamWipeElimination() {
        var targets = Bukkit.getOnlinePlayers().stream()
                .filter(this::isCombatParticipant)
                .filter(player -> deathStates.containsKey(player.getUniqueId()))
                .collect(Collectors.toList());
        if (targets.isEmpty()) {
            return;
        }

        plugin.getLogger().warning("All combat players are downed. Triggering team wipe elimination for " + targets.size() + " players.");
        Bukkit.broadcastMessage("§4§l全队倒地，判定团灭！");

        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Player target : targets) {
                if (target == null || !target.isOnline()) {
                    continue;
                }
                deathStates.remove(target.getUniqueId());
                skillService.resetRespawnCount(target.getUniqueId());
                clearDownedEffects(target);
                suppressDropsOnNextDeath.add(target.getUniqueId());
                // Team wipe rule: all items are destroyed, not dropped.
                target.getInventory().clear();
                target.getInventory().setArmorContents(null);
                target.getInventory().setExtraContents(null);
                target.setLevel(0);
                target.setExp(0.0F);
                target.setTotalExperience(0);
                target.sendMessage("§4全队倒地，已判定为死亡。");
                if (!target.isDead()) {
                    target.setHealth(0.0D);
                }
            }
        });
    }

    private boolean isCombatParticipant(Player player) {
        GameMode gameMode = player.getGameMode();
        return gameMode == GameMode.SURVIVAL || gameMode == GameMode.ADVENTURE;
    }

    // Testing helper: allow a player to revive themselves when downed.
    public boolean forceReviveSelfForTesting(Player player) {
        UUID playerId = player.getUniqueId();
        DeathInfo info = deathStates.get(playerId);
        if (info == null) {
            player.sendMessage("§e你当前不在倒地状态。");
            return false;
        }

        deathStates.remove(playerId);
        clearDownedEffects(player);

        Location reviveLocation = findSafeRespawnLocation(info.downedLocation());
        player.teleport(reviveLocation);
        player.setHealth(Math.max(1.0D, Math.min(player.getMaxHealth(), 10.0D)));
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 1, false, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 80, 0, false, false, true));

        player.sendMessage("§a测试复活成功。");
        plugin.getLogger().info("Test self-revive executed for player=" + player.getName());
        return true;
    }

    public void removeDeathState(UUID playerId) {
        deathStates.remove(playerId);
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            clearDownedEffects(player);
        }
    }

    public DeathInfo getDeathInfo(UUID playerId) {
        return deathStates.get(playerId);
    }

    private void applyDownedEffects(Player player) {
        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, Integer.MAX_VALUE, 10, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, Integer.MAX_VALUE, 10, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, Integer.MAX_VALUE, 128, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, false, false));
    }

    private void clearDownedEffects(Player player) {
        player.removePotionEffect(PotionEffectType.SLOWNESS);
        player.removePotionEffect(PotionEffectType.WEAKNESS);
        player.removePotionEffect(PotionEffectType.JUMP_BOOST);
        player.removePotionEffect(PotionEffectType.BLINDNESS);
    }

    private Location findSafeRespawnLocation(Location origin) {
        World world = origin.getWorld();
        if (world == null) {
            return origin;
        }

        Location loc = origin.clone();
        if (!isSafeLocation(loc)) {
            for (int i = 1; i <= 20; i++) {
                loc.setY(loc.getY() + 1);
                if (isSafeLocation(loc)) {
                    break;
                }
            }
        }
        if (!isSafeLocation(loc)) {
            loc = world.getSpawnLocation();
        }
        if (loc.getBlock().getType().isSolid()) {
            loc.setY(loc.getY() + 1);
        }
        return loc;
    }

    private boolean isSafeLocation(Location loc) {
        if (loc.getWorld() == null) {
            return false;
        }
        if (loc.getBlock().getType().isSolid()) {
            return false;
        }
        if (loc.clone().add(0, 1, 0).getBlock().getType().isSolid()) {
            return false;
        }
        return loc.clone().add(0, -1, 0).getBlock().getType().isSolid();
    }

    private String formatLocation(Location loc) {
        return String.format("%s (%.1f, %.1f, %.1f)",
                loc.getWorld() == null ? "unknown" : loc.getWorld().getName(),
                loc.getX(), loc.getY(), loc.getZ());
    }

    public JavaPlugin getPlugin() {
        return plugin;
    }

    public boolean consumeSuppressDropsOnNextDeath(UUID playerId) {
        return suppressDropsOnNextDeath.remove(playerId);
    }

    public record DeathInfo(Location downedLocation, long downedAtMs) {}
}
