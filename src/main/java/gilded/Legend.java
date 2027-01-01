package gilded;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.util.Vector;

/** The Engineer's barrel, the seek menu, and admin commands. */
final class Legend implements Listener {
    private final GildedChains g;
    private final Map<UUID, Long> jumpReady = new HashMap<>();
    private final Map<String, Long> targetReady = new HashMap<>();

    static final class Menu implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    Legend(GildedChains g) { this.g = g; }

    private Block barrel() {
        Location l = g.getConfig().getLocation("barrel");
        return l == null ? null : l.getBlock();
    }

    private boolean sealed(Block b, Player p) {
        return b != null && b.equals(barrel()) && !g.getConfig().getBoolean("claimed")
                && p.getUniqueId().toString().equals(g.getConfig().getString("crafter"));
    }

    /** Called when Aurelius is forged (or found to exist after an update). */
    void start(UUID crafter) {
        if (g.getConfig().getLocation("barrel") != null || g.getConfig().getBoolean("claimed")) return;
        World w = Bukkit.getWorlds().get(0);
        Random r = new Random();
        Location spawn = w.getSpawnLocation();
        for (int attempt = 0; attempt < 40; attempt++) {
            int x = spawn.getBlockX() + r.nextInt(2001) - 1000, z = spawn.getBlockZ() + r.nextInt(2001) - 1000;
            Block top = w.getHighestBlockAt(x, z);
            if (top.isLiquid()) continue;
            Block b = top.getRelative(0, -3, 0);
            if (b.getState() instanceof org.bukkit.block.TileState) continue;
            b.setType(Material.BARREL);
            if (b.getState() instanceof Barrel state) state.getInventory().addItem(g.aegisItem());
            g.getConfig().set("barrel", b.getLocation());
            g.getConfig().set("crafter", crafter.toString());
            g.saveConfig();
            choose();
            return;
        }
    }

    /** Whisper to one random player who is not the Aurelius holder. */
    private void choose() {
        Block b = barrel();
        if (b == null || g.getConfig().getString("chosen") != null || g.getConfig().getBoolean("claimed")) return;
        String crafter = g.getConfig().getString("crafter");
        List<Player> others = new ArrayList<>(Bukkit.getOnlinePlayers());
        others.removeIf(p -> p.getUniqueId().toString().equals(crafter) || g.hasAurelius(p));
        if (others.isEmpty()) return;
        Player p = others.get(new Random().nextInt(others.size()));
        g.getConfig().set("chosen", p.getUniqueId().toString());
        g.saveConfig();
        p.sendMessage(ChatColor.AQUA + "The Engineer: " + ChatColor.WHITE + "He isnt the one in control, get my "
                + "controller, and I can promise you, godlike powers will rest in your hand.");
        p.sendMessage(ChatColor.GRAY + "" + b.getX() + ", " + b.getY() + ", " + b.getZ());
    }

    void tick() {
        choose();
        for (Player p : Bukkit.getOnlinePlayers()) {
            g.purge(p.getInventory());
            g.purge(p.getEnderChest());
            g.refreshLore(p);
            if (barrel() != null && !g.getConfig().getBoolean("claimed") && g.hasAegis(p)) {
                g.getConfig().set("claimed", true);
                g.saveConfig();
                if (!p.getUniqueId().toString().equals(g.getConfig().getString("chosen")))
                    p.sendMessage(ChatColor.AQUA + "The Engineer: " + ChatColor.WHITE + "Look at that, you manage to "
                            + "best my subject, you must hold some value. Let's show them our true power.");
            }
        }
    }

    // ---- barrel protection ----
    @EventHandler public void open(InventoryOpenEvent e) {
        g.purge(e.getInventory());
        Location l = e.getInventory().getLocation();
        if (l != null && e.getPlayer() instanceof Player p && sealed(l.getBlock(), p)) e.setCancelled(true);
    }

    @EventHandler public void breaking(BlockBreakEvent e) {
        if (sealed(e.getBlock(), e.getPlayer())) e.setCancelled(true);
    }

    private boolean unclaimed(Block b) { return b.equals(barrel()) && !g.getConfig().getBoolean("claimed"); }

    @EventHandler public void explode(EntityExplodeEvent e) { e.blockList().removeIf(this::unclaimed); }
    @EventHandler public void explode(BlockExplodeEvent e) { e.blockList().removeIf(this::unclaimed); }

    @EventHandler public void hopper(InventoryMoveItemEvent e) {
        if (g.isAegis(e.getItem())) e.setCancelled(true);
    }

    // ---- Key to Angelicide ----
    void menu(Player p) {
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, 54, "Seek");
        int slot = 0;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o == p || o.getGameMode() == GameMode.SPECTATOR || slot >= 45) continue;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            long wait = targetReady.getOrDefault("" + p.getUniqueId() + o.getUniqueId(), 0L)
                    - System.currentTimeMillis();
            head.editMeta(SkullMeta.class, meta -> {
                meta.setOwningPlayer(o);
                meta.setDisplayName(ChatColor.GOLD + o.getName());
                if (wait > 0) meta.setLore(List.of(ChatColor.RED + "" + (wait / 1000 + 1) + "s"));
            });
            m.inv.setItem(slot++, head);
        }
        m.inv.setItem(48, button(Material.RECOVERY_COMPASS, "Mark this spot"));
        m.inv.setItem(50, button(Material.ENDER_EYE, "Return to mark"));
        p.openInventory(m.inv);
    }

    private ItemStack button(Material type, String name) {
        ItemStack i = new ItemStack(type);
        i.editMeta(meta -> meta.setDisplayName(ChatColor.WHITE + name));
        return i;
    }

    @EventHandler public void pick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getCurrentItem() == null) return;
        int slot = e.getRawSlot();
        if (slot == 48) {
            g.getConfig().set("marks." + p.getUniqueId(), p.getLocation());
            g.saveConfig();
            p.sendMessage(ChatColor.GOLD + "Return point marked.");
            p.closeInventory();
            return;
        }
        p.closeInventory();
        if (g.aegis.isStunned(p) || g.aureliusDisabled(p) || !g.isChains(p.getInventory().getItemInMainHand())) return;
        long now = System.currentTimeMillis();
        if (slot == 50) {
            Location mark = g.getConfig().getLocation("marks." + p.getUniqueId());
            if (mark != null && now >= jumpReady.getOrDefault(p.getUniqueId(), 0L)) jump(p, mark, null);
            return;
        }
        if (slot >= 45 || !(e.getCurrentItem().getItemMeta() instanceof SkullMeta s) || s.getOwningPlayer() == null) return;
        Player o = s.getOwningPlayer().getPlayer();
        if (o == null) return;
        if (o.getWorld() == p.getWorld() && o.getLocation().distanceSquared(p.getLocation()) <= 225) {
            p.sendMessage(ChatColor.WHITE + "But the one you seek is already nearby...");
            o.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.GLOWING, 200, 0));
            g.every(t -> {
                if (!p.isOnline() || !o.isOnline() || p.getWorld() != o.getWorld()) return false;
                if (t % 4 == 0) {
                    Vector dir = o.getLocation().toVector().subtract(p.getLocation().toVector());
                    double len = Math.min(10, dir.length());
                    if (len > 0.5) dir.normalize();
                    for (double d = 1; d < len; d += 0.6)
                        p.spawnParticle(Particle.END_ROD, p.getEyeLocation().add(0, -0.4, 0)
                                .add(dir.clone().multiply(d)), 1, 0, 0, 0, 0);
                }
                return t < 200;
            });
            return;
        }
        String pair = "" + p.getUniqueId() + o.getUniqueId();
        if (now < jumpReady.getOrDefault(p.getUniqueId(), 0L) || now < targetReady.getOrDefault(pair, 0L)) return;
        jump(p, null, o);
    }

    private Location near(Player o) {
        Random r = new Random();
        for (int attempt = 0; attempt < 60; attempt++) {
            double a = r.nextDouble() * Math.PI * 2, d = 5 + r.nextDouble() * 10;
            Location l = o.getLocation().add(Math.cos(a) * d, 8, Math.sin(a) * d);
            for (int down = 0; down < 16; down++, l.add(0, -1, 0)) {
                Block b = l.getBlock();
                if (b.isPassable() && !b.isLiquid() && b.getRelative(0, 1, 0).isPassable()
                        && b.getRelative(0, -1, 0).getType().isSolid()) return b.getLocation().add(0.5, 0, 0.5);
            }
        }
        return o.getLocation();
    }

    private void jump(Player p, Location mark, Player o) {
        jumpReady.put(p.getUniqueId(), System.currentTimeMillis() + 55000);
        if (o != null) targetReady.put("" + p.getUniqueId() + o.getUniqueId(), System.currentTimeMillis() + 300000);
        g.every(t -> {
            if (!p.isOnline() || p.isDead() || g.aegis.isStunned(p) || (o != null && !o.isOnline())) return false;
            Location l = p.getLocation();
            if (t < 20) {
                l.getWorld().spawnParticle(Particle.END_ROD, l.add(0, 1, 0), 6, 0.5, 1, 0.5, 0.1);
                if (t % 5 == 0) l.getWorld().playSound(l, "block.note_block.chime", 1, 0.8f + t * 0.05f);
                return true;
            }
            Location to = mark != null ? mark : near(o);
            pillar(l);
            p.teleport(to);
            p.setFallDistance(0);
            pillar(to);
            g.passives.teleportedNow(p);
            return false;
        });
    }

    private void pillar(Location l) {
        for (double y = 0; y < 30; y += 0.5)
            l.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(0, y, 0), 3, 0.2, 0.2, 0.2, 0);
        l.getWorld().playSound(l, "item.trident.thunder", 1, 1.3f);
    }

    // ---- commands ----
    boolean command(CommandSender s, String name, String[] a) {
        if (name.equals("legendary")) {
            if (a.length != 2 || !a[0].equals("reset") || !a[1].equals("confirm")) {
                s.sendMessage("This deletes both legendaries. Type /legendary reset confirm");
                return true;
            }
            reset();
            s.sendMessage("Both legendaries have been reset.");
            return true;
        }
        if (name.equals("aurelius") && a.length == 2 && a[0].equals("kills")) {
            Player t = Bukkit.getPlayerExact(a[1]);
            if (t == null) { s.sendMessage("That player is not online."); return true; }
            g.getConfig().set("midas." + t.getUniqueId() + ".kills", 3);
            g.saveConfig();
            g.refreshLore(t);
            s.sendMessage("Midas Touch unlocked for " + t.getName() + ".");
            return true;
        }
        if (a.length != 2 || !a[0].equals("give")) return false;
        Player p = Bukkit.getPlayerExact(a[1]);
        if (p == null) { s.sendMessage("That player is not online."); return true; }
        boolean aurelius = name.equals("aurelius");
        ItemStack gift = aurelius ? g.item() : name.equals("aegis") ? g.aegisItem() : g.thanatos.item();
        if (name.equals("thanatos")) {
            g.getConfig().set("thanatosCrafted", true);
            g.saveConfig();
            g.thanatos.addRecipe();
        }
        p.getInventory().addItem(gift).values()
                .forEach(i -> p.getWorld().dropItem(p.getLocation(), i));
        if (aurelius) {
            g.getConfig().set("crafted", true);
            g.saveConfig();
            Bukkit.removeRecipe(g.key);
        }
        return true;
    }

    private void reset() {
        Block b = barrel();
        if (b != null && b.getState() instanceof Barrel state) {
            state.getInventory().clear();
            b.setType(Material.AIR);
        }
        int generation = g.getConfig().getInt("generation") + 1;
        g.getConfig().set("generation", generation);
        for (String key : new String[] {"barrel", "crafter", "owner", "owedAegis", "chosen", "claimed", "midas", "myth", "marks", "owed"})
            g.getConfig().set(key, null);
        g.getConfig().set("crafted", false);
        g.getConfig().set("thanatosCrafted", false);
        g.getConfig().set("owedThanatos", null);
        g.saveConfig();
        g.events.forgetOwed();
        jumpReady.clear();
        targetReady.clear();
        g.aegis.clearCooldowns();
        Bukkit.removeRecipe(g.key);
        g.addRecipe();
        g.thanatos.clear();
        g.thanatos.addRecipe();
        for (World w : Bukkit.getWorlds())
            for (Item i : w.getEntitiesByClass(Item.class))
                if (g.isLegendary(i.getItemStack())) i.remove();
        for (Player p : Bukkit.getOnlinePlayers()) {
            g.purge(p.getInventory());
            g.purge(p.getEnderChest());
            if (g.isLegendary(p.getItemOnCursor())) p.setItemOnCursor(null);
        }
    }
}
