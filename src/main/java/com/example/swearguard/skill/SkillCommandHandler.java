package com.example.swearguard.skill;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SkillCommandHandler implements CommandExecutor, TabCompleter {
    private final SkillActivationService skillService;
    private final SkillRegistry skillRegistry;

    public SkillCommandHandler(SkillActivationService skillService, SkillRegistry skillRegistry) {
        this.skillService = skillService;
        this.skillRegistry = skillRegistry;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        String subCommand = args[0].toLowerCase();

        switch (subCommand) {
            case "list" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("此命令只能由玩家执行");
                    return true;
                }
                listSkills(player);
            }
            case "cooldown", "cd" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("此命令只能由玩家执行");
                    return true;
                }
                showCooldowns(player);
            }
            case "unlock" -> {
                if (args.length < 2) {
                    sender.sendMessage("用法: /skill unlock <技能ID>");
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("此命令只能由玩家执行");
                    return true;
                }
                unlockSkill(player, args[1]);
            }
            case "info" -> {
                if (args.length < 2) {
                    sender.sendMessage("用法: /skill info <技能ID>");
                    return true;
                }
                showSkillInfo(sender, args[1]);
            }
            default -> sendHelp(sender);
        }
        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage("=== 技能系统帮助 ===");
        sender.sendMessage("/skill list - 查看已解锁技能");
        sender.sendMessage("/skill cooldown - 查看技能冷却");
        sender.sendMessage("/skill unlock <技能ID> - 解锁技能");
        sender.sendMessage("/skill info <技能ID> - 查看技能详情");
        sender.sendMessage("");
        sender.sendMessage("喊出技能口令即可释放技能！");
    }

    private void listSkills(Player player) {
        List<String> unlocked = skillService.getUnlockedSkills(player);
        player.sendMessage("=== 已解锁技能 ===");
        if (unlocked.isEmpty()) {
            player.sendMessage("你还没有解锁任何技能");
        } else {
            for (String skillId : unlocked) {
                SkillDefinition skill = skillRegistry.get(skillId);
                if (skill != null) {
                    String name = skill.activationPhrases().isEmpty() ? skillId : skill.activationPhrases().get(0);
                    long cooldownSec = (skill.cooldownMs() + 999) / 1000;
                    player.sendMessage("- " + name + " (ID: " + skillId + ") 冷却: " + cooldownSec + "秒");
                }
            }
        }
    }

    private void showCooldowns(Player player) {
        Map<String, Long> cooldowns = skillService.getCooldowns(player);
        player.sendMessage("=== 技能冷却 ===");
        if (cooldowns.isEmpty()) {
            player.sendMessage("所有技能都就绪！");
        } else {
            for (Map.Entry<String, Long> entry : cooldowns.entrySet()) {
                long remaining = (entry.getValue() + 999) / 1000;
                SkillDefinition skill = skillRegistry.get(entry.getKey());
                String name = skill != null && !skill.activationPhrases().isEmpty()
                    ? skill.activationPhrases().get(0) : entry.getKey();
                player.sendMessage("- " + name + ": " + remaining + "秒");
            }
        }
    }

    private void unlockSkill(Player player, String skillId) {
        if (skillService.unlockSkill(player, skillId)) {
            // 解锁成功，消息在 unlockSkill 内部发送
        } else {
            player.sendMessage("技能解锁失败: " + skillId + " (不存在或已解锁)");
        }
    }

    private void showSkillInfo(CommandSender sender, String skillId) {
        SkillDefinition skill = skillRegistry.get(skillId);
        if (skill == null) {
            sender.sendMessage("技能不存在: " + skillId);
            return;
        }

        sender.sendMessage("=== 技能信息 ===");
        sender.sendMessage("ID: " + skill.id());
        sender.sendMessage("名称: " + (skill.activationPhrases().isEmpty() ? skill.id() : skill.activationPhrases().get(0)));
        sender.sendMessage("口令: " + String.join(", ", skill.activationPhrases()));
        sender.sendMessage("冷却: " + ((skill.cooldownMs() + 999) / 1000) + "秒");
        sender.sendMessage("效果: " + skill.effect().name());
        sender.sendMessage("参数: " + skill.params());
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            completions.add("list");
            completions.add("cooldown");
            completions.add("unlock");
            completions.add("info");
        } else if (args.length == 2) {
            if (args[0].equalsIgnoreCase("unlock") || args[0].equalsIgnoreCase("info")) {
                for (SkillDefinition skill : skillRegistry.getAll()) {
                    completions.add(skill.id());
                }
            }
        }
        return completions;
    }
}
