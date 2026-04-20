package com.example.swearguard;

import com.example.swearguard.skill.*;
import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.UUID;

public final class SwearGuardPlugin extends JavaPlugin implements Listener {
    private PluginConfig pluginConfig;
    private PunishmentService punishmentService;
    private TranscriptModerationService transcriptModerationService;
    private SwearGuardVoicechatPlugin voicechatPlugin;
    private boolean voicechatRegistered;

    private SkillRegistry skillRegistry;
    private SkillActivationService skillActivationService;
    private DeathStateManager deathStateManager;
    private MasterModeRuntime masterModeRuntime;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();  // Reload to ensure we read from the saved file, not JAR resources

        pluginConfig = new PluginConfig(this);
        punishmentService = new PunishmentService(this, pluginConfig);

        // Initialize skill system
        skillRegistry = new SkillRegistry();
        SkillConfig skillConfig = new SkillConfig(this, skillRegistry);
        skillConfig.loadSkills();

        SkillEffectHandler skillEffectHandler = new SkillEffectHandler(this, skillRegistry);
        skillActivationService = new SkillActivationService(this, skillRegistry, skillEffectHandler);

        // Initialize death state manager
        deathStateManager = new DeathStateManager(this, skillActivationService);
        punishmentService.setDeathStateManager(deathStateManager);
        skillEffectHandler.setDeathStateManager(deathStateManager);

        // Set death state manager in transcript service
        transcriptModerationService = new TranscriptModerationService(this, pluginConfig, punishmentService, skillActivationService);
        transcriptModerationService.setDeathStateManager(deathStateManager);

        // Register skill command
        SkillCommandHandler skillCommand = new SkillCommandHandler(skillActivationService, skillRegistry);
        Objects.requireNonNull(getCommand("skill"), "skill command not defined").setExecutor(skillCommand);

        // Register event listeners
        voicechatPlugin = new SwearGuardVoicechatPlugin(this, pluginConfig, punishmentService, transcriptModerationService);
        Bukkit.getPluginManager().registerEvents(skillEffectHandler, this);
        Bukkit.getPluginManager().registerEvents(new KillTrackingListener(skillActivationService), this);
        Bukkit.getPluginManager().registerEvents(new DeathListener(deathStateManager), this);
        Bukkit.getPluginManager().registerEvents(this, this);

        Objects.requireNonNull(getCommand("swearguardtest"), "swearguardtest command not defined").setExecutor(this);
        Objects.requireNonNull(getCommand("reviveself"), "reviveself command not defined").setExecutor(this);

        // Try to register immediately first
        registerVoicechatPluginIfAvailable();

        // If not registered, schedule repeating retries
        if (!voicechatRegistered) {
            getLogger().info("Scheduling voice chat registration retries...");
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!voicechatRegistered) {
                    registerVoicechatPluginIfAvailable();
                    if (!voicechatRegistered) {
                        // Schedule another retry in 1 second
                        Bukkit.getScheduler().runTaskLater(this, () -> {
                            if (!voicechatRegistered) {
                                registerVoicechatPluginIfAvailable();
                                if (!voicechatRegistered) {
                                    // One more retry in 2 seconds
                                    Bukkit.getScheduler().runTaskLater(this, () -> {
                                        if (!voicechatRegistered) {
                                            registerVoicechatPluginIfAvailable();
                                        }
                                    }, 40L);
                                }
                            }
                        }, 20L);
                    }
                }
            }, 20L);
        }

        masterModeRuntime = new MasterModeRuntime(this);
        masterModeRuntime.start();

        getLogger().info("SwearGuard enabled. Skills loaded: " + skillRegistry.getAll().size());
    }

    @Override
    public void onDisable() {
        if (masterModeRuntime != null) {
            masterModeRuntime.stop();
        }
        if (voicechatPlugin != null) {
            voicechatPlugin.shutdown();
        }
        getLogger().info("SwearGuard disabled.");
    }

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == BukkitVoicechatService.class) {
            registerVoicechatPluginIfAvailable();
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        // 死亡状态由 DeathListener 处理
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        // 复活由 DeathListener 处理
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        resetPlayerState(event.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String commandName = command.getName();
        if (commandName.equalsIgnoreCase("reviveself")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Only players can use /reviveself.");
                return true;
            }
            if (deathStateManager == null) {
                sender.sendMessage("Death manager not initialized.");
                return true;
            }
            boolean revived = deathStateManager.forceReviveSelfForTesting(player);
            if (!revived) {
                sender.sendMessage("You are not downed.");
            }
            return true;
        }

        if (!commandName.equalsIgnoreCase("swearguardtest")) {
            return false;
        }

        Player target;
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Console must specify a target: /swearguardtest <player>");
                return true;
            }
            target = player;
        } else {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage("Player not found: " + args[0]);
                return true;
            }
        }

        int punishmentCount = punishmentService.punishForTest(target);
        sender.sendMessage("Punishment applied to " + target.getName() + ". Count: " + punishmentCount);
        return true;
    }

    private void registerVoicechatPluginIfAvailable() {
        if (voicechatRegistered || voicechatPlugin == null) {
            return;
        }

        // Method 1: Get the voicechat plugin and use reflection to get apiService
        try {
            var voicechatPluginInstance = Bukkit.getPluginManager().getPlugin("voicechat");
            if (voicechatPluginInstance != null) {
                getLogger().info("Found voicechat plugin: " + voicechatPluginInstance.getName() + " v" + voicechatPluginInstance.getDescription().getVersion());

                // Try to get the static apiService field via reflection
                Class<?> voicechatClass = voicechatPluginInstance.getClass();
                java.lang.reflect.Field apiServiceField = voicechatClass.getDeclaredField("apiService");
                apiServiceField.setAccessible(true);
                Object apiService = apiServiceField.get(null); // static field, so null for instance

                if (apiService != null) {
                    getLogger().info("Found apiService via reflection, attempting to register plugin...");

                    // Get the registerPlugin method from the actual apiService's class (voicechat's classloader)
                    Class<?> actualApiServiceClass = apiService.getClass();

                    // Get the VoicechatPlugin interface from voicechat's classloader
                    ClassLoader voicechatClassLoader = actualApiServiceClass.getClassLoader();

                    // Load all voicechat API classes from voicechat's classloader
                    Class<?> voicechatPluginInterface = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.VoicechatPlugin");
                    Class<?> voicechatApiClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.VoicechatApi");
                    Class<?> eventRegistrationClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.events.EventRegistration");
                    Class<?> playerConnectedEventClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.events.PlayerConnectedEvent");
                    Class<?> playerDisconnectedEventClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent");
                    Class<?> microphonePacketEventClass = voicechatClassLoader.loadClass("de.maxhenkel.voicechat.api.events.MicrophonePacketEvent");

                    getLogger().info("Loaded voicechat API classes from voicechat's classloader");

                    // Create our actual plugin instance to delegate to
                    SwearGuardVoicechatPlugin actualPlugin = voicechatPlugin;

                    // Create a dynamic proxy that implements voicechat's VoicechatPlugin
                    // but delegates to our actual SwearGuardVoicechatPlugin
                    Object proxyPlugin = java.lang.reflect.Proxy.newProxyInstance(
                        voicechatClassLoader,
                        new Class<?>[] { voicechatPluginInterface },
                        (proxy, method, args) -> {
                            // Delegate all method calls to our actual plugin, passing the proxy as the target
                            // to avoid the "object is not an instance of declaring class" issue
                            String methodName = method.getName();
                            try {
                                if (methodName.equals("getPluginId")) {
                                    return actualPlugin.getPluginId();
                                } else if (methodName.equals("initialize")) {
                                    // Convert args to voicechat's classes and call
                                    Object voicechatApi = args[0];
                                    actualPlugin.initializeApi(voicechatApi, voicechatApiClass);
                                    return null;
                                } else if (methodName.equals("registerEvents")) {
                                    // Convert to our registration handler
                                    actualPlugin.registerEventsHandler(args[0], eventRegistrationClass, playerConnectedEventClass, playerDisconnectedEventClass, microphonePacketEventClass, voicechatClassLoader);
                                    return null;
                                }
                                return method.invoke(actualPlugin, args);
                            } catch (Exception e) {
                                getLogger().warning("Error in proxy method " + methodName + ": " + e.getMessage());
                                throw e;
                            }
                        }
                    );

                    // Get the registerPlugin method
                    java.lang.reflect.Method registerMethod = actualApiServiceClass.getMethod("registerPlugin", voicechatPluginInterface);
                    registerMethod.invoke(apiService, proxyPlugin);

                    voicechatRegistered = true;
                    getLogger().info("Registered SwearGuard with Simple Voice Chat using dynamic proxy!");
                    return;
                }
            }
        } catch (Exception e) {
            getLogger().info("Dynamic proxy method failed: " + e.getClass().getName() + ": " + e.getMessage());
            e.printStackTrace();
        }

        getLogger().warning("Could not register with voice chat service. Voice features will not work.");
    }

    private void resetPlayerState(UUID playerId) {
        punishmentService.resetPlayerState(playerId);
        if (voicechatPlugin != null) {
            voicechatPlugin.resetPlayerSession(playerId);
        }
        if (skillActivationService != null) {
            skillActivationService.resetPlayerProfile(playerId);
        }
        if (deathStateManager != null) {
            deathStateManager.removeDeathState(playerId);
        }
    }
}
