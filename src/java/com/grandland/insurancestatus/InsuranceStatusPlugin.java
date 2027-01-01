package com.grandland.insurancestatus;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class InsuranceStatusPlugin extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final DateTimeFormatter EXPIRE_FMT =
            DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a", Locale.US);
    private static final long ONE_DAY_MS = 86_400_000L;
    private final Map<UUID, Long> pendingCheckUntil = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        if (getCommand("insurancetime") != null) {
            getCommand("insurancetime").setExecutor(this);
            getCommand("insurancetime").setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("InsuranceStatus enabled — tracking ItemInsurance remaining duration.");
    }

    /**
     * Reads the player's insurance expiration timestamp (epoch ms).
     * Checks ItemInsurance's live in-memory map first (so brand-new purchases appear immediately),
     * then falls back to plugins/ItemInsurance/data.yml.
     */
    private Long getEndTimeMillis(UUID uuid) {
        Long live = tryReadLiveFromPlugin(uuid);
        if (live != null) {
            return live;
        }
        return readFromDataFile(uuid);
    }

    private Long tryReadLiveFromPlugin(UUID uuid) {
        Plugin ii = Bukkit.getPluginManager().getPlugin("ItemInsurance");
        if (ii == null || !ii.isEnabled()) {
            return null;
        }
        try {
            Long direct = scanObjectForUuidTimestamp(ii, uuid, 0);
            if (direct != null) {
                return direct;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Long scanObjectForUuidTimestamp(Object obj, UUID uuid, int depth) {
        if (obj == null || depth > 2) {
            return null;
        }
        Class<?> cls = obj.getClass();
        while (cls != null && cls != Object.class && !cls.getName().startsWith("org.bukkit.") && !cls.getName().startsWith("java.")) {
            for (Field f : cls.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object val = f.get(obj);
                    if (val == null) {
                        continue;
                    }
                    if (val instanceof Map<?, ?> map) {
                        Object entry = map.get(uuid);
                        if (entry instanceof Long ts && ts > 1_000_000_000_000L) {
                            return ts;
                        }
                        if (entry == null) {
                            Object strEntry = map.get(uuid.toString());
                            if (strEntry instanceof Long ts && ts > 1_000_000_000_000L) {
                                return ts;
                            }
                        }
                    } else if (depth < 2 && !val.getClass().isPrimitive()
                            && val.getClass().getName().toLowerCase(Locale.ROOT).contains("insurance")) {
                        Long nested = scanObjectForUuidTimestamp(val, uuid, depth + 1);
                        if (nested != null) {
                            return nested;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private Long readFromDataFile(UUID uuid) {
        File pluginsDir = getDataFolder().getParentFile();
        File dataFile = new File(new File(pluginsDir, "ItemInsurance"), "data.yml");
        if (!dataFile.exists()) {
            return null;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
        String path = "players." + uuid + ".end-time";
        if (!cfg.contains(path)) {
            return null;
        }
        long ts = cfg.getLong(path, 0L);
        return ts > 0L ? ts : null;
    }

    private String formatDuration(long remainingMs) {
        long totalSec = Math.max(0L, remainingMs / 1000L);
        long days = totalSec / 86400L;
        long hours = (totalSec % 86400L) / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;

        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append("d ");
        if (hours > 0 || days > 0) sb.append(hours).append("h ");
        if (mins > 0 || hours > 0 || days > 0) sb.append(mins).append("m");
        if (days == 0 && hours == 0 && mins == 0) sb.append(secs).append("s");
        return sb.toString().trim();
    }

    private void sendStatus(CommandSender receiver, UUID targetUuid, String targetName, boolean self) {
        Long endTime = getEndTimeMillis(targetUuid);
        long now = System.currentTimeMillis();
        String subject = self ? "Your Item Insurance" : (targetName + "'s Item Insurance");

        if (endTime == null || endTime <= now) {
            receiver.sendMessage(ChatColor.GOLD + "[Insurance] " + ChatColor.GRAY + subject + " is "
                    + ChatColor.RED + "not active" + ChatColor.GRAY + "."
                    + (self ? " Use " + ChatColor.YELLOW + "/insurance" + ChatColor.GRAY + " to buy coverage." : ""));
            return;
        }

        long remaining = endTime - now;
        String dur = formatDuration(remaining);
        String expiresAt = Instant.ofEpochMilli(endTime)
                .atZone(ZoneId.systemDefault())
                .format(EXPIRE_FMT);
        ChatColor durColor = remaining < ONE_DAY_MS ? ChatColor.GOLD : ChatColor.GREEN;

        receiver.sendMessage(ChatColor.GOLD + "[Insurance] " + ChatColor.WHITE + subject + ": "
                + durColor + dur + " left"
                + ChatColor.GRAY + " (expires " + ChatColor.WHITE + expiresAt + ChatColor.GRAY + ")");
    }

    private Economy getEconomy() {
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        return rsp != null ? rsp.getProvider() : null;
    }

    private double getCostPerDay() {
        File pluginsDir = getDataFolder().getParentFile();
        File cfgFile = new File(new File(pluginsDir, "ItemInsurance"), "config.yml");
        if (!cfgFile.exists()) {
            return 200.0;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(cfgFile);
        return Math.max(0.0, cfg.getDouble("cost-per-day", 200.0));
    }

    private boolean recordActivityReport(
            UUID playerUuid, String playerName, String source, String action,
            String category, String itemName, int quantity, double amountDelta,
            double grossAmount, double taxAmount, String details
    ) {
        try {
            Plugin p = Bukkit.getPluginManager().getPlugin("GrandLandReports");
            if (p == null || !p.isEnabled()) return false;
            Method m = p.getClass().getMethod(
                    "record",
                    UUID.class, String.class, String.class, String.class,
                    String.class, String.class, int.class, double.class,
                    double.class, double.class, String.class
            );
            Object res = m.invoke(null, playerUuid, playerName, source, action,
                    category, itemName, quantity, amountDelta, grossAmount, taxAmount, details);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void schedulePurchaseCheck(Player player) {
        UUID uuid = player.getUniqueId();
        long nowCheck = System.currentTimeMillis();
        Long existing = pendingCheckUntil.get(uuid);
        if (existing != null && nowCheck < existing) {
            return;
        }
        pendingCheckUntil.put(uuid, nowCheck + 150L);

        Long beforeEnd = getEndTimeMillis(uuid);
        Economy econ = getEconomy();
        double beforeBal = econ != null ? econ.getBalance(player) : -1.0;

        Bukkit.getScheduler().runTaskLater(this, () -> {
            Long afterEnd = getEndTimeMillis(uuid);
            if (afterEnd != null && (beforeEnd == null || afterEnd > beforeEnd + 1000L)) {
                long now = System.currentTimeMillis();
                long base = (beforeEnd != null && beforeEnd > now) ? beforeEnd : now;
                long addedMs = Math.max(1000L, afterEnd - base);
                double cost = 0.0;
                if (econ != null && beforeBal >= 0.0) {
                    double diff = beforeBal - econ.getBalance(player);
                    if (diff > 0.01) {
                        cost = Math.round(diff * 100.0) / 100.0;
                    }
                }
                if (cost <= 0.0) {
                    cost = Math.round((addedMs / (double) ONE_DAY_MS) * getCostPerDay() * 100.0) / 100.0;
                }
                if (cost > 0.0) {
                    recordActivityReport(
                            uuid, player.getName(), "insurance", "purchase",
                            "State Insurance", "Item Insurance", 1, -cost, cost, cost,
                            "ItemInsurance policy (+" + formatDuration(addedMs) + ")"
                    );
                }
            }
        }, 2L);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInsuranceCommandPre(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage().trim().toLowerCase(Locale.ROOT);
        if (msg.equals("/insurance") || msg.startsWith("/insurance ")
                || msg.equals("/iteminsurance") || msg.startsWith("/iteminsurance ")) {
            Player player = event.getPlayer();
            if (!player.hasPermission("iteminsurance.use") && !player.isOp()) {
                return;
            }
            schedulePurchaseCheck(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInsuranceGuiClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        String rawTitle = event.getView().getTitle();
        String stripped = rawTitle != null ? ChatColor.stripColor(rawTitle) : null;
        if (stripped != null && stripped.toLowerCase(Locale.ROOT).contains("insurance")) {
            schedulePurchaseCheck(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInsuranceCommand(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage().trim().toLowerCase(Locale.ROOT);
        if (msg.equals("/insurance") || msg.equals("/iteminsurance")) {
            Player player = event.getPlayer();
            if (!player.hasPermission("iteminsurance.use") && !player.isOp()) {
                return;
            }
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline()) {
                    sendStatus(player, player.getUniqueId(), player.getName(), true);
                }
            }, 2L);
        }
    }

    @EventHandler
    public void onCommandSend(PlayerCommandSendEvent event) {
        event.getCommands().removeIf(cmd -> cmd.toLowerCase(Locale.ROOT).startsWith("insurancestatus:"));
        Player player = event.getPlayer();
        boolean canUse = player.hasPermission("iteminsurance.use")
                || player.isOp()
                || player.hasPermission("duty.admin")
                || player.hasPermission("duty.mod")
                || player.hasPermission("iteminsurance.give");
        if (!canUse) {
            event.getCommands().remove("insurancetime");
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline()) {
                return;
            }
            Long endTime = getEndTimeMillis(player.getUniqueId());
            long now = System.currentTimeMillis();
            if (endTime != null && endTime > now && (endTime - now) < ONE_DAY_MS) {
                String dur = formatDuration(endTime - now);
                player.sendMessage(ChatColor.GOLD + "[Insurance] " + ChatColor.YELLOW
                        + "Heads up! Your Item Insurance expires in " + ChatColor.RED + dur
                        + ChatColor.YELLOW + ". Run " + ChatColor.WHITE + "/insurance"
                        + ChatColor.YELLOW + " to renew.");
            }
        }, 80L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(ChatColor.RED + "Usage: /insurancetime <player>");
                return true;
            }
            if (!player.hasPermission("iteminsurance.use") && !player.isOp()) {
                player.sendMessage(ChatColor.RED + "Item Insurance unlocks at Merchant rank!");
                return true;
            }
            sendStatus(player, player.getUniqueId(), player.getName(), true);
            return true;
        }

        boolean isStaff = !(sender instanceof Player)
                || sender.isOp()
                || sender.hasPermission("duty.admin")
                || sender.hasPermission("duty.mod")
                || sender.hasPermission("iteminsurance.give");
        if (!isStaff) {
            sender.sendMessage(ChatColor.RED + "You can only check your own insurance time with /insurancetime.");
            return true;
        }

        String targetName = args[0];
        Player online = Bukkit.getPlayerExact(targetName);
        if (online != null) {
            sendStatus(sender, online.getUniqueId(), online.getName(),
                    sender instanceof Player p && p.getUniqueId().equals(online.getUniqueId()));
            return true;
        }

        @SuppressWarnings("deprecation")
        OfflinePlayer offline = Bukkit.getOfflinePlayer(targetName);
        if (offline.getUniqueId() != null) {
            sendStatus(sender, offline.getUniqueId(),
                    offline.getName() != null ? offline.getName() : targetName, false);
        } else {
            sender.sendMessage(ChatColor.RED + "Player not found: " + targetName);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            boolean isStaff = !(sender instanceof Player)
                    || sender.isOp()
                    || sender.hasPermission("duty.admin")
                    || sender.hasPermission("duty.mod");
            if (isStaff) {
                String prefix = args[0].toLowerCase(Locale.ROOT);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                        out.add(p.getName());
                    }
                }
                out.sort(String.CASE_INSENSITIVE_ORDER);
            }
        }
        return out;
    }
}
