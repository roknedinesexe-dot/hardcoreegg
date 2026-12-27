package me.hc.egg;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class HardcoreEgg extends JavaPlugin implements Listener {

    private final MiniMessage mm = MiniMessage.miniMessage();
    private File file;
    private YamlConfiguration data;
    // اللاعبين اللي لهم طقوس إحياء شغالة، ومكان البيضة
    private final Map<String, Location> rituals = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        file = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(file);
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getWorlds().forEach(w -> w.setHardcore(true));
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            getLogger().severe("ما قدرت أحفظ data.yml: " + e.getMessage());
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent e) {
        e.getWorld().setHardcore(true);
    }

    // ---------- الموت والبان ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        Location l = p.getLocation();
        String path = "banned." + p.getUniqueId();
        Component death = e.deathMessage();

        data.set(path + ".name", p.getName());
        data.set(path + ".cause", death == null ? "-" : PlainTextComponentSerializer.plainText().serialize(death));
        data.set(path + ".world", l.getWorld().getName());
        data.set(path + ".x", l.getBlockX());
        data.set(path + ".y", l.getBlockY());
        data.set(path + ".z", l.getBlockZ());
        data.set(path + ".date", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        save();

        String id = p.getUniqueId().toString();
        Bukkit.broadcast(msg("death-broadcast", id));
        Bukkit.getScheduler().runTask(this, () -> p.kick(banMessage(id)));
    }

    @EventHandler
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        String id = e.getUniqueId().toString();
        // نقرأ البيانات من الثريد الرئيسي لأن هذا الحدث يشتغل بشكل غير متزامن
        try {
            Component ban = Bukkit.getScheduler().callSyncMethod(this,
                    () -> data.contains("banned." + id) ? banMessage(id) : null).get();
            if (ban != null) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, ban);
        } catch (Exception ex) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text("Try again"));
        }
    }

    private Component banMessage(String id) {
        return mm.deserialize(String.join("<newline>", getConfig().getStringList("ban-message")), tags(id));
    }

    private Component msg(String key, String id) {
        return mm.deserialize(getConfig().getString(key, ""), tags(id));
    }

    private TagResolver tags(String id) {
        ConfigurationSection s = data.getConfigurationSection("banned." + id);
        List<TagResolver> list = new ArrayList<>();
        list.add(Placeholder.unparsed("player", s.getString("name", "?")));
        for (String k : new String[]{"cause", "world", "x", "y", "z", "date"}) {
            list.add(Placeholder.unparsed(k, String.valueOf(s.get(k))));
        }
        list.add(Placeholder.unparsed("seconds", String.valueOf(getConfig().getInt("revive-seconds"))));
        return TagResolver.resolver(list);
    }

    // ---------- طقوس البيضة (أي لاعب، بدون صلاحيات) ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Block b = e.getBlockPlaced();
        if (b.getType() != Material.DRAGON_EGG) return;
        ConfigurationSection banned = data.getConfigurationSection("banned");
        if (banned == null) return;

        for (String id : banned.getKeys(false)) {
            if (!rituals.containsKey(id) && near(id, b.getLocation())) {
                startRitual(id, b.getLocation());
                return; // كل بيضة تحيي لاعب واحد
            }
        }
    }

    private boolean near(String id, Location egg) {
        String path = "banned." + id;
        if (!egg.getWorld().getName().equals(data.getString(path + ".world"))) return false;
        int r = getConfig().getInt("radius");
        int y = data.getInt(path + ".y");
        // لو مات في الفويد نتجاهل الارتفاع
        boolean voidDeath = y < egg.getWorld().getMinHeight();
        return Math.abs(egg.getBlockX() - data.getInt(path + ".x")) <= r
                && Math.abs(egg.getBlockZ() - data.getInt(path + ".z")) <= r
                && (voidDeath || Math.abs(egg.getBlockY() - y) <= r);
    }

    // يدور على البيضة حتى لو طاحت لتحت
    private Location findEgg(Location start) {
        World w = start.getWorld();
        int bottom = Math.max(w.getMinHeight(), start.getBlockY() - 20);
        for (int y = start.getBlockY(); y >= bottom; y--) {
            Block b = w.getBlockAt(start.getBlockX(), y, start.getBlockZ());
            if (b.getType() == Material.DRAGON_EGG) return b.getLocation();
        }
        return null;
    }

    private void startRitual(String id, Location egg) {
        rituals.put(id, egg);
        Bukkit.broadcast(msg("ritual-start", id));

        new BukkitRunnable() {
            int left = getConfig().getInt("revive-seconds");
            int missing = 0;

            @Override
            public void run() {
                if (!data.contains("banned." + id)) { // انفك بالأمر
                    rituals.remove(id);
                    cancel();
                    return;
                }
                Location now = findEgg(rituals.get(id));
                if (now == null) {
                    if (++missing >= 3) {
                        Bukkit.broadcast(msg("ritual-cancel", id));
                        rituals.remove(id);
                        cancel();
                    }
                    return;
                }
                missing = 0;
                rituals.put(id, now);
                Location center = now.clone().add(0.5, 1, 0.5);
                now.getWorld().spawnParticle(Particle.PORTAL, center, 80, 0.5, 0.5, 0.5);
                now.getWorld().playSound(center, Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1f);

                if (--left > 0) return;
                cancel();
                rituals.remove(id);
                revive(id, now);
            }
        }.runTaskTimer(this, 20L, 20L);
    }

    private void revive(String id, Location egg) {
        Bukkit.broadcast(msg("ritual-success", id));
        egg.getWorld().strikeLightningEffect(egg);
        if (getConfig().getBoolean("drop-egg-after-revive")) {
            egg.getBlock().setType(Material.AIR);
            egg.getWorld().dropItem(egg.clone().add(0.5, 0.5, 0.5), new ItemStack(Material.DRAGON_EGG))
                    .setInvulnerable(true);
        }
        data.set("banned." + id, null);
        data.set("revived." + id, egg.clone().add(0.5, 1, 0.5));
        save();
    }

    // نمنع البيضة من الانتقال وقت الطقوس
    @EventHandler(ignoreCancelled = true)
    public void onEggTeleport(BlockFromToEvent e) {
        Block b = e.getBlock();
        if (b.getType() == Material.DRAGON_EGG && rituals.containsValue(b.getLocation())) {
            e.setCancelled(true);
        }
    }

    // ---------- رجوع اللاعب ----------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String path = "revived." + p.getUniqueId();
        if (!data.contains(path)) return;

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            if (p.isDead()) p.spigot().respawn();
            p.setGameMode(GameMode.SURVIVAL);
            Location l = data.getLocation(path);
            if (l != null) p.teleport(l);
            data.set(path, null);
            save();
        }, 10L);
    }

    // في الهاردكور الريسباون يحولك سبكتيتر، فنرجع غير المتبندين سيرفايفل
    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> {
            if (p.isOnline() && !data.contains("banned." + p.getUniqueId())) {
                p.setGameMode(GameMode.SURVIVAL);
            }
        });
    }

    // ---------- الأوامر ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            s.sendMessage("تم تحديث الإعدادات");
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("unban")) {
            ConfigurationSection banned = data.getConfigurationSection("banned");
            if (banned != null) {
                for (String id : banned.getKeys(false)) {
                    if (args[1].equalsIgnoreCase(banned.getString(id + ".name"))) {
                        Location spawn = Bukkit.getWorlds().get(0).getSpawnLocation();
                        data.set("banned." + id, null);
                        data.set("revived." + id, spawn);
                        save();
                        s.sendMessage("انفك البان عن " + args[1]);
                        return true;
                    }
                }
            }
            s.sendMessage("هذا اللاعب مو متبند");
            return true;
        }
        return false;
    }
}
