package gilded;

import java.util.*;
import org.bukkit.*;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class Passives implements Listener {
    private final GildedChains g;
    private final NamespacedKey boostKey;
    private static final class Slowed { Vector real; double factor = 1; }
    private final Map<Projectile, Slowed> slowed = new HashMap<>();
    private final Map<UUID, Long> shieldOff = new HashMap<>(), teleported = new HashMap<>();
    private final Map<UUID, Integer> goldCount = new HashMap<>();
    private final Set<UUID> doubling = new HashSet<>();
    final Set<Location> chains = new HashSet<>();
    private static final Set<PotionEffectType> GOOD = Set.of(PotionEffectType.SPEED, PotionEffectType.HASTE,
            PotionEffectType.STRENGTH, PotionEffectType.JUMP_BOOST, PotionEffectType.REGENERATION,
            PotionEffectType.RESISTANCE, PotionEffectType.FIRE_RESISTANCE, PotionEffectType.WATER_BREATHING,
            PotionEffectType.NIGHT_VISION, PotionEffectType.HEALTH_BOOST, PotionEffectType.ABSORPTION,
            PotionEffectType.LUCK, PotionEffectType.SLOW_FALLING, PotionEffectType.CONDUIT_POWER,
            PotionEffectType.DOLPHINS_GRACE);

    Passives(GildedChains g) {
        this.g = g;
        boostKey = new NamespacedKey(g, "boost");
    }

    void teleportedNow(Player p) { teleported.put(p.getUniqueId(), System.currentTimeMillis() + 15000); }

    private boolean shieldUp(Player p) {
        return g.hasAegis(p) && shieldOff.getOrDefault(p.getUniqueId(), 0L) < System.currentTimeMillis();
    }

    /** A chain that ignores the shield hit its holder. */
    void breakShield(Entity e) {
        if (e instanceof Player p && g.hasAegis(p)) shieldOff.put(p.getUniqueId(), System.currentTimeMillis() + 30000);
    }

    private int crowd(Player holder) {
        Location l = holder.getLocation();
        int n = 0;
        for (Entity e : holder.getNearbyEntities(5, 5, 5))
            if (e instanceof Projectile pr && pr.getShooter() != holder && !(pr.isOnGround())) n++;
        for (Location c : chains)
            if (c.getWorld() == l.getWorld() && c.distanceSquared(l) < 36) n++;
        return n;
    }

    /** Speed multiplier for an Aurelius chain near an Aegis holder. */
    double chainSlow(Player shooter, Location tip) {
        for (Player p : tip.getWorld().getPlayers()) {
            if (p == shooter || !shieldUp(p) || p.getLocation().distanceSquared(tip) > 36) continue;
            return 1 - Math.max(0, 0.5 - 0.1 * (crowd(p) - 1));
        }
        return 1;
    }

    void tick(int t) {
        Set<Projectile> inside = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (shieldUp(p)) {
                int n = crowd(p);
                double factor = 1 - Math.max(0, 0.8 - 0.1 * (n - 1));
                for (Entity e : p.getNearbyEntities(5, 5, 5)) {
                    if (!(e instanceof Projectile pr) || pr.getShooter() == p || pr.isOnGround()) continue;
                    inside.add(pr);
                    Slowed s = slowed.computeIfAbsent(pr, k -> {
                        Slowed x = new Slowed();
                        x.real = k.getVelocity();
                        return x;
                    });
                    s.factor = factor;
                    s.real.setY(s.real.getY() - 0.05 * factor);
                    pr.setGravity(false);
                    pr.setVelocity(s.real.clone().multiply(factor));
                    pr.getWorld().spawnParticle(Particle.DUST, pr.getLocation(), 2, 0.1, 0.1, 0.1,
                            new Particle.DustOptions(Color.fromRGB(40, 150, 255), 0.6f));
                }
            }
            if (t % 10 == 0) enchants(p);
            if (t % 20 == 0) poisonCanKill(p);
        }
        slowed.entrySet().removeIf(en -> {
            if (inside.contains(en.getKey())) return false;
            Projectile pr = en.getKey();
            if (pr.isValid() && !pr.isOnGround()) {
                pr.setGravity(true);
                pr.setVelocity(en.getValue().real);
            }
            return true;
        });
    }

    private boolean legendary(Player p) { return g.hasAurelius(p) || g.hasAegis(p); }

    private void poisonCanKill(Player p) {
        if (legendary(p) && p.hasPotionEffect(PotionEffectType.POISON) && p.getHealth() <= 1.5)
            p.damage(10, org.bukkit.damage.DamageSource.builder(DamageType.MAGIC).build());
    }

    // ---- Technology Advantage ----
    private void enchants(Player p) {
        PlayerInventory inv = p.getInventory();
        boolean on = g.hasAegis(p);
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack i = inv.getItem(slot);
            if (i == null || i.isEmpty()) continue;
            boolean worn = slot == inv.getHeldItemSlot() || (slot >= 36 && slot <= 40);
            if (on && worn) boost(i);
            else restore(i);
        }
    }

    private void boost(ItemStack i) {
        if (i.getEnchantments().isEmpty()) return;
        if (i.getItemMeta().getPersistentDataContainer().has(boostKey)) return;
        StringBuilder saved = new StringBuilder();
        Map<Enchantment, Integer> up = new HashMap<>();
        i.getEnchantments().forEach((e, level) -> {
            if (e.getMaxLevel() <= 1 || e.equals(Enchantment.PROTECTION) || e.equals(Enchantment.FIRE_PROTECTION)
                    || e.equals(Enchantment.BLAST_PROTECTION) || e.equals(Enchantment.PROJECTILE_PROTECTION)) return;
            saved.append(e.getKey()).append('=').append(level).append(';');
            up.put(e, level + 1);
        });
        if (up.isEmpty()) return;
        up.forEach(i::addUnsafeEnchantment);
        ItemMeta m = i.getItemMeta();
        m.getPersistentDataContainer().set(boostKey, PersistentDataType.STRING, saved.toString());
        i.setItemMeta(m);
    }

    void restore(ItemStack i) {
        if (i == null || i.isEmpty() || !i.hasItemMeta()) return;
        ItemMeta m = i.getItemMeta();
        String saved = m.getPersistentDataContainer().get(boostKey, PersistentDataType.STRING);
        if (saved == null) return;
        m.getPersistentDataContainer().remove(boostKey);
        i.setItemMeta(m);
        for (String part : saved.split(";")) {
            String[] kv = part.split("=");
            if (kv.length != 2) continue;
            Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.fromString(kv[0]));
            if (e != null) i.addUnsafeEnchantment(e, Integer.parseInt(kv[1]));
        }
    }

    @EventHandler public void quit(PlayerQuitEvent e) {
        for (ItemStack i : e.getPlayer().getInventory().getContents()) restore(i);
    }

    @EventHandler public void death(PlayerDeathEvent e) {
        e.getDrops().forEach(this::restore);
        Player victim = e.getEntity();
        if (e.getKeepInventory()) for (ItemStack i : victim.getInventory().getContents()) restore(i);
        // Midas Touch unlock: three kills, same player again only after 3 minutes
        if (!(e.getDamageSource().getCausingEntity() instanceof Player k) || k == victim
                || !g.isChains(k.getInventory().getItemInMainHand())) return;
        String base = "midas." + k.getUniqueId();
        long last = g.getConfig().getLong(base + ".last." + victim.getUniqueId());
        if (System.currentTimeMillis() - last < 180000) return;
        g.getConfig().set(base + ".last." + victim.getUniqueId(), System.currentTimeMillis());
        int kills = g.getConfig().getInt(base + ".kills") + 1;
        g.getConfig().set(base + ".kills", kills);
        g.saveConfig();
        g.refreshLore(k);
        if (kills == 3) {
            k.sendMessage(ChatColor.GOLD + "Midas Touch has awakened.");
            k.playSound(k.getLocation(), "block.bell.use", 1, 1.2f);
        }
    }

    boolean midas(Player p) { return g.getConfig().getInt("midas." + p.getUniqueId() + ".kills") >= 3; }

    @EventHandler public void click(InventoryClickEvent e) {
        restore(e.getCurrentItem());
        restore(e.getCursor());
    }

    @EventHandler public void drop(PlayerDropItemEvent e) {
        ItemStack i = e.getItemDrop().getItemStack();
        restore(i);
        e.getItemDrop().setItemStack(i);
    }

    @EventHandler public void apples(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (e.getHand() != EquipmentSlot.HAND || !p.isSneaking() || hand.getType() != Material.APPLE
                || (e.getAction() != Action.LEFT_CLICK_AIR && e.getAction() != Action.LEFT_CLICK_BLOCK)
                || !g.hasAurelius(p) || !midas(p)) return;
        e.setCancelled(true);
        int n = hand.getAmount();
        p.getInventory().setItemInMainHand(new ItemStack(Material.GOLDEN_APPLE, n));
        int count = goldCount.getOrDefault(p.getUniqueId(), 0) + n;
        for (; count >= 10; count -= 10)
            if (Math.random() < 0.05)
                p.getInventory().addItem(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE)).values()
                        .forEach(i -> p.getWorld().dropItem(p.getLocation(), i));
        goldCount.put(p.getUniqueId(), count);
        p.playSound(p.getLocation(), "block.amethyst_block.chime", 1, 1.6f);
    }

    // ---- damage passives ----
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Projectile pr && e.getEntity() instanceof Player v && g.hasAegis(v)) {
            Slowed s = slowed.get(pr);
            // give a slowed arrow back its momentum, then +20%
            double momentum = s != null && pr instanceof AbstractArrow ? 1 / s.factor : 1;
            e.setDamage(e.getDamage() * momentum * 1.2);
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.POISON) return;
        if (!(e.getDamageSource().getCausingEntity() instanceof Player p) || p == e.getEntity()
                || !(e.getEntity() instanceof LivingEntity victim)) return;
        // Technology Advantage: melee siphons armor durability
        if (!g.dealing && e.getDamager() == p && g.hasAegis(p) && victim instanceof Player) g.siphon(p, victim);
        // Midas Touch: health and absorption drain like two bars
        if (g.hasAurelius(p) && midas(p) && victim.getAbsorptionAmount() > 0) {
            double total = e.getFinalDamage();
            if (e.isApplicable(EntityDamageEvent.DamageModifier.ABSORPTION))
                total += Math.max(0, -e.getDamage(EntityDamageEvent.DamageModifier.ABSORPTION));
            double hp = victim.getHealth();
            victim.setAbsorptionAmount(Math.max(0, victim.getAbsorptionAmount() - total));
            victim.setHealth(Math.max(Math.min(hp, 6), hp - total));
            e.setDamage(0);
        }
    }

    @EventHandler public void poison(EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.POISON && e.getEntity() instanceof Player p && legendary(p))
            e.setDamage(e.getDamage() * 2);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void atomized(PlayerDeathEvent e) {
        if (g.atomizer == null) return;
        e.setDeathMessage(e.getEntity().getName() + " has been atomized by " + g.atomizer.getName() + " using "
                + ChatColor.AQUA + "[The Shield of The Sky]" + ChatColor.RESET + ".");
    }

    // ---- Heavens Grace ----
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void grace(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)
                || !g.hasAurelius(p)) return;
        if (g.slamArmed(p) && p.isSneaking()) e.setCancelled(true); // landing a slam
        else e.setDamage(e.getDamage() * 0.2);
    }

    // ---- Angelicide durability ----
    @EventHandler public void wear(PlayerItemDamageEvent e) {
        Player p = e.getPlayer();
        if (g.hasAurelius(p) && teleported.getOrDefault(p.getUniqueId(), 0L) < System.currentTimeMillis()
                && Math.random() < 0.3) e.setCancelled(true);
    }

    // ---- Myth: a totem pop without the totem ----
    @EventHandler(priority = EventPriority.HIGH)
    public void myth(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p) || !e.isCancelled() || !legendary(p)) return;
        long now = System.currentTimeMillis();
        String base = "myth." + p.getUniqueId();
        if (now < g.getConfig().getLong(base + ".ready")) return;
        g.getConfig().set(base + ".ready", now + 3 * 3600_000L);
        g.getConfig().set(base + ".weak", now + 600_000L);
        g.saveConfig();
        e.setCancelled(false);
        p.sendMessage(ChatColor.GOLD + "Myth saved you. Your abilities are weakened for 10 minutes.");
    }

    double weakness(Player p) {
        return System.currentTimeMillis() < g.getConfig().getLong("myth." + p.getUniqueId() + ".weak") ? 0.5 : 1;
    }

    // ---- Lasting Power ----
    @EventHandler(ignoreCancelled = true)
    public void potion(EntityPotionEffectEvent e) {
        PotionEffect n = e.getNewEffect();
        if (!(e.getEntity() instanceof Player p) || n == null || !legendary(p) || doubling.contains(p.getUniqueId())
                || !GOOD.contains(n.getType()) || n.isInfinite()) return;
        switch (e.getCause()) {
            case POTION_DRINK, POTION_SPLASH, AREA_EFFECT_CLOUD, ARROW, FOOD, TOTEM -> { }
            default -> { return; }
        }
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(g, () -> {
            doubling.add(p.getUniqueId());
            p.addPotionEffect(n.withDuration(n.getDuration() * 2));
            doubling.remove(p.getUniqueId());
        });
    }
}
