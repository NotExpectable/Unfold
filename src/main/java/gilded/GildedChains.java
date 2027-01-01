package gilded;

import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import java.util.function.IntPredicate;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.*;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public final class GildedChains extends JavaPlugin {
    NamespacedKey key, aegisKey, genKey;
    Aegis aegis;
    Thanatos thanatos;
    Player atomizer; // set only while the Genesis Ray is dealing damage
    FX fx;
    Passives passives;
    Legend legend;
    Events events;
    private final Map<UUID, Long> aureliusOff = new HashMap<>(), aegisOff = new HashMap<>();
    final Map<UUID, Integer> charges = new HashMap<>();
    final Map<UUID, Long> anchorReady = new HashMap<>(), parryReady = new HashMap<>(),
            parrying = new HashMap<>(), noBurst = new HashMap<>();
    private final Set<UUID> recharging = new HashSet<>(), slamming = new HashSet<>();
    private final Map<UUID, Integer> pulls = new HashMap<>();
    private int pullCount;
    final Set<UUID> fallSafe = new HashSet<>();
    private final Map<UUID, Long> followUp = new HashMap<>();
    private final Map<UUID, Integer> slamIds = new HashMap<>();
    private final Map<UUID, Double> castHeight = new HashMap<>();
    private int slamCount;
    private final Set<Chain> live = new HashSet<>();

    @Override public void onEnable() {
        saveDefaultConfig();
        key = new NamespacedKey(this, "chains");
        aegisKey = new NamespacedKey(this, "aegis");
        genKey = new NamespacedKey(this, "generation");
        fx = new FX(this);
        aegis = new Aegis(this);
        thanatos = new Thanatos(this);
        thanatos.addRecipe();
        passives = new Passives(this);
        legend = new Legend(this);
        events = new Events(this);
        if (!getConfig().getBoolean("crafted")) addRecipe();
        getServer().getPluginManager().registerEvents(events, this);
        getServer().getPluginManager().registerEvents(passives, this);
        getServer().getPluginManager().registerEvents(legend, this);
        getServer().getPluginManager().registerEvents(thanatos, this);
        every(t -> {
            passives.tick(t);
            thanatos.tick(t);
            for (Player p : Bukkit.getOnlinePlayers())
                if (hasAegis(p) && p.getGameMode() != GameMode.SPECTATOR && !p.isInvisible()) aegis.aura(p, t);
            if (t % 20 == 0) {
                legend.tick();
                String owner = getConfig().getString("owner");
                if (getConfig().getBoolean("crafted") && owner != null) legend.start(UUID.fromString(owner));
                else if (getConfig().getBoolean("crafted"))
                    for (Player p : Bukkit.getOnlinePlayers())
                        if (hasAurelius(p)) {
                            getConfig().set("owner", p.getUniqueId().toString());
                            saveConfig();
                            break;
                        }
            }
            return true;
        });
        every(t -> {
            if (t % 5 == 0)
                for (Player p : Bukkit.getOnlinePlayers())
                    if (thanatos.is(p.getInventory().getItemInMainHand())) continue;
                    else if (hasAegis(p) && isAegis(p.getInventory().getItemInMainHand())) aegisHud(p);
                    else if (hasAurelius(p)) hud(p);
            return true;
        });
        Map<UUID, Location> last = new HashMap<>();
        every(t -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.isDead() || p.isInvisible() || p.getGameMode() == GameMode.SPECTATOR
                        || Arrays.stream(p.getInventory().getContents()).noneMatch(this::isChains)) {
                    last.remove(p.getUniqueId());
                    continue;
                }
                Location now = p.getLocation(), before = last.put(p.getUniqueId(), now);
                if (before == null || before.getWorld() != now.getWorld() || before.distanceSquared(now) > 16)
                    before = now;
                int steps = (int) Math.max(1, Math.min(5, Math.ceil(before.distance(now) / 0.15)));
                Vector move = now.toVector().subtract(before.toVector());
                for (int i = 1; i <= steps; i++) {
                    double f = (double) i / steps;
                    aura(p, before.clone().add(move.clone().multiply(f)).setDirection(now.getDirection()), t - 1 + f);
                }
            }
            return true;
        });
    }

    @Override public void onDisable() { live.forEach(Chain::remove); }

    ItemStack item() {
        ItemStack i = new ItemStack(Material.PRISMARINE_SHARD);
        i.editMeta(m -> {
            m.setDisplayName(ChatColor.GOLD + "Aurelius");
            String it = "" + ChatColor.GRAY + ChatColor.ITALIC, head = "" + ChatColor.WHITE + ChatColor.BOLD;
            String name = "" + ChatColor.GOLD, keys = "" + ChatColor.DARK_GRAY;
            m.setLore(List.of(
                    it + "Golden chains, forged to bind",
                    it + "all who stand beneath the heavens.",
                    "",
                    head + "Abilities",
                    name + "Golden Chains " + keys + "[Right Click]",
                    name + "Heaven's Slam " + keys + "[Sneak before landing]",
                    name + "Sky Anchor " + keys + "[Left Click]",
                    name + "Great Anchor " + keys + "[Sneak + Left Click]",
                    name + "Gilded Parry " + keys + "[Swap Hands]"));
            m.setItemModel(new NamespacedKey("gilded", "chains"));
            m.setMaxStackSize(1);
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            stamp(m);
        });
        return i;
    }

    boolean isChains(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(key);
    }

    void addRecipe() {
        ShapedRecipe r = new ShapedRecipe(key, item());
        r.shape(" CG", "CAC", "BC ");
        r.setIngredient('C', Material.IRON_CHAIN);
        r.setIngredient('G', Material.GOLD_BLOCK);
        r.setIngredient('A', Material.GOLDEN_APPLE);
        r.setIngredient('B', Material.BREEZE_ROD);
        Bukkit.addRecipe(r);
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!c.getName().equals("gildedchains")) return legend.command(s, c.getName(), a);
        if (!(s instanceof Player p) || a.length != 1 || !a[0].equalsIgnoreCase("restore")) return false;
        return legend.command(s, "aurelius", new String[] {"give", p.getName()});
    }

    // ---- items ----
    void stamp(org.bukkit.inventory.meta.ItemMeta m) {
        m.getPersistentDataContainer().set(genKey, org.bukkit.persistence.PersistentDataType.INTEGER,
                getConfig().getInt("generation"));
    }

    ItemStack aegisItem() {
        ItemStack i = new ItemStack(Material.PRISMARINE_CRYSTALS);
        i.editMeta(m -> {
            String w = "" + ChatColor.WHITE, blue = "" + ChatColor.AQUA + ChatColor.BOLD;
            String it = "" + ChatColor.GRAY + ChatColor.ITALIC, key = "" + ChatColor.DARK_GRAY;
            m.setDisplayName(w + "The Controller of " + blue + "Aegis");
            m.setLore(List.of(it + "A controller to The Shield Of The Sky.", it + "He isn't the one in control.", "",
                    blue + "Base", w + "Binding Beam " + key + "[Left Click]",
                    w + "Shadow Pin " + key + "[Sneak + Left Click]", w + "Phantom Chain " + key + "[Right Click]",
                    w + "Falling Judgement " + key + "[Sneak + Right Click]", "",
                    blue + "Super " + key + "[Sneak + Swap Hands]", w + "Heaven's Verdict " + key + "[Left Click]",
                    w + "Genesis Ray " + key + "[Right Click]", "",
                    blue + "Passives", w + "Shield of The Sky", w + "Technology Advantage", w + "Myth",
                    w + "Lasting Power"));
            m.setItemModel(new NamespacedKey("gilded", "aegis"));
            m.setMaxStackSize(1);
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(aegisKey, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            stamp(m);
        });
        return i;
    }

    boolean isAegis(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(aegisKey);
    }

    boolean isLegendary(ItemStack i) { return isChains(i) || isAegis(i) || thanatos.is(i); }

    boolean hasAegis(Player p) { return Arrays.stream(p.getInventory().getContents()).anyMatch(this::isAegis); }

    boolean hasAurelius(Player p) { return Arrays.stream(p.getInventory().getContents()).anyMatch(this::isChains); }

    /** Removes legendaries left over from before a reset. */
    void purge(Inventory inv) {
        int now = getConfig().getInt("generation");
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack i = inv.getItem(slot);
            if (isLegendary(i) && i.getItemMeta().getPersistentDataContainer()
                    .getOrDefault(genKey, org.bukkit.persistence.PersistentDataType.INTEGER, 0) != now)
                inv.setItem(slot, null);
        }
    }

    void refreshLore(Player p) {
        int kills = Math.min(3, getConfig().getInt("midas." + p.getUniqueId() + ".kills"));
        String midas = ChatColor.WHITE + "Midas Touch"
                + (kills >= 3 ? "" : ChatColor.DARK_GRAY + " (locked " + kills + "/3)");
        for (ItemStack i : p.getInventory().getContents()) {
            if (!isChains(i)) continue;
            List<String> lore = new ArrayList<>(item().getItemMeta().getLore());
            lore.add("");
            lore.add("" + ChatColor.WHITE + ChatColor.BOLD + "Passives");
            lore.add(midas);
            lore.add(ChatColor.WHITE + "Key to Angelicide " + ChatColor.DARK_GRAY + "[Sneak + Swap Hands]");
            lore.add(ChatColor.WHITE + "Heavens Grace");
            lore.add(ChatColor.WHITE + "Myth");
            lore.add(ChatColor.WHITE + "Lasting Power");
            if (lore.equals(i.getItemMeta().getLore())) continue;
            i.editMeta(m -> m.setLore(lore));
        }
    }

    // ---- shared combat ----
    boolean aureliusDisabled(Player p) {
        return aureliusOff.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis();
    }

    boolean aegisDisabled(Player p) {
        return aegis.isStunned(p) || aegisOff.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis();
    }

    /** Shuts off a player's legendary abilities. */
    void silence(Player p, int seconds) {
        long until = System.currentTimeMillis() + seconds * 1000L;
        aureliusOff.merge(p.getUniqueId(), until, Math::max);
        aegisOff.merge(p.getUniqueId(), until, Math::max);
    }

    /** Disables a player's mace and Aurelius. */
    void disarm(Player p, int seconds) {
        aureliusOff.put(p.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
        p.setCooldown(Material.MACE, seconds * 20);
    }

    /** Damage that armor does reduce. */
    void strike(LivingEntity target, Player by, double amount, DamageType type) {
        target.setNoDamageTicks(0);
        boolean was = dealing;
        dealing = true;
        try {
            target.damage(amount * passives.weakness(by),
                    DamageSource.builder(type).withCausingEntity(by).withDirectEntity(by).build());
        } finally { dealing = was; }
    }

    private static final EquipmentSlot[] GEAR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    void wearAll(LivingEntity e, double fraction) {
        if (e.getEquipment() != null) for (EquipmentSlot slot : GEAR) wear(e.getEquipment(), slot, fraction);
    }

    /** Half of each item's remaining durability. */
    Map<EquipmentSlot, Integer> halfDurability(LivingEntity e) {
        Map<EquipmentSlot, Integer> out = new HashMap<>();
        if (e.getEquipment() == null) return out;
        for (EquipmentSlot slot : GEAR) {
            ItemStack i = e.getEquipment().getItem(slot);
            if (i.isEmpty() || !(i.getItemMeta() instanceof Damageable m) || m.isUnbreakable()) continue;
            int max = m.hasMaxDamage() ? m.getMaxDamage() : i.getType().getMaxDurability();
            if (max > 0) out.put(slot, (max - m.getDamage()) / 2);
        }
        return out;
    }

    void wearBy(LivingEntity e, EquipmentSlot slot, int points) {
        EntityEquipment eq = e.getEquipment();
        if (eq == null) return;
        ItemStack i = eq.getItem(slot);
        if (i.isEmpty() || !(i.getItemMeta() instanceof Damageable m) || m.isUnbreakable()) return;
        int max = m.hasMaxDamage() ? m.getMaxDamage() : i.getType().getMaxDurability();
        if (max <= 0) return;
        m.setDamage(Math.min(max - 1, m.getDamage() + points));
        i.setItemMeta(m);
        eq.setItem(slot, i);
    }

    void siphon(Player to, LivingEntity from) {
        EntityEquipment mine = to.getEquipment(), theirs = from.getEquipment();
        if (mine == null || theirs == null) return;
        for (int n = 0; n < 4; n++) {
            EquipmentSlot slot = GEAR[n];
            if (theirs.getItem(slot).isEmpty()) continue;
            wear(theirs, slot, 0.002);
            wear(mine, slot, -0.002);
        }
    }

    /** Uses up a held totem, as if it had saved them. */
    boolean popTotem(LivingEntity e) {
        EntityEquipment eq = e.getEquipment();
        if (eq == null) return false;
        for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
            ItemStack i = eq.getItem(slot);
            if (i.getType() != Material.TOTEM_OF_UNDYING) continue;
            i.setAmount(i.getAmount() - 1);
            eq.setItem(slot, i);
            e.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
            e.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
            e.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
            e.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, e.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.3);
            e.getWorld().playSound(e.getLocation(), "item.totem.use", 1, 1);
            return true;
        }
        return false;
    }

    void breakBlock(Block b, boolean drops) {
        if (b.isEmpty() || b.isLiquid() || b.getType().getHardness() < 0 || b.getState() instanceof TileState) return;
        if (drops) b.breakNaturally();
        else b.setType(Material.AIR);
    }

    private void aegisHud(Player p) {
        boolean high = aegis.superMode.contains(p.getUniqueId());
        String b = "" + ChatColor.AQUA, w = "" + ChatColor.WHITE + " ";
        String text = high
                ? b + "Verdict" + w + aegis.left(p, "verdict") + "   " + b + "Genesis" + w + aegis.left(p, "genesis")
                : b + "Bind" + w + aegis.left(p, "binding") + "  " + b + "Pin" + w + aegis.left(p, "pin") + "  "
                        + b + "Chain" + w + aegis.left(p, "phantom") + "  " + b + "Fall" + w + aegis.left(p, "judgement");
        p.sendActionBar(Component.text(text));
    }

    // ---- helpers ----
    void every(IntPredicate step) {
        new BukkitRunnable() {
            int t;
            @Override public void run() { if (!step.test(t++)) cancel(); }
        }.runTaskTimer(this, 0, 1);
    }

    void sound(Location l, String name) {
        for (String s : getConfig().getStringList("sounds." + name)) {
            String[] p = s.split(" ");
            l.getWorld().playSound(l, p[0], Float.parseFloat(p[1]), Float.parseFloat(p[2]));
        }
    }

    private static boolean alive(Entity e) {
        return e.isValid() && !e.isDead() && (!(e instanceof Player p) || p.isOnline());
    }

    boolean dealing;

    void hurt(LivingEntity target, Player by, double amount) {
        target.setNoDamageTicks(0);
        // starvation damage skips armor, enchantments and resistance
        dealing = true;
        try {
            target.damage(amount * passives.weakness(by), DamageSource.builder(DamageType.STARVE)
                    .withCausingEntity(by).withDirectEntity(by).build());
        } finally { dealing = false; }
    }

    private Chain chain(String model, float thick) {
        Chain c = new Chain(model, thick);
        live.add(c);
        return c;
    }

    private void drop(Chain c) { c.remove(); live.remove(c); }

    private static Location hand(Player p) { return p.getEyeLocation().add(0, -0.4, 0); }

    private static Location mid(Entity e) { return e.getLocation().add(0, e.getHeight() / 2, 0); }

    private boolean useCharge(Player p) {
        UUID id = p.getUniqueId();
        int max = getConfig().getInt("charges");
        int have = charges.getOrDefault(id, max);
        if (have <= 0) return false;
        charges.put(id, have - 1);
        if (recharging.add(id)) {
            int wait = getConfig().getInt("recharge-seconds") * 20;
            int[] timer = {0};
            every(t -> {
                if (++timer[0] >= wait) { refund(id); timer[0] = 0; }
                if (charges.getOrDefault(id, max) < max) return true;
                recharging.remove(id);
                return false;
            });
        }
        return true;
    }

    private void refund(UUID id) {
        int max = getConfig().getInt("charges");
        charges.put(id, Math.min(max, charges.getOrDefault(id, max) + 1));
    }

    private boolean ready(Map<UUID, Long> map, Player p, String name) {
        long now = System.currentTimeMillis(), until = map.getOrDefault(p.getUniqueId(), 0L);
        if (now >= until) return true;
        return false;
    }

    // ---- cooldown display ----
    private static Component icon(String glyph) {
        return Component.text(glyph).font(Key.key("gilded", "hud"));
    }

    private static Component label(String text) {
        return Component.text(text).font(Key.key("minecraft", "default"));
    }

    private static String left(Map<UUID, Long> map, Player p) {
        long ms = map.getOrDefault(p.getUniqueId(), 0L) - System.currentTimeMillis();
        return ms <= 0 ? "Ready" : (ms + 999) / 1000 + "s";
    }

    private void hud(Player p) {
        int have = charges.getOrDefault(p.getUniqueId(), getConfig().getInt("charges"));
        boolean again = followUp.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis();
        p.sendActionBar(Component.empty()
                .append(icon("\uE001")).append(label(" " + have + "    "))
                .append(icon("\uE002")).append(label(" " + (again ? "AGAIN" : left(anchorReady, p)) + "    "))
                .append(icon("\uE003")).append(label(" " + left(parryReady, p))));
    }

    // ---- flying chain ----
    interface Hit { void on(RayTraceResult r, Chain c); }

    /** pierce: keep going through living things, hitting each once */
    private void shoot(Player p, String model, float thick, boolean pierce, Hit hit) {
        Chain c = chain(model, thick);
        Location tip = p.getEyeLocation();
        Vector dir = tip.getDirection();
        double speed = getConfig().getDouble("chain-speed"), range = getConfig().getDouble("range");
        Set<Entity> seen = new HashSet<>();
        boolean slowable = !pierce && model.equals("link");
        double[] flown = {0};
        Location[] mark = {null};
        every(t -> {
            if (mark[0] != null) passives.chains.remove(mark[0]);
            if (!alive(p) || p.getWorld() != tip.getWorld() || flown[0] >= range || t > 200) {
                if (!pierce && flown[0] >= range) refund(p.getUniqueId());
                drop(c);
                return false;
            }
            double step = slowable ? speed * passives.chainSlow(p, tip) : speed;
            flown[0] += step;
            RayTraceResult r = tip.getWorld().rayTrace(tip, dir, step, FluidCollisionMode.NEVER, true,
                    0.3 * thick, e -> e != p && e instanceof LivingEntity && !(e instanceof ArmorStand)
                            && !seen.contains(e)
                            && !(e instanceof Player o && o.getGameMode() == GameMode.SPECTATOR));
            if (r == null) {
                tip.add(dir.clone().multiply(step));
                if (slowable) { mark[0] = tip.clone(); passives.chains.add(mark[0]); }
                c.draw(hand(p), tip);
                return true;
            }
            Location at = r.getHitPosition().toLocation(tip.getWorld());
            c.draw(hand(p), at);
            if (!slowable && r.getHitEntity() != null) passives.breakShield(r.getHitEntity());
            hit.on(r, c);
            if (pierce && r.getHitEntity() != null) { seen.add(r.getHitEntity()); return true; }
            return false;
        });
    }

    /** Adds speed toward the goal until arrival. A newer pull or a slam cancels it. */
    private void reel(LivingEntity who, java.util.function.Supplier<Location> goal, double stop, Chain c) {
        boolean precise = stop < 1;
        double accel = getConfig().getDouble("pull.acceleration"), top = getConfig().getDouble("pull.top-speed");
        int id = ++pullCount;
        pulls.put(who.getUniqueId(), id);
        double[] best = {Double.MAX_VALUE};
        int[] stuck = {0};
        Location[] last = {who.getLocation()};
        every(t -> {
            Location g = goal.get(), at = who.getLocation();
            if (pulls.getOrDefault(who.getUniqueId(), -1) != id || !alive(who) || g.getWorld() != who.getWorld()
                    || at.getWorld() != last[0].getWorld() || t > 60) { drop(c); return false; }
            Vector point = g.toVector();
            double dist = Math.min(point.distance(at.toVector()), Math.min(point.distance(mid(who).toVector()),
                    point.distance(who.getEyeLocation().toVector())));
            stuck[0] = t > 5 && at.distanceSquared(last[0]) < 0.04 ? stuck[0] + 1 : 0;
            last[0] = at;
            boolean landed = t > 8 && who.isOnGround()
                    && Math.hypot(g.getX() - at.getX(), g.getZ() - at.getZ()) <= stop + 1;
            if (dist <= stop || dist > best[0] + 1.5 || stuck[0] >= 3 || landed) {
                pulls.remove(who.getUniqueId());
                drop(c);
                return false;
            }
            best[0] = Math.min(best[0], dist);
            Vector from = precise ? at.toVector() : mid(who).toVector(); // aim the feet for a landing
            Vector dir = point.subtract(from).normalize(), v = who.getVelocity();
            double along = v.dot(dir);
            if (along < top) v.add(dir.clone().multiply(Math.min(accel, top - along)));
            if (precise) {
                // shed sideways drift and ease in as the spot gets close
                double forward = v.dot(dir);
                Vector drift = v.clone().subtract(dir.clone().multiply(forward));
                v.subtract(drift.multiply(0.75));
                double limit = Math.max(0.7, dist * 0.45);
                if (forward > limit) v.subtract(dir.clone().multiply(forward - limit));
            }
            v.setY(v.getY() + 0.04);
            if (who.isOnGround() && g.getY() > at.getY() - 0.5) v.setY(Math.max(v.getY(), 0.55));
            who.setVelocity(v);
            c.draw(mid(who), g);
            if (t % Math.max(2, 7 - t / 4) == 0) who.getWorld().playSound(at, "block.chain.step", 0.7f,
                    Math.min(1.5f, 0.9f + t * 0.03f));
            return true;
        });
    }

    /** Keeps the target on a short chain next to the holder. */
    private void tether(Player p, LivingEntity target, Chain c) {
        double leash = getConfig().getDouble("parry-hold.distance");
        int ticks = getConfig().getInt("parry-hold.seconds") * 20;
        pulls.remove(target.getUniqueId());
        every(t -> {
            if (t >= ticks || !alive(p) || !alive(target) || p.getWorld() != target.getWorld()
                    || p.getLocation().distanceSquared(target.getLocation()) > 1600) { drop(c); return false; }
            Vector to = p.getLocation().toVector().subtract(target.getLocation().toVector());
            double dist = to.length();
            if (dist > leash) {
                Vector pull = to.normalize().multiply(Math.min(1.4, 0.25 + (dist - leash) * 0.25));
                if (target.isOnGround()) pull.setY(Math.max(pull.getY(), 0.25));
                target.setVelocity(pull);
            }
            c.draw(hand(p), mid(target));
            return true;
        });
    }

    private void goldenHit(Player p, RayTraceResult r, Chain c) {
        Location at = r.getHitPosition().toLocation(p.getWorld());
        sound(at, "hit");
        impact(p, at);
        if (r.getHitEntity() instanceof LivingEntity target) {
            hurt(target, p, getConfig().getDouble("true-damage.golden"));
            if (target instanceof Player) reel(target, () -> mid(p), 3, c);
            else { refund(p.getUniqueId()); drop(c); }
        } else {
            armSlam(p);
            // ground shots steer onto the exact spot; walls and ceilings keep their momentum
            boolean ground = r.getHitBlockFace() == BlockFace.UP;
            reel(p, () -> at, ground ? 0.8 : 3, c);
        }
    }

    // ---- abilities ----
    void golden(Player p) {
        if (!useCharge(p)) return;
        // remember how high the fall started, even if they shoot mid-fall
        castHeight.put(p.getUniqueId(), p.getLocation().getY() + p.getFallDistance());
        sound(p.getLocation(), "shot");
        shoot(p, "link", 1f, false, (r, c) -> goldenHit(p, r, c));
    }

    boolean slamArmed(Player p) { return slamIds.containsKey(p.getUniqueId()); }

    /** Stays ready until they touch the ground. A new chain hit restarts it. */
    private void armSlam(Player p) {
        UUID uid = p.getUniqueId();
        int id = ++slamCount;
        slamIds.put(uid, id);
        Double cast = castHeight.remove(uid);
        double[] peak = {Math.max(p.getLocation().getY() + p.getFallDistance(), cast == null ? -1e9 : cast)};
        Location[] last = {p.getLocation()};
        Vector[] heading = {new Vector()};
        every(t -> {
            if (slamIds.getOrDefault(uid, -1) != id) return false;
            Location l = p.getLocation();
            if (!alive(p) || l.getWorld() != last[0].getWorld() || t > 600) { slamIds.remove(uid); return false; }
            Vector move = l.toVector().subtract(last[0].toVector()).setY(0);
            if (move.lengthSquared() > 0.01) heading[0] = move.normalize();
            last[0] = l;
            peak[0] = Math.max(peak[0], l.getY());
            if (!p.isOnGround()) return true;
            double fall = peak[0] - l.getY();
            if (p.isSneaking() && fall >= getConfig().getDouble("slam.min-fall")) {
                slamIds.remove(uid);
                slam(p, heading[0], fall);
                return false;
            }
            if (t < 10) return true; // the first half second on the ground is forgiven
            slamIds.remove(uid);
            return false;
        });
    }

    private void slam(Player p, Vector heading, double fall) {
        pulls.remove(p.getUniqueId()); // nothing may hold the launch back
        Location l = p.getLocation();
        sound(l, "slam");
        double radius = getConfig().getDouble("slam.radius");
        slamStar(l.clone().add(0, 0.15, 0), radius);
        fx.windBurst(l, (float) radius * 3);
        Bukkit.getScheduler().runTaskLater(this, () -> fx.windBurst(l, (float) radius * 2), 3);
        boolean hitAny = false;
        for (LivingEntity e : l.getNearbyLivingEntities(radius)) {
            if (e == p || e instanceof ArmorStand) continue;
            if (e instanceof Player o) {
                noBurst.put(o.getUniqueId(), System.currentTimeMillis() + 20000);
                if (o.isBlocking()) o.setCooldown(Material.SHIELD, 400);
            }
            hurt(e, p, getConfig().getDouble("true-damage.slam"));
            hitAny = true;
        }
        if (hitAny) refund(p.getUniqueId());
        launch(p, heading, fall);
    }

    /** Farther and higher the further you fell. Standing still sends you straight up. */
    private void launch(Player p, Vector heading, double fall) {
        double up = Math.min(2.2, 1.2 + fall * 0.05);
        double distance = Math.min(getConfig().getDouble("launch.max-distance"),
                getConfig().getDouble("launch.min-distance") + (fall - 3) * 1.5);
        fallSafe.add(p.getUniqueId());
        p.setVelocity(heading.clone().multiply(Math.min(3.9, distance / 11)).setY(up));
        every(t -> {
            if (!alive(p) || t > 400 || (t > 5 && p.isOnGround())) {
                Bukkit.getScheduler().runTaskLater(this, () -> fallSafe.remove(p.getUniqueId()), 5);
                return false;
            }
            dust(p.getLocation(), 4, 0.2);
            return true;
        });
    }

    void anchor(Player p) {
        Long until = followUp.remove(p.getUniqueId());
        if (until != null && until > System.currentTimeMillis()) { bigAnchor(p); return; }
        if (!ready(anchorReady, p, "Sky Anchor") || !useCharge(p)) return;
        anchorReady.put(p.getUniqueId(), System.currentTimeMillis() + getConfig().getInt("cooldowns.anchor") * 1000L);
        if (p.isSneaking()) { bigAnchor(p); return; }
        sound(p.getLocation(), "shot");
        shoot(p, "link", 1f, false, (r, c) -> {
            if (r.getHitEntity() instanceof LivingEntity target) { drop(c); lift(p, target); }
            else goldenHit(p, r, c);
        });
    }

    private void bigAnchor(Player p) {
        sound(p.getLocation(), "big-shot");
        shoot(p, "link", 3f, true, (r, c) -> {
            Location at = r.getHitPosition().toLocation(p.getWorld());
            impact(p, at);
            if (r.getHitEntity() instanceof LivingEntity target) {
                sound(at, "hit");
                hurt(target, p, getConfig().getDouble("true-damage.big-anchor"));
            } else {
                sound(at, "anchor-stick");
                every(t -> {
                    if (t < 60 && alive(p) && p.getWorld() == at.getWorld()) { c.draw(hand(p), at); return true; }
                    drop(c);
                    return false;
                });
            }
        });
    }

    private void lift(Player p, LivingEntity target) {
        hurt(target, p, getConfig().getDouble("true-damage.anchor"));
        sound(target.getLocation(), "anchor");
        Location at = mid(target);
        at.getWorld().spawnParticle(Particle.EXPLOSION, at, 3, 0.5, 0.5, 0.5, 0); // looks only
        at.getWorld().spawnParticle(Particle.END_ROD, at, 60, 0.1, 0.1, 0.1, 0.35);
        at.getWorld().playSound(at, "entity.generic.explode", 0.6f, 1.4f);
        impact(p, at);
        followUp.put(p.getUniqueId(), System.currentTimeMillis() + 6500);
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 130, 4));
        target.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 130, 1));
        Location base = target.getLocation();
        Chain c = chain("link", 0.7f);
        Vector bounce = new Vector(0, 1.15, 0);
        every(t -> {
            if (!alive(target) || target.getWorld() != base.getWorld() || t >= 130) { drop(c); return false; }
            Location hang = base.clone().add(0, 6 * Math.min(1, t / 60.0), 0);
            Location sigil = hang.clone().add(0, 7, 0);
            if (t > 0) {
                Vector pull = hang.toVector().subtract(target.getLocation().toVector()).multiply(0.035);
                bounce.add(pull).multiply(0.965);
            }
            target.setVelocity(bounce.clone().add(new Vector(0, 0.07, 0)));
            target.setFallDistance(0);
            Location top = target.getLocation().add(0, target.getHeight(), 0);
            c.draw(sigil, top);
            double a = t * 0.3;
            for (double side : new double[] {0, Math.PI}) {
                hang.getWorld().spawnParticle(Particle.END_ROD,
                        target.getLocation().add(Math.cos(a + side), 1, Math.sin(a + side)), 1, 0, 0, 0, 0);
                white(sigil.clone().add(Math.cos(a * 0.5 + side) * 1.4, 0, Math.sin(a * 0.5 + side) * 1.4));
            }
            if (t % 4 == 0) {
                dust(sigil, 14, 0.9);
                hang.getWorld().spawnParticle(Particle.END_ROD, base, 2, 0.6, 0.1, 0.6, 0.06);
            }
            if (t % 30 == 0) star(sigil, new Vector(1, 0, 0), new Vector(0, 0, 1), 1.4);
            if (t % 20 == 10) sound(target.getLocation(), "hang");
            if (t > 0 && t % 40 == 0) hurt(target, p, getConfig().getDouble("true-damage.anchor-tick"));
            return true;
        });
    }

    void parry(Player p) {
        if (!ready(parryReady, p, "Gilded Parry")) return;
        long now = System.currentTimeMillis();
        parryReady.put(p.getUniqueId(), now + getConfig().getInt("cooldowns.parry") * 1000L);
        parrying.put(p.getUniqueId(), now + 3000);
        sound(p.getLocation(), "parry-cling");
        Location start = p.getEyeLocation().add(0, -0.3, 0);
        Vector dir = start.getDirection();
        Chain c = chain("link_pale", 1f);
        double speed = 1.295 * 0.8 / 20; // 20% slower than crouch walking
        // two wind rings: the big one first, the half-size one just behind it
        Location mouth = start.clone().add(dir.clone().multiply(0.8));
        fx.pushRing(mouth, dir, 2.5f, speed, 60);
        Bukkit.getScheduler().runTaskLater(this, () -> fx.pushRing(mouth, dir, 1.25f, speed, 58), 2);
        every(t -> {
            if (!alive(p) || p.getWorld() != start.getWorld() || t >= 60) { drop(c); return false; }
            Location tip = start.clone().add(dir.clone().multiply(0.8 + speed * t));
            c.draw(hand(p), tip);
            for (LivingEntity e : tip.getNearbyLivingEntities(0.6)) {
                if (e == p || e instanceof ArmorStand) continue;
                sound(tip, "hit");
                passives.breakShield(e);
                debuff(e);
                tether(p, e, c);
                return false;
            }
            if (!tip.getBlock().isPassable()) { drop(c); return false; }
            return true;
        });
    }

    private void debuff(LivingEntity e) {
        e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 300, 4));
        Map<Attribute, Double> mods = Map.of(Attribute.GRAVITY, 0.04,
                Attribute.FALL_DAMAGE_MULTIPLIER, 0.5, Attribute.KNOCKBACK_RESISTANCE, 0.4);
        mods.forEach((attr, amount) -> {
            AttributeInstance in = e.getAttribute(attr);
            if (in == null) return;
            NamespacedKey k = new NamespacedKey(this, "parry_" + attr.getKey().getKey());
            in.removeModifier(k);
            AttributeModifier m = new AttributeModifier(k, amount, AttributeModifier.Operation.ADD_NUMBER,
                    EquipmentSlotGroup.ANY);
            in.addTransientModifier(m);
            Bukkit.getScheduler().runTaskLater(this, () -> in.removeModifier(k), 300);
        });
    }

    /** Called when a hit is blocked during the window. */
    void parried(Player p, LivingEntity attacker) {
        parrying.remove(p.getUniqueId());
        sound(p.getLocation(), "parry-hit");
        p.getWorld().spawnParticle(Particle.END_ROD, mid(p), 60, 0.6, 0.8, 0.6, 0.12);
        p.getWorld().spawnParticle(Particle.FIREWORK, mid(p), 40, 0.4, 0.5, 0.4, 0.2);
        impact(p, mid(attacker));
        p.getWorld().spawnParticle(Particle.END_ROD, mid(p), 30, 0.2, 0.2, 0.2, 0.2);
        p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), p.getHealth() + 2));
        EntityEquipment eq = p.getEquipment();
        for (EquipmentSlot s : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND})
            wear(eq, s, -0.05);
        if (attacker.getEquipment() != null) wear(attacker.getEquipment(), EquipmentSlot.HAND, 0.07);
        uncover(p);
        uncover(attacker);
    }

    private void wear(EntityEquipment eq, EquipmentSlot slot, double fraction) {
        ItemStack i = eq.getItem(slot);
        if (i.isEmpty() || !(i.getItemMeta() instanceof Damageable m)) return;
        int max = m.hasMaxDamage() ? m.getMaxDamage() : i.getType().getMaxDurability();
        if (max <= 0 || m.isUnbreakable()) return;
        int change = (int) Math.ceil(max * Math.abs(fraction)) * (fraction < 0 ? -1 : 1);
        m.setDamage(Math.max(0, Math.min(max - 1, m.getDamage() + change)));
        i.setItemMeta(m);
        eq.setItem(slot, i);
    }

    private void uncover(LivingEntity e) {
        for (int x = -1; x <= 1; x++)
            for (int y = 0; y <= 2; y++)
                for (int z = -1; z <= 1; z++) {
                    var b = e.getLocation().getBlock().getRelative(x, y, z);
                    if (!b.isEmpty() && !b.isLiquid() && b.getType().getHardness() >= 0
                            && !(b.getState() instanceof TileState)) b.breakNaturally();
                }
    }

    private void dust(Location l, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, count, spread, 0.1, spread,
                new Particle.DustOptions(Color.fromRGB(255, 208, 70), 1.2f));
    }

    /** A bright white four-pointed star on the ground, with sparkles that rise and fall. */
    private void slamStar(Location c, double radius) {
        World w = c.getWorld();
        var white = new Particle.DustOptions(Color.WHITE, 1.6f);
        Random random = new Random();
        List<Location> spots = new ArrayList<>();
        List<Vector> speeds = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            spots.add(c.clone());
            speeds.add(new Vector((random.nextDouble() - 0.5) * 0.35, 0.35 + random.nextDouble() * 0.35,
                    (random.nextDouble() - 0.5) * 0.35));
        }
        w.spawnParticle(Particle.END_ROD, c, 25, 0.2, 0.1, 0.2, 0.08);
        every(t -> {
            if (t % 4 == 0 && t < 40) // the star stays for two seconds
                for (double a = 0; a < Math.PI * 2; a += Math.PI / 80)
                    for (double size : new double[] {1, 0.65, 0.3}) {
                        double x = Math.pow(Math.cos(a), 3) * radius * size;
                        double z = Math.pow(Math.sin(a), 3) * radius * size;
                        w.spawnParticle(Particle.DUST, c.clone().add(x, 0, z), 1, 0, 0, 0, white);
                    }
            for (int i = 0; i < spots.size(); i++) {
                Vector v = speeds.get(i);
                spots.get(i).add(v);
                v.setY(v.getY() - 0.04);
                if (spots.get(i).getY() >= c.getY())
                    w.spawnParticle(Particle.DUST, spots.get(i), 1, 0, 0, 0, new Particle.DustOptions(Color.WHITE, 0.9f));
            }
            return t < 45;
        });
    }

    /** A star facing the player. */
    private void impact(Player viewer, Location at) {
        Vector look = viewer.getEyeLocation().getDirection();
        Vector a = look.clone().crossProduct(new Vector(0, 1, 0));
        if (a.lengthSquared() < 0.01) a = new Vector(1, 0, 0);
        a.normalize();
        star(at, a, a.clone().crossProduct(look).normalize(), 1.3);
    }

    void star(Location c, Vector a, Vector b, double radius) {
        Location[] tips = new Location[5];
        for (int i = 0; i < 5; i++) {
            double ang = Math.PI / 2 + i * Math.PI * 2 / 5;
            tips[i] = c.clone().add(a.clone().multiply(Math.cos(ang) * radius))
                    .add(b.clone().multiply(Math.sin(ang) * radius));
        }
        for (int i = 0; i < 5; i++) {
            Vector line = tips[(i + 2) % 5].toVector().subtract(tips[i].toVector());
            for (double s = 0; s < 1; s += 0.08) dust(tips[i].clone().add(line.clone().multiply(s)), 1, 0);
        }
    }

    private void white(Location l) {
        l.getWorld().spawnParticle(Particle.DUST, l, 1, 0, 0, 0,
                new Particle.DustOptions(Color.WHITE, 0.8f));
    }

    /** A golden trail at each hand and white sparkles drifting down around the wielder. */
    private void aura(Player p, Location feet, double t) {
        double yaw = Math.toRadians(feet.getYaw());
        Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector side = new Vector(Math.cos(yaw), 0, Math.sin(yaw));
        var gold = new Particle.DustOptions(Color.fromRGB(255, 196, 40), 0.7f);
        for (int hand : new int[] {-1, 1}) {
            Location at = feet.clone().add(side.clone().multiply(0.38 * hand))
                    .add(forward.clone().multiply(0.1)).add(0, p.getHeight() * 0.4, 0);
            at.getWorld().spawnParticle(Particle.DUST, at, 1, 0.02, 0.02, 0.02, gold);
        }
        if (Math.random() < 0.2) {
            Location at = feet.clone().add((Math.random() - 0.5) * 2, 1.4 + Math.random() * 1.2,
                    (Math.random() - 0.5) * 2);
            // count 0 turns the offsets into a direction: straight down
            at.getWorld().spawnParticle(Particle.END_ROD, at, 0, 0, -1, 0, 0.04);
        }
    }

    private void halo(Location c, Vector dir) {
        Vector a = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (a.lengthSquared() < 0.01) a = new Vector(1, 0, 0);
        a.normalize();
        Vector b = dir.clone().crossProduct(a).normalize();
        for (double r = 0; r < Math.PI * 2; r += Math.PI / 8)
            dust(c.clone().add(a.clone().multiply(Math.cos(r) * 0.5)).add(b.clone().multiply(Math.sin(r) * 0.5)), 1, 0);
    }
}
