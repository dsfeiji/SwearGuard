package com.example.swearguard;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MasterModeRuntime {
    private static final String DATAPACK_NAME = "master-e1860";
    private static final String FUNCTION_ROOT = "datapacks/" + DATAPACK_NAME + "/data/master/function/";
    private static final String NAMESPACE = "master:";
    private static final int MAX_RECURSION_DEPTH = 24;

    private static final List<String> FUNCTION_FILES = List.of(
            "init.mcfunction",
            "main.mcfunction",
            "dragon.mcfunction",
            "enddragon4.mcfunction",
            "endgame.mcfunction",
            "insomnia.mcfunction",
            "pandemic.mcfunction",
            "prot5.mcfunction",
            "reaper.mcfunction",
            "witherspecial2.mcfunction"
    );

    private final JavaPlugin plugin;
    private final CommandSender dispatchSender;
    private final Map<String, List<String>> functions = new HashMap<>();
    private final Map<String, BukkitTask> scheduledFunctions = new HashMap<>();

    private Object nmsCommands;
    private Object nmsSilentSource;
    private Method nmsPerformPrefixedCommand;
    private boolean nmsSilentDispatchAvailable;
    private boolean nmsSilentDispatchFailureLogged;

    private BukkitTask mainTickTask;
    private boolean enabled;

    public MasterModeRuntime(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dispatchSender = createSilentCommandSender(Bukkit.getConsoleSender());
    }

    public void start() {
        if (enabled) {
            return;
        }
        enabled = true;

        applyCommandFeedbackSilence();
        initializeNmsSilentDispatch();
        loadFunctions();
        executeFunction("master:init", 0);
        mainTickTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> executeFunction("master:main", 0), 1L, 1L);
        plugin.getLogger().info("Master mode runtime started (embedded datapack logic).");
    }

    public void stop() {
        enabled = false;
        if (mainTickTask != null) {
            mainTickTask.cancel();
            mainTickTask = null;
        }
        for (BukkitTask task : scheduledFunctions.values()) {
            task.cancel();
        }
        scheduledFunctions.clear();
    }

    private void loadFunctions() {
        functions.clear();
        for (String file : FUNCTION_FILES) {
            String key = NAMESPACE + file.replace(".mcfunction", "");
            String resourcePath = FUNCTION_ROOT + file;
            List<String> lines = readLines(resourcePath);
            if (lines == null) {
                plugin.getLogger().warning("Missing embedded function resource: " + resourcePath);
                continue;
            }
            functions.put(key, lines);
        }
    }

    private List<String> readLines(String resourcePath) {
        InputStream in = plugin.getResource(resourcePath);
        if (in == null) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
            return lines;
        } catch (IOException e) {
            plugin.getLogger().warning("Failed to read resource " + resourcePath + ": " + e.getMessage());
            return null;
        }
    }

    private void executeFunction(String functionId, int depth) {
        if (!enabled) {
            return;
        }
        if (depth > MAX_RECURSION_DEPTH) {
            plugin.getLogger().warning("Function recursion depth exceeded for " + functionId);
            return;
        }

        List<String> lines = functions.get(functionId);
        if (lines == null) {
            return;
        }

        for (String raw : lines) {
            String line = normalizeLine(raw);
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (handleFunctionCall(line, depth)) {
                continue;
            }
            if (handleSchedule(line, depth)) {
                continue;
            }
            dispatchCommand(line);
        }
    }

    private boolean handleFunctionCall(String line, int depth) {
        if (!line.startsWith("function ")) {
            return false;
        }
        String target = line.substring("function ".length()).trim();
        if (target.startsWith(NAMESPACE)) {
            executeFunction(target, depth + 1);
            return true;
        }
        dispatchCommand(line);
        return true;
    }

    private boolean handleSchedule(String line, int depth) {
        if (line.startsWith("schedule clear ")) {
            String target = line.substring("schedule clear ".length()).trim();
            BukkitTask task = scheduledFunctions.remove(target);
            if (task != null) {
                task.cancel();
            }
            return true;
        }

        if (!line.startsWith("schedule function ")) {
            return false;
        }
        String rest = line.substring("schedule function ".length()).trim();
        String[] parts = rest.split("\\s+");
        if (parts.length < 2) {
            dispatchCommand(line);
            return true;
        }

        String target = parts[0];
        String delayToken = parts[1];
        long delayTicks = parseDelayTicks(delayToken);
        if (delayTicks < 0) {
            dispatchCommand(line);
            return true;
        }

        BukkitTask old = scheduledFunctions.remove(target);
        if (old != null) {
            old.cancel();
        }

        if (target.startsWith(NAMESPACE)) {
            BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                scheduledFunctions.remove(target);
                executeFunction(target, depth + 1);
            }, delayTicks);
            scheduledFunctions.put(target, task);
            return true;
        }

        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            scheduledFunctions.remove(target);
            dispatchCommand("function " + target);
        }, delayTicks);
        scheduledFunctions.put(target, task);
        return true;
    }

    private long parseDelayTicks(String token) {
        try {
            if (token.endsWith("t")) {
                return Long.parseLong(token.substring(0, token.length() - 1));
            }
            if (token.endsWith("s")) {
                return Long.parseLong(token.substring(0, token.length() - 1)) * 20L;
            }
            if (token.endsWith("d")) {
                return Long.parseLong(token.substring(0, token.length() - 1)) * 24_000L;
            }
            return Long.parseLong(token);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private void dispatchCommand(String command) {
        String cmd = command.startsWith("/") ? command.substring(1) : command;
        if (dispatchViaNmsSilentSource(cmd)) {
            return;
        }
        Bukkit.dispatchCommand(dispatchSender, cmd);
    }

    private String normalizeLine(String raw) {
        if (raw == null) {
            return "";
        }
        String line = raw;
        if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
            line = line.substring(1);
        }
        return line.trim();
    }

    private void applyCommandFeedbackSilence() {
        for (World world : Bukkit.getWorlds()) {
            try {
                world.setGameRule(GameRule.SEND_COMMAND_FEEDBACK, false);
                world.setGameRule(GameRule.COMMAND_BLOCK_OUTPUT, false);
                world.setGameRule(GameRule.LOG_ADMIN_COMMANDS, false);
            } catch (Exception e) {
                plugin.getLogger().warning("Failed to apply command feedback silence for world " + world.getName() + ": " + e.getMessage());
            }
        }
    }

    private void initializeNmsSilentDispatch() {
        nmsCommands = null;
        nmsSilentSource = null;
        nmsPerformPrefixedCommand = null;
        nmsSilentDispatchAvailable = false;
        nmsSilentDispatchFailureLogged = false;

        try {
            Object craftServer = Bukkit.getServer();
            Method getServerMethod = findMethod(craftServer.getClass(), "getServer", 0);
            if (getServerMethod == null) {
                return;
            }

            Object minecraftServer = getServerMethod.invoke(craftServer);
            if (minecraftServer == null) {
                return;
            }

            Method getCommandsMethod = findMethod(minecraftServer.getClass(), "getCommands", 0);
            Method createSourceMethod = findMethod(minecraftServer.getClass(), "createCommandSourceStack", 0);
            if (getCommandsMethod == null || createSourceMethod == null) {
                return;
            }

            Object commands = getCommandsMethod.invoke(minecraftServer);
            Object source = createSourceMethod.invoke(minecraftServer);
            if (commands == null || source == null) {
                return;
            }

            Method suppressOutputMethod = findMethod(source.getClass(), "withSuppressedOutput", 0);
            Object silentSource = suppressOutputMethod != null ? suppressOutputMethod.invoke(source) : source;
            Method performMethod = findPerformPrefixedCommandMethod(commands.getClass(), silentSource.getClass());
            if (performMethod == null) {
                return;
            }

            nmsCommands = commands;
            nmsSilentSource = silentSource;
            nmsPerformPrefixedCommand = performMethod;
            nmsSilentDispatchAvailable = true;
            plugin.getLogger().info("Master mode runtime using NMS silent command dispatch.");
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to initialize NMS silent dispatch: " + e.getMessage());
        }
    }

    private boolean dispatchViaNmsSilentSource(String command) {
        if (!nmsSilentDispatchAvailable || nmsCommands == null || nmsSilentSource == null || nmsPerformPrefixedCommand == null) {
            return false;
        }
        try {
            nmsPerformPrefixedCommand.invoke(nmsCommands, nmsSilentSource, command);
            return true;
        } catch (Exception e) {
            nmsSilentDispatchAvailable = false;
            if (!nmsSilentDispatchFailureLogged) {
                nmsSilentDispatchFailureLogged = true;
                plugin.getLogger().warning("NMS silent dispatch failed, falling back to Bukkit dispatch: " + e.getMessage());
            }
            return false;
        }
    }

    private Method findMethod(Class<?> type, String name, int parameterCount) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                return method;
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    private Method findPerformPrefixedCommandMethod(Class<?> commandsType, Class<?> sourceType) {
        for (Method method : commandsType.getMethods()) {
            if (!method.getName().equals("performPrefixedCommand")) {
                continue;
            }
            Class<?>[] parameterTypes = method.getParameterTypes();
            if (parameterTypes.length != 2) {
                continue;
            }
            if (parameterTypes[1] != String.class) {
                continue;
            }
            if (!parameterTypes[0].isAssignableFrom(sourceType)) {
                continue;
            }
            return method;
        }
        for (Method method : commandsType.getDeclaredMethods()) {
            if (!method.getName().equals("performPrefixedCommand")) {
                continue;
            }
            Class<?>[] parameterTypes = method.getParameterTypes();
            if (parameterTypes.length != 2) {
                continue;
            }
            if (parameterTypes[1] != String.class) {
                continue;
            }
            if (!parameterTypes[0].isAssignableFrom(sourceType)) {
                continue;
            }
            method.setAccessible(true);
            return method;
        }
        return null;
    }

    private CommandSender createSilentCommandSender(ConsoleCommandSender delegate) {
        return (CommandSender) Proxy.newProxyInstance(
                delegate.getClass().getClassLoader(),
                new Class<?>[]{ConsoleCommandSender.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("sendMessage".equals(name) || "sendRawMessage".equals(name)) {
                        return null;
                    }
                    if ("equals".equals(name) && method.getParameterCount() == 1) {
                        return proxy == args[0];
                    }
                    if ("hashCode".equals(name) && method.getParameterCount() == 0) {
                        return System.identityHashCode(proxy);
                    }
                    if ("toString".equals(name) && method.getParameterCount() == 0) {
                        return "SilentConsoleCommandSender";
                    }
                    return method.invoke(delegate, args);
                }
        );
    }
}
