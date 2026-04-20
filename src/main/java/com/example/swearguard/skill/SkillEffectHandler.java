package com.example.swearguard.skill;

import org.bukkit.EntityEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SmallFireball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.List;

public class SkillEffectHandler implements Listener {
    private static final String SKILL_FIREBALL_TAG = "swearguard_skill_fireball";
    private static final String FIREBALL_POWER_KEY = "skill_fireball_power";
    private static final String FIREBALL_BREAK_BLOCKS_KEY = "skill_fireball_break_blocks";
    private static final String FIREBALL_DAMAGE_KEY = "skill_fireball_damage";
    private static final String FIREBALL_RADIUS_KEY = "skill_fireball_radius";

    private final JavaPlugin plugin;
    private final SkillRegistry skillRegistry;
    private final NamespacedKey fireballPowerKey;
    private final NamespacedKey fireballBreakBlocksKey;
    private final NamespacedKey fireballDamageKey;
    private final NamespacedKey fireballRadiusKey;
    private DeathStateManager deathStateManager;

    public SkillEffectHandler(JavaPlugin plugin, SkillRegistry skillRegistry) {
        this.plugin = plugin;
        this.skillRegistry = skillRegistry;
        this.fireballPowerKey = new NamespacedKey(plugin, FIREBALL_POWER_KEY);
        this.fireballBreakBlocksKey = new NamespacedKey(plugin, FIREBALL_BREAK_BLOCKS_KEY);
        this.fireballDamageKey = new NamespacedKey(plugin, FIREBALL_DAMAGE_KEY);
        this.fireballRadiusKey = new NamespacedKey(plugin, FIREBALL_RADIUS_KEY);
    }

    public void setDeathStateManager(DeathStateManager manager) {
        this.deathStateManager = manager;
    }

    public boolean execute(Player player, SkillDefinition skill) {
        if (skill == null || skill.effect() == null) {
            return false;
        }

        try {
            switch (skill.effect()) {
                case HEAL -> executeHeal(player, skill);
                case DAMAGE -> executeDamage(player, skill);
                case SPEED_BOOST -> executePotionEffect(player, PotionEffectType.SPEED, skill);
                case SLOW -> executePotionEffect(player, PotionEffectType.SLOWNESS, skill);
                case JUMP_BOOST -> executePotionEffect(player, PotionEffectType.JUMP_BOOST, skill);
                case TELEPORT_FORWARD -> executeTeleportForward(player, skill);
                case LIGHTNING_STRIKE -> executeLightning(player, skill);
                case FIREBALL -> executeFireball(player, skill);
                case EXPLOSION -> executeExplosion(player, skill);
                case SHIELD -> executePotionEffect(player, PotionEffectType.ABSORPTION, skill);
                case INVISIBILITY -> executePotionEffect(player, PotionEffectType.INVISIBILITY, skill);
                case FIRE_RESISTANCE -> executePotionEffect(player, PotionEffectType.FIRE_RESISTANCE, skill);
                case WATER_BREATHING -> executePotionEffect(player, PotionEffectType.WATER_BREATHING, skill);
                case NIGHT_VISION -> executePotionEffect(player, PotionEffectType.NIGHT_VISION, skill);
                case GLOWING -> executePotionEffect(player, PotionEffectType.GLOWING, skill);
                case LEVITATION -> executePotionEffect(player, PotionEffectType.LEVITATION, skill);
                case SATURATION -> executePotionEffect(player, PotionEffectType.SATURATION, skill);
                case RESISTANCE -> executePotionEffect(player, PotionEffectType.RESISTANCE, skill);
                case ABSORPTION -> executePotionEffect(player, PotionEffectType.ABSORPTION, skill);
                case RESPAWN -> executeRespawn(player, skill);
                default -> {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void executeHeal(Player player, SkillDefinition skill) {
        double amount = skill.getDoubleParam("amount", 8.0);
        double maxHealth = player.getMaxHealth();
        double currentHealth = player.getHealth();
        double newHealth = Math.min(maxHealth, currentHealth + amount);
        player.setHealth(newHealth);
        player.playEffect(EntityEffect.HURT);
    }

    private void executeDamage(Player player, SkillDefinition skill) {
        double range = skill.getDoubleParam("range", 5.0);
        double damage = skill.getDoubleParam("damage", 6.0);
        int targetCount = skill.getIntParam("targetCount", 0);
        boolean breakBlocks = skill.getBoolParam("breakBlocks", true);
        double blockRadius = skill.getDoubleParam("blockRadius", Math.max(2.5, range * 0.6));

        Location center = player.getLocation();
        World world = center.getWorld();
        if (world == null) {
            return;
        }

        List<Entity> nearby = world.getNearbyEntities(center, range, range, range).stream().toList();
        int affected = 0;

        for (Entity entity : nearby) {
            if (entity == player) {
                continue;
            }
            if (!(entity instanceof LivingEntity living)) {
                continue;
            }
            if (center.distance(entity.getLocation()) > range) {
                continue;
            }
            if (targetCount > 0 && affected >= targetCount) {
                break;
            }

            living.damage(damage, player);
            affected++;
        }

        world.spawnParticle(Particle.EXPLOSION, center, 18, 0.6, 0.2, 0.6, 0.02);
        world.spawnParticle(Particle.CRIT, center, 40, 0.8, 0.4, 0.8, 0.12);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.0F, 1.25F);

        if (breakBlocks) {
            breakTerrainSphere(world, center, blockRadius);
        }
    }

    private void executePotionEffect(Player player, PotionEffectType effectType, SkillDefinition skill) {
        int duration = skill.getIntParam("duration", 200) * 20;
        int amplifier = skill.getIntParam("amplifier", 1) - 1;
        player.addPotionEffect(new PotionEffect(effectType, duration, Math.max(0, amplifier)));
    }

    private void executeTeleportForward(Player player, SkillDefinition skill) {
        double distance = skill.getDoubleParam("distance", 10.0);
        Location location = player.getLocation();
        Vector direction = location.getDirection().normalize();
        Vector offset = direction.multiply(distance);
        Location destination = location.add(offset);

        if (destination.getBlock().getType().isSolid()
                && destination.clone().add(0, 1, 0).getBlock().getType().isSolid()) {
            return;
        }

        player.teleport(destination);
        player.playEffect(EntityEffect.HURT);
    }

    private void executeLightning(Player player, SkillDefinition skill) {
        double range = skill.getDoubleParam("range", 30.0);
        double damage = skill.getDoubleParam("damage", 14.0);
        double radius = skill.getDoubleParam("radius", 5.0);
        boolean breakBlocks = skill.getBoolParam("breakBlocks", true);
        float power = (float) skill.getDoubleParam("power", 3.5);

        Location targetLoc = player.getTargetBlock(null, (int) range).getLocation().add(0.5, 0.5, 0.5);
        World world = targetLoc.getWorld();
        if (world == null) {
            return;
        }

        world.strikeLightningEffect(targetLoc);
        world.spawnParticle(Particle.ELECTRIC_SPARK, targetLoc, 60, 1.0, 1.4, 1.0, 0.2);
        world.spawnParticle(Particle.FLASH, targetLoc, 2, 0.2, 0.2, 0.2, 0.0);
        world.playSound(targetLoc, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.4F, 1.0F);

        applyExplosionDamage(world, targetLoc, radius, damage, player);
        if (breakBlocks) {
            breakTerrainSphere(world, targetLoc, Math.max(2.5, radius * 0.85));
        }

        world.createExplosion(targetLoc, power, breakBlocks, false, player);
    }

    private void executeFireball(Player player, SkillDefinition skill) {
        double speed = skill.getDoubleParam("speed", 2.4);
        float power = (float) skill.getDoubleParam("power", 5.0);
        boolean breakBlocks = skill.getBoolParam("breakBlocks", true);
        double maxDamage = skill.getDoubleParam("damage", Math.max(12.0, power * 3.5));
        double radius = skill.getDoubleParam("radius", Math.max(3.5, power * 1.3));

        Location spawnLoc = player.getEyeLocation().add(player.getLocation().getDirection().normalize().multiply(0.6));
        World world = player.getWorld();

        SmallFireball fireball = world.spawn(spawnLoc, SmallFireball.class);
        fireball.setShooter(player);
        fireball.setVelocity(player.getLocation().getDirection().normalize().multiply(speed));
        fireball.setIsIncendiary(false);
        fireball.setYield(0F);
        fireball.setGlowing(true);
        fireball.getScoreboardTags().add(SKILL_FIREBALL_TAG);

        PersistentDataContainer data = fireball.getPersistentDataContainer();
        data.set(fireballPowerKey, PersistentDataType.FLOAT, Math.max(0.5F, power));
        data.set(fireballBreakBlocksKey, PersistentDataType.BYTE, breakBlocks ? (byte) 1 : (byte) 0);
        data.set(fireballDamageKey, PersistentDataType.DOUBLE, Math.max(1.0, maxDamage));
        data.set(fireballRadiusKey, PersistentDataType.DOUBLE, Math.max(1.5, radius));

        world.spawnParticle(Particle.FLAME, spawnLoc, 20, 0.2, 0.2, 0.2, 0.01);
        world.spawnParticle(Particle.SMOKE, spawnLoc, 10, 0.15, 0.15, 0.15, 0.01);
        world.playSound(spawnLoc, Sound.ENTITY_BLAZE_SHOOT, 1.0F, 0.85F);

        startFireballTrail(fireball);
    }

    private void startFireballTrail(SmallFireball fireball) {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!fireball.isValid() || fireball.isDead()) {
                    cancel();
                    return;
                }
                Location loc = fireball.getLocation();
                World world = loc.getWorld();
                if (world == null) {
                    cancel();
                    return;
                }
                world.spawnParticle(Particle.FLAME, loc, 8, 0.06, 0.06, 0.06, 0.001);
                world.spawnParticle(Particle.SMOKE, loc, 3, 0.04, 0.04, 0.04, 0.001);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSkillFireballHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof SmallFireball fireball)) {
            return;
        }
        if (!fireball.getScoreboardTags().contains(SKILL_FIREBALL_TAG)) {
            return;
        }

        PersistentDataContainer data = fireball.getPersistentDataContainer();
        float power = data.getOrDefault(fireballPowerKey, PersistentDataType.FLOAT, 5.0F);
        boolean breakBlocks = data.getOrDefault(fireballBreakBlocksKey, PersistentDataType.BYTE, (byte) 1) == (byte) 1;
        double maxDamage = data.getOrDefault(fireballDamageKey, PersistentDataType.DOUBLE, 14.0);
        double radius = data.getOrDefault(fireballRadiusKey, PersistentDataType.DOUBLE, Math.max(3.5, power * 1.3));

        Player shooter = fireball.getShooter() instanceof Player player ? player : null;
        Location center = fireball.getLocation();
        World world = center.getWorld();
        if (world == null) {
            fireball.remove();
            return;
        }

        // Keep vanilla explosion effects.
        world.createExplosion(center, power, breakBlocks, false, shooter);

        // Force custom AOE damage so the skill is reliable and can hurt the caster.
        applyExplosionDamage(world, center, radius, maxDamage, shooter);

        // Force terrain destruction in a sphere when enabled.
        if (breakBlocks) {
            breakTerrainSphere(world, center, radius);
        }

        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 2, 0.1, 0.1, 0.1, 0.0);
        world.spawnParticle(Particle.FLAME, center, 100, radius * 0.2, radius * 0.2, radius * 0.2, 0.02);
        world.spawnParticle(Particle.SMOKE, center, 80, radius * 0.25, radius * 0.25, radius * 0.25, 0.02);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.4F, 0.8F);

        fireball.remove();
    }

    private void applyExplosionDamage(World world, Location center, double radius, double maxDamage, Player shooter) {
        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof LivingEntity living)) {
                continue;
            }
            double distance = center.distance(entity.getLocation());
            if (distance > radius) {
                continue;
            }
            double factor = 1.0 - (distance / radius);
            double damage = Math.max(1.0, maxDamage * factor);
            if (shooter != null) {
                living.damage(damage, shooter);
            } else {
                living.damage(damage);
            }

            Vector knockback = entity.getLocation().toVector().subtract(center.toVector());
            if (knockback.lengthSquared() > 0.0001) {
                entity.setVelocity(entity.getVelocity().add(knockback.normalize().multiply(0.35 * factor)));
            }
        }
    }

    private void breakTerrainSphere(World world, Location center, double radius) {
        int r = (int) Math.ceil(radius);
        int baseX = center.getBlockX();
        int baseY = center.getBlockY();
        int baseZ = center.getBlockZ();
        double radiusSq = radius * radius;

        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    double distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq > radiusSq) {
                        continue;
                    }

                    Block block = world.getBlockAt(baseX + dx, baseY + dy, baseZ + dz);
                    Material type = block.getType();
                    if (type.isAir() || !type.isSolid()) {
                        continue;
                    }
                    if (type == Material.BEDROCK || type == Material.BARRIER || type == Material.END_PORTAL_FRAME) {
                        continue;
                    }
                    block.setType(Material.AIR, false);
                }
            }
        }
    }

    private void executeExplosion(Player player, SkillDefinition skill) {
        double power = skill.getDoubleParam("power", 4.0);
        boolean breakBlocks = skill.getBoolParam("breakBlocks", true);
        double range = skill.getDoubleParam("range", 7.0);
        double damage = skill.getDoubleParam("damage", Math.max(12.0, power * 3.0));

        Location center = player.getLocation();
        World world = player.getWorld();

        applyExplosionDamage(world, center, range, damage, player);
        if (breakBlocks) {
            breakTerrainSphere(world, center, range);
        }
        world.createExplosion(center, (float) power, breakBlocks, false, player);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 2, 0.1, 0.1, 0.1, 0.0);
        world.spawnParticle(Particle.FLAME, center, 120, range * 0.18, range * 0.18, range * 0.18, 0.03);
        world.spawnParticle(Particle.SMOKE, center, 90, range * 0.22, range * 0.22, range * 0.22, 0.02);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.5F, 0.9F);
    }

    private boolean executeRespawn(Player player, SkillDefinition skill) {
        if (deathStateManager == null) {
            return false;
        }
        double range = skill.getDoubleParam("range", 6.0);
        return deathStateManager.tryReviveBySkill(player, range);
    }
}
