package id.havoc;

import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.boss.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public final class HavocPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private final Map<String, Long> activeUntil = new HashMap<>();
    private final Map<String, Double> activeBoosts = new HashMap<>();
    private final Map<String, BossBar> bossBars = new HashMap<>();
    private final Map<String, BukkitTask> boostTasks = new HashMap<>();
    private BukkitTask teleportTask;
    private boolean teleportRunning = false;
    private boolean chatDisabled = false;
    private boolean warRunning = false;
    private BukkitTask warTask;
    private org.bukkit.configuration.file.FileConfiguration data;
    private final Map<UUID, Long> protectionEnds = new HashMap<>();
    private final Map<UUID, Long> protectionOffline = new HashMap<>();
    private final Set<UUID> protectionDisabled = new HashSet<>();
    private final Set<UUID> frozenPlayers = new HashSet<>();
    private final Map<UUID, BossBar> protectionBars = new HashMap<>();
    private final Map<UUID, Location> previousLocations = new HashMap<>();
    private BossBar shopBossBar;
    private long shopEndsAt = 0L;
    private BukkitTask shopTimerTask;
    private final Set<UUID> activeShopViewers = new HashSet<>();
    private String mainTitle() { return msg("gui.main.title", "&0ʀᴇǫᴜɪᴇᴍ Hardcore System"); }
    private String eventTitle() { return msg("gui.event.title", "&0Event"); }
    private String editorTitle() { return msg("gui.shop-editor.title", "&0Shop Editor - Input / Output"); }

    private FileConfiguration messages;
    private void loadMessages() {
        java.io.File file = new java.io.File(getDataFolder(), "message.yml");
        if (!file.exists()) saveResource("message.yml", false);
        messages = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        mergeDefaults(messages, org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(getResource("message.yml"))));
        try { messages.save(file); } catch (java.io.IOException ex) { getLogger().severe("Could not save message.yml: " + ex.getMessage()); }
    }
    private void mergeDefaults(org.bukkit.configuration.file.FileConfiguration target, org.bukkit.configuration.file.FileConfiguration defaults) {
        for (String key : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(key)) {
                if (!target.isConfigurationSection(key)) target.createSection(key);
            } else if (!target.contains(key)) {
                target.set(key, defaults.get(key));
            }
        }
    }
    private void loadData() {
        java.io.File file = new java.io.File(getDataFolder(), "data.yml");
        data = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        for (String id : data.getConfigurationSection("protection.remaining") == null ? Collections.<String>emptySet() : data.getConfigurationSection("protection.remaining").getKeys(false)) {
            try { protectionOffline.put(UUID.fromString(id), data.getLong("protection.remaining." + id)); } catch (IllegalArgumentException ignored) {}
        }
        for (String id : data.getStringList("protection.seen")) { try { protectionOffline.putIfAbsent(UUID.fromString(id), -1L); } catch (IllegalArgumentException ignored) {} }
        for (String id : data.getStringList("protection.disabled")) { try { protectionDisabled.add(UUID.fromString(id)); } catch (IllegalArgumentException ignored) {} }
        for (String id : data.getConfigurationSection("teleport.previous") == null ? Collections.<String>emptySet() : data.getConfigurationSection("teleport.previous").getKeys(false)) {
            try { Location loc = data.getLocation("teleport.previous." + id); if (loc != null) previousLocations.put(UUID.fromString(id), loc); } catch (IllegalArgumentException ignored) {}
        }
    }
    private void saveData() {
        if (data == null) return;
        for (Map.Entry<UUID, Long> entry : protectionOffline.entrySet()) data.set("protection.remaining." + entry.getKey(), entry.getValue());
        data.set("protection.disabled", protectionDisabled.stream().map(UUID::toString).toList());
        for (Map.Entry<UUID, Long> entry : protectionEnds.entrySet()) data.set("protection.remaining." + entry.getKey(), Math.max(0L, entry.getValue() - System.currentTimeMillis()));
        for (Map.Entry<UUID, Location> entry : previousLocations.entrySet()) data.set("teleport.previous." + entry.getKey(), entry.getValue());
        try { data.save(new java.io.File(getDataFolder(), "data.yml")); } catch (java.io.IOException ex) { getLogger().severe("Could not save data.yml: " + ex.getMessage()); }
    }
    private String msg(String path, String fallback) {
        String value = messages == null ? fallback : messages.getString(path, fallback);
        return value == null ? "" : color(value);
    }
    private void sendConfiguredMessage(CommandSender recipient, String message) {
        if (recipient != null && message != null && !message.isBlank()) recipient.sendMessage(message);
    }
    private void broadcastConfiguredMessage(String message) {
        if (message != null && !message.isBlank()) Bukkit.broadcastMessage(message);
    }
    private void playConfiguredSound(String path, Collection<? extends Player> players) {
        String raw = getConfig().getString("sounds." + path + ".sound", "");
        if (raw == null || raw.isBlank() || raw.equalsIgnoreCase("NONE")) return;
        try {
            Sound sound = Sound.valueOf(raw.toUpperCase(Locale.ROOT));
            float volume = (float) getConfig().getDouble("sounds." + path + ".volume", 1.0);
            float pitch = (float) getConfig().getDouble("sounds." + path + ".pitch", 1.0);
            for (Player player : players) if (player.isOnline()) player.playSound(player.getLocation(), sound, volume, pitch);
        } catch (IllegalArgumentException ex) {
            getLogger().warning("Unknown sound at sounds." + path + ": " + raw);
        }
    }

    @Override public void onEnable() {
        saveDefaultConfig();
        mergeDefaults(getConfig(), org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(getResource("config.yml"))));
        saveConfig();
        loadMessages();
        loadData();
        Objects.requireNonNull(getCommand("chat")).setExecutor(this);
        Objects.requireNonNull(getCommand("chat")).setTabCompleter(this);
        Objects.requireNonNull(getCommand("bisikan")).setExecutor(this);
        Objects.requireNonNull(getCommand("bisikan")).setTabCompleter(this);
        Objects.requireNonNull(getCommand("requiem")).setExecutor(this);
        Objects.requireNonNull(getCommand("requiem")).setTabCompleter(this);
        Objects.requireNonNull(getCommand("shop")).setExecutor(this);
        Objects.requireNonNull(getCommand("shop")).setTabCompleter(this);
        Objects.requireNonNull(getCommand("protect")).setExecutor(this);
        Objects.requireNonNull(getCommand("protect")).setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);
        for (Player online : Bukkit.getOnlinePlayers()) resumeProtection(online);
        getLogger().info("ʀᴇǫᴜɪᴇᴍ enabled.");
    }

    @Override public void onDisable() {
        bossBars.values().forEach(BossBar::removeAll);
        bossBars.clear();
        boostTasks.values().forEach(BukkitTask::cancel);
        boostTasks.clear();
        if (teleportTask != null) teleportTask.cancel();
        frozenPlayers.clear();
        if (shopBossBar != null) shopBossBar.removeAll();
        if (shopTimerTask != null) shopTimerTask.cancel();
        if (warTask != null) warTask.cancel();
        protectionBars.values().forEach(BossBar::removeAll);
        saveData();
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (cmd.equals("protect")) {
            if (!(sender instanceof Player player)) {
                sendConfiguredMessage(sender, msg("protection.player-only", "&cCommand ini hanya bisa digunakan pemain."));
                return true;
            }
            if (args.length != 1 || !args[0].equalsIgnoreCase("disable")) {
                sendConfiguredMessage(player, msg("protection.usage", "&cGunakan /protect disable"));
                return true;
            }
            UUID id = player.getUniqueId();
            if (protectionDisabled.contains(id)) {
                sendConfiguredMessage(player, msg("protection.already-disabled", "&eProtection akunmu sudah dinonaktifkan permanen."));
                return true;
            }
            Long activeEnd = protectionEnds.get(id);
            Long offlineRemaining = protectionOffline.get(id);
            boolean hasActiveProtection = (activeEnd != null && activeEnd > System.currentTimeMillis())
                    || (offlineRemaining != null && offlineRemaining > 0L);
            if (!hasActiveProtection) {
                sendConfiguredMessage(player, msg("protection.not-active", "&eKamu tidak memiliki protection yang sedang aktif."));
                return true;
            }
            protectionDisabled.add(id);
            protectionEnds.remove(id);
            protectionOffline.remove(id);
            BossBar bar = protectionBars.remove(id);
            if (bar != null) bar.removeAll();
            saveData();
            sendConfiguredMessage(player, msg("protection.self-disabled", "&aProtection akunmu berhasil dinonaktifkan permanen."));
            return true;
        }
        if (cmd.equals("chat")) {
            if (!sender.hasPermission("havoc.admin")) { sendConfiguredMessage(sender, msg("commands.no-permission", "&cKamu tidak punya izin.")); return true; }
            if (args.length != 1 || !(args[0].equalsIgnoreCase("enable") || args[0].equalsIgnoreCase("disable"))) { sendConfiguredMessage(sender, msg("chat.usage", "&cGunakan /chat <enable|disable>")); return true; }
            chatDisabled = args[0].equalsIgnoreCase("disable");
            broadcastConfiguredMessage(msg(chatDisabled ? "chat.disabled" : "chat.enabled", chatDisabled ? "&cChat publik dinonaktifkan." : "&aChat publik diaktifkan."));
            return true;
        }
        if (cmd.equals("bisikan")) {
            if (args.length == 0) { sendConfiguredMessage(sender, msg("bisikan.usage", "&cGunakan /bisikan <pesan>")); return true; }
            String whisper = color(String.join(" ", args));
            for (Player online : Bukkit.getOnlinePlayers()) online.sendTitle(msg("bisikan.title", "&7ʙisikan"), whisper, 10, 60, 10);
            broadcastConfiguredMessage(msg("bisikan.announcement", "&8[ʙisikan] &7%text%").replace("%text%", whisper));
            playConfiguredSound("bisikan", Bukkit.getOnlinePlayers());
            return true;
        }
        if (cmd.equals("shop")) {
            if (args.length > 0 && args[0].equalsIgnoreCase("stop")) {
                if (!sender.hasPermission("havoc.admin")) {
                    sendConfiguredMessage(sender, msg("commands.no-permission", "&cKamu tidak punya izin."));
                    return true;
                }
                stopShopEvent(sender);
                return true;
            }
            if (args.length > 0 && args[0].equalsIgnoreCase("edit")) {
                if (!sender.hasPermission("havoc.admin")) {
                    sendConfiguredMessage(sender, msg("commands.no-permission", "&cKamu tidak punya izin."));
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    sendConfiguredMessage(sender, msg("commands.player-only", "&cCommand ini hanya bisa digunakan pemain."));
                    return true;
                }
                openShopEditor(player);
                return true;
            }
            if (args.length > 0) {
                sendConfiguredMessage(sender, msg("commands.shop-usage", "&cPenggunaan: /shop, /shop edit, atau /shop stop"));
                return true;
            }
            if (!(sender instanceof Player player)) {
                sendConfiguredMessage(sender, msg("commands.player-only", "&cShop hanya bisa dibuka oleh pemain."));
                return true;
            }
            if (!isShopActive()) {
                sendConfiguredMessage(player, msg("shop.not-active", "&cShop event sedang tidak aktif."));
                return true;
            }
            openShop(player);
            return true;
        }

        if (!sender.hasPermission("havoc.admin")) {
            sendConfiguredMessage(sender, msg("commands.no-permission", "&cKamu tidak punya izin."));
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            mergeDefaults(getConfig(), org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(getResource("config.yml"))));
            saveConfig();
            loadMessages();
            sendConfiguredMessage(sender, msg("commands.reload", "&aConfig dan message.yml berhasil di-reload."));
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("protect")) {
            if (args.length != 3 || !args[1].equalsIgnoreCase("disable")) {
                sendConfiguredMessage(sender, msg("protection.usage", "&cGunakan /rq protect disable <player>")); return true;
            }
            UUID id = Bukkit.getOfflinePlayer(args[2]).getUniqueId();
            if (protectionDisabled.contains(id)) { sendConfiguredMessage(sender, msg("protection.already-disabled", "&eProtection sudah dinonaktifkan permanen.")); return true; }
            protectionDisabled.add(id); protectionEnds.remove(id); protectionOffline.remove(id);
            BossBar bar = protectionBars.remove(id); if (bar != null) bar.removeAll();
            List<String> seen = data.getStringList("protection.seen");
            if (!seen.contains(id.toString())) seen.add(id.toString());
            data.set("protection.seen", seen); saveData();
            Player online = Bukkit.getPlayer(id);
            if (online != null) sendConfiguredMessage(online, msg("protection.disabled-target", "&cProtection akunmu dinonaktifkan permanen oleh admin."));
            sendConfiguredMessage(sender, msg("protection.disabled", "&aProtection %player% dinonaktifkan permanen.").replace("%player%", args[2]));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("war")) { startWar(sender); return true; }
        if (args.length >= 1 && args[0].equalsIgnoreCase("rp")) {
            if (args.length == 2 && args[1].equalsIgnoreCase("nsc")) { startRoleplay(sender, "normal"); return true; }
            if (args.length == 2 && args[1].equalsIgnoreCase("sc")) { startRoleplay(sender, "script"); return true; }
            if (args.length == 2 && args[1].equalsIgnoreCase("done")) { finishRoleplay(sender); return true; }
            sendConfiguredMessage(sender, msg("roleplay.usage", "&cGunakan /rq rp <nsc|sc|done>")); return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("tp")) {
            if (!(sender instanceof Player p)) { sendConfiguredMessage(sender, msg("commands.player-only", "&cCommand ini hanya bisa digunakan pemain.")); return true; }
            if (args[1].equalsIgnoreCase("all")) { startMassTeleport(sender, p.getLocation().clone()); return true; }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) sendConfiguredMessage(sender, msg("commands.player-not-found", "&cPlayer tidak ditemukan atau sedang offline."));
            else startMassTeleport(sender, p.getLocation().clone(), Collections.singletonList(target));
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("tpback")) {
            if (args[1].equalsIgnoreCase("all")) startTeleportBack(sender, new ArrayList<>(Bukkit.getOnlinePlayers()));
            else {
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) sendConfiguredMessage(sender, msg("commands.player-not-found", "&cPlayer tidak ditemukan atau sedang offline."));
                else startTeleportBack(sender, Collections.singletonList(target));
            }
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("shop") && args[1].equalsIgnoreCase("stop")) {
            stopShopEvent(sender);
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("shop") && args[1].equalsIgnoreCase("start")) {
            startShopEvent(sender);
            return true;
        }
        if (args.length >= 3 && args[0].equalsIgnoreCase("event")) {
            String type = args[1].toLowerCase(Locale.ROOT);
            String action = args[2].toLowerCase(Locale.ROOT);
            if (!type.equals("mending") && !type.equals("totem")) {
                sendConfiguredMessage(sender, msg("commands.event-usage", "&cGunakan: /requiem event <mending|totem> <start|stop>"));
                return true;
            }
            if (action.equals("stop")) stopBoost(type, sender);
            else if (action.equals("start")) startBoost(type, sender);
            else sendConfiguredMessage(sender, msg("commands.event-usage", "&cGunakan: /requiem event <mending|totem> <start|stop>"));
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("tpall")) {
            if (args.length == 4) {
                try {
                    double x = Double.parseDouble(args[1]);
                    double y = Double.parseDouble(args[2]);
                    double z = Double.parseDouble(args[3]);
                    World world = sender instanceof Player player ? player.getWorld() : Bukkit.getWorld(getConfig().getString("teleport.world", "world"));
                    if (world == null) { sendConfiguredMessage(sender, msg("commands.world-not-found", "&cWorld tujuan tidak ditemukan.")); return true; }
                    startMassTeleport(sender, new Location(world, x, y, z));
                } catch (NumberFormatException ex) {
                    sendConfiguredMessage(sender, msg("commands.invalid-coordinates", "&cKoordinat harus berupa angka. Gunakan /requiem tpall <x> <y> <z> atau /requiem tpall <player>"));
                }
                return true;
            }
            if (args.length == 2 && args[1].equalsIgnoreCase("here")) {
                if (!(sender instanceof Player player)) {
                    sendConfiguredMessage(sender, msg("commands.player-only", "&cCommand ini hanya bisa digunakan pemain."));
                    return true;
                }
                startMassTeleport(sender, player.getLocation().clone());
                return true;
            }
            if (args.length == 2) {
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) sendConfiguredMessage(sender, msg("commands.player-not-found", "&cPlayer tidak ditemukan atau sedang offline."));
                else startMassTeleport(sender, target.getLocation().clone());
                return true;
            }
            sendConfiguredMessage(sender, msg("commands.tpall-usage", "&cGunakan: /requiem tpall <x> <y> <z> atau /requiem tpall <player|here>"));
            return true;
        }
        if (args.length > 0) {
            sendConfiguredMessage(sender, msg("commands.havoc-usage", "&cPenggunaan: /requiem [reload|event|roleplay|tpall]"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sendConfiguredMessage(sender, msg("commands.player-only", "&cCommand ini hanya bisa digunakan pemain."));
            return true;
        }
        openMain(player);
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("protect")) {
            if (args.length == 1) return Collections.singletonList("disable").stream()
                    .filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
            return Collections.emptyList();
        }
        if (command.getName().equalsIgnoreCase("shop")) {
            if (args.length == 1 && sender.hasPermission("havoc.admin"))
                return Arrays.asList("edit", "stop").stream()
                        .filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
            return Collections.emptyList();
        }
        if (!sender.hasPermission("havoc.admin")) return Collections.emptyList();
        if (command.getName().equalsIgnoreCase("chat") && args.length == 1) return Arrays.asList("enable", "disable").stream().filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (command.getName().equalsIgnoreCase("bisikan")) return Collections.emptyList();
        if (args.length == 1) return Arrays.asList("reload", "event", "roleplay", "war", "shop", "tp", "tpback", "tpall", "protect").stream().filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && args[0].equalsIgnoreCase("protect")) return Collections.singletonList("disable");
        if (args.length == 3 && args[0].equalsIgnoreCase("protect") && args[1].equalsIgnoreCase("disable")) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        if (args.length == 2 && args[0].equalsIgnoreCase("rp")) return Arrays.asList("nsc", "sc", "done");
        if (args.length == 2 && (args[0].equalsIgnoreCase("tp") || args[0].equalsIgnoreCase("tpback"))) { List<String> names = new ArrayList<>(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList()); names.add("all"); return names; }
        if (args.length == 2 && args[0].equalsIgnoreCase("event")) return Arrays.asList("mending", "totem");
        if (args.length == 2 && args[0].equalsIgnoreCase("shop")) return Arrays.asList("start", "stop");
        if (args.length == 3 && args[0].equalsIgnoreCase("event")) return Arrays.asList("start", "stop");
        if (args.length == 2 && args[0].equalsIgnoreCase("tpall")) { List<String> names = new ArrayList<>(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList()); names.add("here"); return names; }
        return Collections.emptyList();
    }

    private String color(String s) { return ChatColor.translateAlternateColorCodes('&', s); }
    private ItemStack item(Material material, String name, String... lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(color(name));
        List<String> lines = new ArrayList<>();
        for (String line : lore) lines.add(color(line));
        meta.setLore(lines);
        stack.setItemMeta(meta);
        return stack;
    }

    private void openMain(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, mainTitle());
        inv.setItem(10, item(Material.ENDER_PEARL, msg("gui.main.teleport.name", "&bTeleport All"), msg("gui.main.teleport.lore", "&7Panggil semua pemain ke lokasimu.")));
        inv.setItem(11, item(Material.NETHER_STAR, msg("gui.main.event.name", "&6Event"), msg("gui.main.event.lore", "&7Atur chance dan mulai boost event.")));
        inv.setItem(12, item(Material.RED_BANNER, msg("gui.main.war.name", "&cWar Countdown"), msg("gui.main.war.lore", "&7Mulai countdown perang 5 detik.")));
        inv.setItem(13, item(Material.WRITABLE_BOOK, msg("gui.main.roleplay-script.name", "&dRoleplay Script"), msg("gui.main.roleplay-script.lore", "&7Mulai roleplay versi script.")));
        inv.setItem(14, item(Material.FIREWORK_ROCKET, msg("gui.main.roleplay-done.name", "&aRoleplay Done"), msg("gui.main.roleplay-done.lore", "&7Akhiri sesi roleplay.")));
        inv.setItem(15, item(Material.WRITABLE_BOOK, msg("gui.main.roleplay.name", "&dRoleplay"), msg("gui.main.roleplay.lore", "&7Mulai pengumuman roleplay.")));
        inv.setItem(16, item(Material.BOOK, msg("gui.main.chat.name", "&eChat Toggle"), msg("gui.main.chat.lore", "&7Status: %status%").replace("%status%", msg(chatDisabled ? "chat.status-disabled" : "chat.status-enabled", chatDisabled ? "&cDisabled" : "&aEnabled"))));
        inv.setItem(22, item(Material.RECOVERY_COMPASS, msg("gui.main.tpback.name", "&bTeleport Back"), msg("gui.main.tpback.lore", "&7Kembalikan semua pemain ke lokasi sebelumnya.")));
        fill(inv);
        p.openInventory(inv);
    }

    private void openEvent(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, eventTitle());
        inv.setItem(10, item(Material.ENCHANTED_BOOK, msg("gui.event.mending-start.name", "&bMending Boost"), msg("gui.event.mending-start.lore", "&7Mulai event boost Mending.")));
        inv.setItem(11, item(Material.BARRIER, msg("gui.event.mending-stop.name", "&cStop Mending"), msg("gui.event.mending-stop.lore", "&7Hentikan event Mending.")));
        inv.setItem(12, item(Material.TOTEM_OF_UNDYING, msg("gui.event.totem-start.name", "&eTotem Boost"), msg("gui.event.totem-start.lore", "&7Mulai event boost Totem.")));
        inv.setItem(13, item(Material.BARRIER, msg("gui.event.totem-stop.name", "&cStop Totem"), msg("gui.event.totem-stop.lore", "&7Hentikan event Totem.")));
        inv.setItem(14, item(Material.PAPER, msg("gui.event.mending-chance.name", "&bChance Mending"), msg("gui.event.mending-chance.lore", "&7Saat ini: &f%chance%" ).replace("%chance%", String.valueOf(getConfig().getDouble("fishing.mending-chance")) + "%"), msg("gui.event.chance.decrease", "&cKlik kiri: -0.1% | Shift+kiri: -1%"), msg("gui.event.chance.increase", "&aKlik kanan: +0.1% | Shift+kanan: +1%")));
        inv.setItem(16, item(Material.TOTEM_OF_UNDYING, msg("gui.event.totem-chance.name", "&eChance Totem"), msg("gui.event.totem-chance.lore", "&7Saat ini: &f%chance%").replace("%chance%", String.valueOf(getConfig().getDouble("evoker.totem-chance")) + "%"), msg("gui.event.chance.decrease", "&cKlik kiri: -0.1% | Shift+kiri: -1%"), msg("gui.event.chance.increase", "&aKlik kanan: +0.1% | Shift+kanan: +1%")));
        inv.setItem(22, item(Material.EMERALD, msg("gui.event.shop-start.name", "&aBarter Shop Event"), msg("gui.event.shop-start.lore", "&7Mulai event shop untuk semua pemain.")));
        fill(inv);
        p.openInventory(inv);
    }

    private void startWar(CommandSender sender) {
        if (warRunning) {
            sendConfiguredMessage(sender, msg("war.busy", "&cCountdown perang sedang berjalan."));
            return;
        }
        warRunning = true;
        broadcastConfiguredMessage(msg("war.announcement", "&c[ʀᴇǫᴜɪᴇᴍ] Countdown perang dimulai!"));
        warTask = new BukkitRunnable() {
            private int count = 5;
            @Override public void run() {
                if (count > 0) {
                    String title = msg("war.countdown.title", "&c%count%").replace("%count%", String.valueOf(count));
                    String subtitle = msg("war.countdown.subtitle", "&7Bersiaplah!");
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        player.sendTitle(title, subtitle, 0, 20, 0);
                    }
                    playConfiguredSound("war-countdown", Bukkit.getOnlinePlayers());
                    count--;
                    return;
                }
                for (Player player : Bukkit.getOnlinePlayers()) {
                    player.sendTitle(msg("war.start.title", "&4PERANG DIMULAI"),
                            msg("war.start.subtitle", "&cBertarunglah!"), 10, 60, 10);
                    player.getWorld().strikeLightningEffect(player.getLocation());
                }
                playConfiguredSound("war-start", Bukkit.getOnlinePlayers());\n                playConfiguredSound("war-end", Bukkit.getOnlinePlayers());
                broadcastConfiguredMessage(msg("war.started-announcement", "&c[ʀᴇǫᴜɪᴇᴍ] PERANG DIMULAI!"));
                warRunning = false;
                warTask = null;
                cancel();
            }
        }.runTaskTimer(this, 0L, 20L);
        sendConfiguredMessage(sender, msg("war.started", "&aCountdown perang dimulai."));
    }

    private void startRoleplay(CommandSender sender, String mode) {
        String root = mode.equals("script") ? "roleplay.script." : "roleplay.";
        broadcastConfiguredMessage(msg(root + "announcement", "&5[ʀᴇǫᴜɪᴇᴍ] &dEvent Roleplay dimulai!"));
        for (Player online : Bukkit.getOnlinePlayers()) online.sendTitle(msg(root + "title", "&5ROLEPLAY"), msg(root + "subtitle", "&dPersiapkan karakter kalian!"), 10, 60, 10);
        playConfiguredSound(mode.equals("script") ? "roleplay-script" : "roleplay", Bukkit.getOnlinePlayers());
        chatDisabled = true;
        broadcastConfiguredMessage(msg("chat.disabled", "&cChat publik dinonaktifkan."));
        sendConfiguredMessage(sender, msg("roleplay.started", "&aRoleplay berhasil dimulai."));
    }
    private void finishRoleplay(CommandSender sender) {
        for (Player p : Bukkit.getOnlinePlayers()) p.sendTitle(msg("roleplay.done.title", "&aROLEPLAY SELESAI"), msg("roleplay.done.subtitle", "&fTerima kasih telah berpartisipasi."), 10, 60, 10);
        playConfiguredSound("roleplay-done", Bukkit.getOnlinePlayers());
        chatDisabled = false;
        broadcastConfiguredMessage(msg("chat.enabled", "&aChat publik diaktifkan."));
        sendConfiguredMessage(sender, msg("roleplay.done.started", "&aRoleplay ditandai selesai."));
    }
    private void startTeleportBack(CommandSender sender, List<Player> requestedPlayers) {
        if (teleportRunning) {
            sendConfiguredMessage(sender, msg("teleport.busy", "&cʀᴇǫᴜɪᴇᴍ Teleport sedang berjalan."));
            return;
        }
        Map<UUID, Location> destinations = new LinkedHashMap<>();
        List<Player> recipients = new ArrayList<>();
        for (Player player : requestedPlayers) {
            Location previous = previousLocations.get(player.getUniqueId());
            if (previous != null && previous.getWorld() != null) {
                recipients.add(player);
                destinations.put(player.getUniqueId(), previous.clone());
            } else {
                sendConfiguredMessage(player, msg("teleport.no-back", "&cLokasi sebelumnya tidak ditemukan."));
            }
        }
        if (recipients.isEmpty()) {
            sendConfiguredMessage(sender, msg("teleport.no-back", "&cTidak ada lokasi sebelumnya yang tersimpan."));
            return;
        }

        List<String> actionbarMessages = messages.getStringList("teleport.back-actionbar.messages");
        if (actionbarMessages.isEmpty()) actionbarMessages = messages.getStringList("teleport.actionbar.messages");
        if (actionbarMessages.isEmpty()) actionbarMessages = Arrays.asList("&6Incoming transmission...", "&fReturning players to previous locations.", "&cPrepare for return...");
        final List<String> sequence = new ArrayList<>(actionbarMessages);
        teleportRunning = true;
        final long startedAt = System.currentTimeMillis();
        final long minimumDelayMillis = Math.max(0, getConfig().getInt("teleport.delay-seconds", 10)) * 1000L;
        int darknessDuration = Math.max(0, getConfig().getInt("teleport.effects.darkness.duration-seconds", 5));
        int darknessLevel = Math.max(0, getConfig().getInt("teleport.effects.darkness.amplifier", 0));
        int levitationDuration = Math.max(0, getConfig().getInt("teleport.effects.levitation.duration-seconds", 3));
        int levitationLevel = Math.max(0, getConfig().getInt("teleport.effects.levitation.amplifier", 0));
        applyTeleportEffects(recipients);
        playConfiguredSound("tpback-start", recipients);
        broadcastConfiguredMessage(msg("teleport.back-announcement", "&6[ʀᴇǫᴜɪᴇᴍ] Mengembalikan pemain ke lokasi sebelumnya."));
        int speed = Math.max(1, getConfig().getInt("teleport.actionbar.typing-speed-ticks", 2));
        int pause = Math.max(0, getConfig().getInt("teleport.actionbar.pause-between-ticks", 20));
        teleportTask = new BukkitRunnable() {
            int messageIndex = 0, charIndex = 0, waitTicks = 0, characterCooldown = 0;
            @Override public void run() {
                if (messageIndex >= sequence.size()) {
                    if (System.currentTimeMillis() - startedAt < minimumDelayMillis) {
                        String finalMessage = color(sequence.get(sequence.size() - 1));
                        for (Player player : recipients) if (player.isOnline()) player.sendActionBar(finalMessage);
                        return;
                    }
                    for (Player player : recipients) {
                        if (!player.isOnline()) continue;
                        Location destination = destinations.get(player.getUniqueId());
                        if (destination != null && destination.getWorld() != null) {
                            frozenPlayers.remove(player.getUniqueId());
                            player.teleport(destination);
                            previousLocations.remove(player.getUniqueId());
                            data.set("teleport.previous." + player.getUniqueId(), null);
                            sendConfiguredMessage(player, msg("teleport.back", "&aKembali ke lokasi sebelumnya."));
                        }
                    }
                    saveData();
                    String title = msg("teleport.back-completion.title", msg("teleport.completion.title", "&c&lʀᴇǫᴜɪᴇᴍ"));
                    String subtitle = msg("teleport.back-completion.subtitle", msg("teleport.completion.subtitle", "&fYou have been teleported!"));
                    int fadeIn = Math.max(0, getConfig().getInt("teleport.completion.fade-in", 10));
                    int stay = Math.max(0, getConfig().getInt("teleport.completion.stay", 50));
                    int fadeOut = Math.max(0, getConfig().getInt("teleport.completion.fade-out", 10));
                    for (Player player : recipients) if (player.isOnline()) player.sendTitle(title, subtitle, fadeIn, stay, fadeOut);
                    broadcastConfiguredMessage(msg("teleport.back-completed-announcement", "&a[ʀᴇǫᴜɪᴇᴍ] Pemain berhasil dikembalikan."));
                    playConfiguredSound("tpback-end", recipients);\n                    playConfiguredSound("tpback-end", recipients);
                    teleportRunning = false;
                    teleportTask = null;
                    cancel();
                    return;
                }
                String message = sequence.get(messageIndex);
                if (waitTicks > 0) { waitTicks--; return; }
                if (characterCooldown > 0) { characterCooldown--; return; }
                if (charIndex <= message.length()) {
                    String rendered = color(message.substring(0, charIndex));
                    for (Player player : recipients) if (player.isOnline()) player.sendActionBar(rendered);
                    charIndex++;
                    characterCooldown = speed - 1;
                } else {
                    messageIndex++;
                    charIndex = 0;
                    waitTicks = pause;
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void teleportBack(Player player) {
        Location previous = previousLocations.remove(player.getUniqueId());
        if (previous == null || previous.getWorld() == null) { sendConfiguredMessage(player, msg("teleport.no-back", "&cLokasi sebelumnya tidak ditemukan.")); return; }
        player.teleport(previous); sendConfiguredMessage(player, msg("teleport.back", "&aKembali ke lokasi sebelumnya."));
        data.set("teleport.previous." + player.getUniqueId(), null); saveData();
    }

    private void fill(Inventory inv) {
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < inv.getSize(); i++) if (inv.getItem(i) == null) inv.setItem(i, pane);
    }

    @EventHandler public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String title = e.getView().getTitle();

        // Biarkan inventory Merchant bawaan Minecraft menangani transaksi secara native.
        if (activeShopViewers.contains(p.getUniqueId()) && e.getView().getTopInventory() instanceof MerchantInventory) {
            if (!isShopActive()) {
                e.setCancelled(true);
                p.closeInventory();
                sendConfiguredMessage(p, msg("shop.closed", "&cShop event sudah berakhir."));
            }
            return;
        }

        if (title.equals(editorTitle())) {
            // Editor sengaja membolehkan pemain memindahkan item ke/dari inventory editor.
            if (e.getClickedInventory() == null) return;
            if (e.isShiftClick() || (e.getClickedInventory() == e.getView().getTopInventory() && e.getRawSlot() == 4)) e.setCancelled(true);
            return;
        }
        if (!title.equals(mainTitle()) && !title.equals(eventTitle())) return;
        e.setCancelled(true);
        if (e.getCurrentItem() == null || e.getCurrentItem().getType() == Material.GRAY_STAINED_GLASS_PANE) return;
        if (title.equals(mainTitle())) {
            if (e.getRawSlot() == 10) { p.closeInventory(); startMassTeleport(p, p.getLocation().clone()); }
            else if (e.getRawSlot() == 11) openEvent(p);
            else if (e.getRawSlot() == 12) { p.closeInventory(); startWar(p); }
            else if (e.getRawSlot() == 13) { p.closeInventory(); startRoleplay(p, "script"); }
            else if (e.getRawSlot() == 14) { p.closeInventory(); finishRoleplay(p); }
            else if (e.getRawSlot() == 15) { p.closeInventory(); startRoleplay(p, "normal"); }
            else if (e.getRawSlot() == 16) { chatDisabled = !chatDisabled; broadcastConfiguredMessage(msg(chatDisabled ? "chat.disabled" : "chat.enabled", chatDisabled ? "&cChat publik dinonaktifkan." : "&aChat publik diaktifkan.")); openMain(p); }
            else if (e.getRawSlot() == 22) { p.closeInventory(); startTeleportBack(p, new ArrayList<>(Bukkit.getOnlinePlayers())); }
            return;
        }
        if (!title.equals(eventTitle())) return;
        int slot = e.getRawSlot();
        if (slot == 10) startBoost("mending", p);
        else if (slot == 11) stopBoost("mending", p);
        else if (slot == 12) startBoost("totem", p);
        else if (slot == 13) stopBoost("totem", p);
        else if (slot == 22) startShopEvent(p);
        else if (slot == 14 || slot == 16) {
            String path = slot == 14 ? "fishing.mending-chance" : "evoker.totem-chance";
            if (!e.isLeftClick() && !e.isRightClick()) return;
            double delta = e.isShiftClick() ? 1.0 : 0.1;
            if (e.isLeftClick()) delta = -delta;
            double value = Math.max(0.0, Math.min(100.0, getConfig().getDouble(path) + delta));
            getConfig().set(path, Math.round(value * 10.0) / 10.0);
            saveConfig();
            openEvent(p);
        }
    }


    @EventHandler public void onInventoryDrag(InventoryDragEvent e) {
        String title = e.getView().getTitle();
        if (title.equals(editorTitle()) && e.getRawSlots().contains(4)) {
            e.setCancelled(true);
        }
    }

    @EventHandler public void onPlayerJoin(PlayerJoinEvent e) {
        Player player = e.getPlayer();
        resumeProtection(player);
        if (shopBossBar != null && isShopActive()) shopBossBar.addPlayer(player);
        for (BossBar bar : bossBars.values()) bar.addPlayer(player);
    }

    @EventHandler public void onEditorClose(InventoryCloseEvent e) {
        if (e.getInventory() instanceof MerchantInventory) activeShopViewers.remove(e.getPlayer().getUniqueId());
        if (!e.getView().getTitle().equals(editorTitle())) return;
        Inventory inv = e.getInventory();
        getConfig().set("shop.offers", null);
        int offer = 0;
        for (int row = 1; row <= 4; row++) {
            for (int pair = 0; pair < 4; pair++) {
                int inputSlot = row * 9 + pair * 2;
                int outputSlot = inputSlot + 1;
                ItemStack input = inv.getItem(inputSlot);
                ItemStack output = inv.getItem(outputSlot);
                if (isRealItem(input) && isRealItem(output)) {
                    String base = "shop.offers." + offer;
                    getConfig().set(base + ".input", input.clone());
                    getConfig().set(base + ".output", output.clone());
                    offer++;
                }
            }
        }
        saveConfig();
        sendConfiguredMessage(e.getPlayer(), msg("editor.saved", "&aShop berhasil disimpan! &f%amount% trade tersimpan.").replace("%amount%", String.valueOf(offer)));
    }

    private boolean isRealItem(ItemStack stack) {
        return stack != null && !stack.getType().isAir();
    }

    private void openShopEditor(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, editorTitle());
        inv.setItem(4, item(Material.WRITABLE_BOOK, msg("editor.instructions.name", "&eCara mengatur shop"), msg("editor.instructions.description", "&7Isi setiap pasangan slot:"), msg("editor.instructions.input", "&fSlot kiri = item yang dibayar"), msg("editor.instructions.output", "&fSlot kanan = item yang diterima"), msg("editor.instructions.example", "&7Contoh: Emerald -> Diamond"), msg("editor.instructions.close", "&aTutup menu untuk menyimpan."), msg("editor.instructions.limit", "&8Maksimal 16 trade.")));
        ConfigurationSection offers = getConfig().getConfigurationSection("shop.offers");
        if (offers != null) {
            int index = 0;
            for (String key : offers.getKeys(false)) {
                if (index >= 16) break;
                int row = 1 + index / 4;
                int pair = index % 4;
                int slot = row * 9 + pair * 2;
                inv.setItem(slot, offers.getItemStack(key + ".input"));
                inv.setItem(slot + 1, offers.getItemStack(key + ".output"));
                index++;
            }
        }
        p.openInventory(inv);
    }

    private boolean isShopActive() { return shopEndsAt > System.currentTimeMillis(); }

    private void stopShopEvent(CommandSender sender) {
        if (!isShopActive()) {
            sendConfiguredMessage(sender, msg("shop.not-active", "&cBarter Shop event sedang tidak aktif."));
            return;
        }

        shopEndsAt = 0L;
        if (shopTimerTask != null) {
            shopTimerTask.cancel();
            shopTimerTask = null;
        }
        if (shopBossBar != null) {
            shopBossBar.removeAll();
            shopBossBar = null;
        }

        for (UUID viewerId : new HashSet<>(activeShopViewers)) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null) {
                viewer.closeInventory();
                sendConfiguredMessage(viewer, msg("shop.stopped-viewer", "&cBarter Shop event dihentikan oleh admin."));
            }
        }
        activeShopViewers.clear();

        broadcastConfiguredMessage(msg("shop.event.stopped-announcement", "&c[ʀᴇǫᴜɪᴇᴍ] Barter Shop dihentikan oleh admin."));\n        playConfiguredSound("shop-close", Bukkit.getOnlinePlayers());
        sendConfiguredMessage(sender, msg("shop.stopped", "&aBarter Shop event berhasil dihentikan."));
    }

    private void startShopEvent(CommandSender starter) {
        int duration = Math.max(1, getConfig().getInt("shop.event.duration-seconds", 3600));
        shopEndsAt = System.currentTimeMillis() + duration * 1000L;
        if (shopTimerTask != null) shopTimerTask.cancel();
        if (shopBossBar != null) shopBossBar.removeAll();
        shopBossBar = Bukkit.createBossBar("", BarColor.GREEN, BarStyle.SOLID);
        Bukkit.getOnlinePlayers().forEach(shopBossBar::addPlayer);
        broadcastConfiguredMessage(msg("shop.event.announcement", "&a[ʀᴇǫᴜɪᴇᴍ] Barter Shop dibuka!"));
        String title = msg("shop.event.title", "&aBARTER SHOP");
        String subtitle = msg("shop.event.subtitle", "&eGunakan /shop untuk barter!");
        for (Player online : Bukkit.getOnlinePlayers()) online.sendTitle(title, subtitle, 10, 60, 10);
        final long end = shopEndsAt;
        shopTimerTask = new BukkitRunnable() {
            @Override public void run() {
                long millis = Math.max(0L, end - System.currentTimeMillis());
                long seconds = (millis + 999L) / 1000L;
                if (seconds <= 0L) {
                    shopEndsAt = 0L;
                    if (shopBossBar != null) shopBossBar.removeAll();
                    shopBossBar = null;
                    shopTimerTask = null;
                    broadcastConfiguredMessage(msg("shop.event.ended-announcement", "&c[ʀᴇǫᴜɪᴇᴍ] Barter Shop telah ditutup."));\n                    playConfiguredSound("shop-close", Bukkit.getOnlinePlayers());
                    for (UUID viewerId : new HashSet<>(activeShopViewers)) {
                        Player viewer = Bukkit.getPlayer(viewerId);
                        if (viewer != null) viewer.closeInventory();
                    }
                    activeShopViewers.clear();
                    cancel();
                    return;
                }
                long h = seconds / 3600L, m = (seconds % 3600L) / 60L, sec = seconds % 60L;
                String timer = String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, sec);
                String text = messages.getString("shop.event.bossbar", "&aBarter Shop");
                shopBossBar.setTitle(color(text + " &8| &f" + timer));
                shopBossBar.setProgress(Math.max(0.0, Math.min(1.0, millis / (duration * 1000.0))));
            }
        }.runTaskTimer(this, 0L, 20L);
        sendConfiguredMessage(starter, msg("shop.event.started", "&aBarter Shop event berhasil dimulai. Semua pemain sekarang bisa memakai /shop."));
        playConfiguredSound("shop-open", Bukkit.getOnlinePlayers());
    }

    private void openShop(Player p) {
        if (!isShopActive()) {
            sendConfiguredMessage(p, msg("shop.not-active", "&cShop event sedang tidak aktif."));
            return;
        }

        Merchant merchant = Bukkit.createMerchant(msg("gui.barter-shop.title", "&aʀᴇǫᴜɪᴇᴍ Barter Shop"));
        List<MerchantRecipe> recipes = new ArrayList<>();
        ConfigurationSection offers = getConfig().getConfigurationSection("shop.offers");
        if (offers != null) {
            for (String key : offers.getKeys(false)) {
                ItemStack input = offers.getItemStack(key + ".input");
                ItemStack output = offers.getItemStack(key + ".output");
                if (!isRealItem(input) || !isRealItem(output)) continue;

                MerchantRecipe recipe = new MerchantRecipe(output.clone(), Integer.MAX_VALUE);
                recipe.setIngredients(Collections.singletonList(input.clone()));
                recipe.setExperienceReward(false);
                recipe.setVillagerExperience(0);
                recipe.setPriceMultiplier(0.0f);
                recipe.setDemand(0);
                recipes.add(recipe);
            }
        }

        if (recipes.isEmpty()) {
            sendConfiguredMessage(p, msg("shop.no-trades", "&cBelum ada trade yang tersedia. Admin bisa mengaturnya dengan /shop edit."));
            return;
        }

        merchant.setRecipes(recipes);
        p.openMerchant(merchant, true);
        activeShopViewers.add(p.getUniqueId());
        playConfiguredSound("shop-open", Collections.singletonList(p));
    }

    private String pretty(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        if (meta != null && meta.hasDisplayName()) return ChatColor.stripColor(meta.getDisplayName());
        String name = stack.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }

    private void startBoost(String type, CommandSender initiator) {
        String path = "events." + type + ".";
        int duration = Math.max(1, getConfig().getInt(path + "duration-seconds", 3600));
        double boost = getConfig().getDouble(path + "boost", 5.0);
        activeUntil.put(type, System.currentTimeMillis() + duration * 1000L);
        activeBoosts.put(type, boost);
        BukkitTask previousTask = boostTasks.remove(type);
        if (previousTask != null) previousTask.cancel();
        broadcastConfiguredMessage(msg("events." + type + ".announcement", ""));
        String title = msg("events." + type + ".title", "");
        String subtitle = msg("events." + type + ".subtitle", "");
        for (Player online : Bukkit.getOnlinePlayers()) online.sendTitle(title, subtitle, 10, 60, 10);

        BossBar old = bossBars.remove(type);
        if (old != null) old.removeAll();
        String bossbarText = messages.getString("events." + type + ".bossbar", "&6ʀᴇǫᴜɪᴇᴍ Boost");
        BossBar bar = Bukkit.createBossBar("", 
                type.equals("mending") ? BarColor.PURPLE : BarColor.YELLOW, BarStyle.SOLID);
        Bukkit.getOnlinePlayers().forEach(bar::addPlayer);
        bossBars.put(type, bar);

        final long endTime = System.currentTimeMillis() + duration * 1000L;
        BukkitTask task = new BukkitRunnable() {
            @Override public void run() {
                long millisLeft = Math.max(0L, endTime - System.currentTimeMillis());
                long secondsLeft = (millisLeft + 999L) / 1000L;
                if (secondsLeft <= 0L) {
                    activeUntil.remove(type);
                    activeBoosts.remove(type);
                    bar.removeAll();
                    bossBars.remove(type);
                    boostTasks.remove(type);
                    broadcastConfiguredMessage(msg("events." + type + ".ended-announcement", "&c[ʀᴇǫᴜɪᴇᴍ] Event " + type + " telah berakhir."));
                    cancel();
                    return;
                }

                long hours = secondsLeft / 3600L;
                long minutes = (secondsLeft % 3600L) / 60L;
                long seconds = secondsLeft % 60L;
                String timer = String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds);
                bar.setTitle(color(bossbarText + " &8| &f" + timer));
                bar.setProgress(Math.max(0.0, Math.min(1.0, millisLeft / (duration * 1000.0))));
            }
        }.runTaskTimer(this, 0L, 20L);
        boostTasks.put(type, task);
        sendConfiguredMessage(initiator, msg("events." + type + ".started", "&aEvent boost berhasil dimulai."));
        playConfiguredSound(type, Bukkit.getOnlinePlayers());
    }

    private void stopBoost(String type, CommandSender sender) {
        Long end = activeUntil.remove(type);
        activeBoosts.remove(type);
        BukkitTask task = boostTasks.remove(type);
        if (task != null) task.cancel();
        BossBar bar = bossBars.remove(type);
        if (bar != null) bar.removeAll();
        if (end == null) {
            sendConfiguredMessage(sender, msg("events." + type + ".not-active", "&cEvent " + type + " sedang tidak aktif."));
            return;
        }
        broadcastConfiguredMessage(msg("events." + type + ".stopped-announcement", "&c[ʀᴇǫᴜɪᴇᴍ] Event " + type + " dihentikan oleh admin."));
        sendConfiguredMessage(sender, msg("events." + type + ".stopped", "&aEvent " + type + " berhasil dihentikan."));
    }

    private void startMassTeleport(CommandSender sender, Location destination) {
        startMassTeleport(sender, destination, new ArrayList<>(Bukkit.getOnlinePlayers()));
    }

    private void startMassTeleport(CommandSender sender, Location destination, List<Player> requestedPlayers) {
        if (teleportRunning) {
            sendConfiguredMessage(sender, msg("teleport.busy", "&cʀᴇǫᴜɪᴇᴍ Teleport sedang berjalan."));
            return;
        }
        List<String> actionbarMessages = this.messages.getStringList("teleport.actionbar.messages");
        if (actionbarMessages.isEmpty()) actionbarMessages = Arrays.asList("&6Incoming transmission...", "&fAll players are being summoned.", "&cPrepare for teleportation...");
        final List<String> sequence = new ArrayList<>(actionbarMessages);
        final List<Player> recipients = new ArrayList<>(requestedPlayers);
        if (recipients.isEmpty()) { sendConfiguredMessage(sender, msg("teleport.no-players", "&cTidak ada player online.")); return; }
        teleportRunning = true;
        final long teleportStartedAt = System.currentTimeMillis();
        final long minimumDelayMillis = Math.max(0, getConfig().getInt("teleport.delay-seconds", 10)) * 1000L;
        int darknessDuration = Math.max(0, getConfig().getInt("teleport.effects.darkness.duration-seconds", 5));
        int darknessLevel = Math.max(0, getConfig().getInt("teleport.effects.darkness.amplifier", 0));
        int levitationDuration = Math.max(0, getConfig().getInt("teleport.effects.levitation.duration-seconds", 3));
        int levitationLevel = Math.max(0, getConfig().getInt("teleport.effects.levitation.amplifier", 0));
        applyTeleportEffects(recipients);
        playConfiguredSound("tpall-start", recipients);
        broadcastConfiguredMessage(msg("teleport.announcement", "&6[ʀᴇǫᴜɪᴇᴍ] ʀᴇǫᴜɪᴇᴍ Teleport dimulai."));
        int speed = Math.max(1, getConfig().getInt("teleport.actionbar.typing-speed-ticks", 2));
        int pause = Math.max(0, getConfig().getInt("teleport.actionbar.pause-between-ticks", 20));
        teleportTask = new BukkitRunnable() {
            int messageIndex = 0;
            int charIndex = 0;
            int waitTicks = 0;
            int characterCooldown = 0;
            @Override public void run() {
                if (messageIndex >= sequence.size()) {
                    if (System.currentTimeMillis() - teleportStartedAt < minimumDelayMillis) {
                        String finalMessage = color(sequence.get(sequence.size() - 1));
                        for (Player player : recipients) if (player.isOnline()) player.sendActionBar(finalMessage);
                        return;
                    }
                    for (Player player : recipients) if (player.isOnline()) {
                        previousLocations.put(player.getUniqueId(), player.getLocation().clone());
                        frozenPlayers.remove(player.getUniqueId());
                        player.teleport(destination);
                        sendConfiguredMessage(player, msg("teleport.single", "&aKamu telah diteleportasikan."));
                    }
                    saveData();
                    String title = msg("teleport.completion.title", "&c&lʀᴇǫᴜɪᴇᴍ");
                    String subtitle = msg("teleport.completion.subtitle", "&fYou have been teleported!");
                    int fadeIn = Math.max(0, getConfig().getInt("teleport.completion.fade-in", 10));
                    int stay = Math.max(0, getConfig().getInt("teleport.completion.stay", 50));
                    int fadeOut = Math.max(0, getConfig().getInt("teleport.completion.fade-out", 10));
                    for (Player player : recipients) if (player.isOnline()) player.sendTitle(title, subtitle, fadeIn, stay, fadeOut);
                    broadcastConfiguredMessage(msg("teleport.completed-announcement", "&a[ʀᴇǫᴜɪᴇᴍ] Semua player berhasil diteleportasikan."));
                    playConfiguredSound("tpall-end", recipients);\n                    playConfiguredSound("tpall-end", recipients);
                    teleportRunning = false;
                    teleportTask = null;
                    cancel();
                    return;
                }
                String message = sequence.get(messageIndex);
                if (waitTicks > 0) { waitTicks--; return; }
                if (characterCooldown > 0) { characterCooldown--; return; }
                if (charIndex <= message.length()) {
                    String partial = message.substring(0, charIndex);
                    String rendered = color(partial);
                    for (Player player : recipients) if (player.isOnline()) player.sendActionBar(rendered);
                    charIndex++;
                    characterCooldown = speed - 1;
                } else {
                    messageIndex++;
                    charIndex = 0;
                    waitTicks = pause;
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void applyTeleportEffects(Collection<? extends Player> players) {
        ConfigurationSection effects = getConfig().getConfigurationSection("teleport.effects");
        if (effects != null) for (String key : effects.getKeys(false)) {
            ConfigurationSection section = effects.getConfigurationSection(key);
            if (section == null) continue;
            org.bukkit.potion.PotionEffectType type = org.bukkit.potion.PotionEffectType.getByName(key.toUpperCase(Locale.ROOT));
            if (type == null) { getLogger().warning("Unknown teleport effect: " + key); continue; }
            int seconds = Math.max(0, section.getInt("duration-seconds", 0));
            int amplifier = Math.max(0, section.getInt("amplifier", 0));
            if (seconds > 0) for (Player player : players)
                player.addPotionEffect(new org.bukkit.potion.PotionEffect(type, seconds * 20, amplifier, true, false, true));
        }
        if (getConfig().getBoolean("teleport.freeze.enabled", true))
            for (Player player : players) frozenPlayers.add(player.getUniqueId());
    }

    @EventHandler
    public void onTeleportFreeze(org.bukkit.event.player.PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!frozenPlayers.contains(player.getUniqueId()) || event instanceof org.bukkit.event.player.PlayerTeleportEvent) return;
        Location from = event.getFrom(), to = event.getTo();
        if (to != null && (from.getX() != to.getX() || from.getZ() != to.getZ() || from.getWorld() != to.getWorld()))
            event.setTo(new Location(from.getWorld(), from.getX(), to.getY(), from.getZ(), to.getYaw(), to.getPitch()));
    }

    private double chance(String type) {
        String path = type.equals("mending") ? "fishing.mending-chance" : "evoker.totem-chance";
        double base = getConfig().getDouble(path);
        Long end = activeUntil.get(type);
        if (end != null && end > System.currentTimeMillis())
            base += activeBoosts.getOrDefault(type, 0.0);
        return Math.max(0, Math.min(100, base));
    }

    @EventHandler public void onPublicChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        if (chatDisabled && !e.getPlayer().hasPermission("havoc.admin")) { e.setCancelled(true); Player player=e.getPlayer(); String blocked=msg("chat.blocked", "&cChat publik sedang dinonaktifkan."); Bukkit.getScheduler().runTask(this, () -> player.sendMessage(blocked)); }
    }
    @EventHandler public void onPlayerQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        UUID id=e.getPlayer().getUniqueId();
        frozenPlayers.remove(id);
        Long end=protectionEnds.remove(id);
        if(end!=null) protectionOffline.put(id,Math.max(0L,end-System.currentTimeMillis()));
        BossBar bar=protectionBars.remove(id); if(bar!=null)bar.removeAll(); saveData();
    }
    private void resumeProtection(Player player) {
        UUID id=player.getUniqueId();
        if (protectionDisabled.contains(id)) return;
        List<String> seen=data.getStringList("protection.seen"); String key=id.toString();
        if(!seen.contains(key)){seen.add(key);data.set("protection.seen",seen);protectionOffline.put(id,(long)Math.max(1,getConfig().getInt("protection.duration-seconds",7200))*1000L);}
        Long remaining=protectionOffline.remove(id); if(remaining==null||remaining<=0L){saveData();return;}
        long end=System.currentTimeMillis()+remaining; protectionEnds.put(id,end);
        BossBar bar=Bukkit.createBossBar(msg("protection.bossbar","&aPerlindungan pemain baru"),BarColor.GREEN,BarStyle.SOLID);bar.addPlayer(player);protectionBars.put(id,bar);
        new BukkitRunnable(){@Override public void run(){
            if(!player.isOnline()||!protectionEnds.containsKey(id)){cancel();return;}
            long left=Math.max(0L,protectionEnds.get(id)-System.currentTimeMillis());
            if(left<=0L){protectionEnds.remove(id);protectionBars.remove(id);bar.removeAll();sendConfiguredMessage(player, msg("protection.ended","&ePerlindungan pemain baru telah berakhir."));protectionOffline.put(id,0L);saveData();cancel();return;}
            long sec=(left+999L)/1000L;bar.setTitle(color(msg("protection.bossbar","&aPerlindungan pemain baru")+" &f"+String.format(Locale.ROOT,"%02d:%02d:%02d",sec/3600,(sec%3600)/60,sec%60)));
            bar.setProgress(Math.max(0.0,Math.min(1.0,left/(Math.max(1,getConfig().getInt("protection.duration-seconds",7200))*1000.0))));
        }}.runTaskTimer(this,0L,20L);
        sendConfiguredMessage(player, msg("protection.started","&aPerlindungan pemain baru aktif selama 2 jam."));saveData();
    }
    @EventHandler public void onProtectedDamage(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if(!(e.getEntity() instanceof Player victim))return; Player attacker=null;
        if(e.getDamager() instanceof Player p)attacker=p;
        else if(e.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player p)attacker=p;
        if((attacker!=null&&protectionEnds.containsKey(attacker.getUniqueId()))||protectionEnds.containsKey(victim.getUniqueId())){
            e.setCancelled(true);if(attacker!=null)sendConfiguredMessage(attacker,msg("protection.pvp-blocked","&cPvP tidak dapat dilakukan selama perlindungan pemain baru aktif."));
        }
    }
    @EventHandler public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH || e.getCaught() == null) return;
        if (!(e.getCaught() instanceof Item caught)) return;
        if (Math.random() * 100.0 >= chance("mending")) return;
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        EnchantmentStorageMeta meta = (EnchantmentStorageMeta) book.getItemMeta();
        meta.addStoredEnchant(Enchantment.MENDING, 1, true);
        book.setItemMeta(meta);
        caught.setItemStack(book);
    }

    @EventHandler public void onEvokerDeath(EntityDeathEvent e) {
        if (!(e.getEntity() instanceof Evoker)) return;
        e.getDrops().removeIf(drop -> drop.getType() == Material.TOTEM_OF_UNDYING);
        if (Math.random() * 100.0 < chance("totem"))
            e.getDrops().add(new ItemStack(Material.TOTEM_OF_UNDYING));
    }
}