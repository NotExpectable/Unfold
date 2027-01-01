package gilded;

import java.util.*;
import org.bukkit.*;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import org.joml.Matrix3f;
import org.bukkit.util.Transformation;
import org.bukkit.entity.Display;

/** The haunted blade: normal weapon, or ability mode (sneak + swap hands). */
final class Thanatos implements Listener {
    private final GildedChains g;
    private final NamespacedKey key;
    private final Set<UUID> ability = new HashSet<>(), busy = new HashSet<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> borrowed = new HashMap<>(), dropped = new HashMap<>();
    private static final class Mark { int count; long until; }
    private final Map<String, Mark> marks = new HashMap<>(); // owner + target
    private final Map<UUID, int[]> combo = new HashMap<>(); // step, tick of last cut
    private final Map<UUID, ItemDisplay> orbit = new HashMap<>();
    private Player reaping; // set only while a Grave Mark bursts

    Thanatos(GildedChains g) {
        this.g = g;
        key = new NamespacedKey(g, "thanatos");
    }

    boolean is(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(key);
    }

    ItemStack item() {
        ItemStack i = new ItemStack(Material.NETHERITE_SWORD);
        i.editMeta(m -> {
            String head = "" + ChatColor.DARK_RED + ChatColor.BOLD, w = "" + ChatColor.LIGHT_PURPLE;
            String grey = "" + ChatColor.DARK_GRAY, it = "" + ChatColor.GRAY + ChatColor.ITALIC;
            m.setDisplayName(head + "Thanatos");
            m.setLore(List.of(it + "Forged where the dead still burn.", "",
                    head + "Ability Mode " + grey + "[Sneak + Swap Hands]",
                    w + "Soul Rend " + grey + "[Left Click x3]", w + "Reaper's Passage " + grey + "[Right Click]",
                    w + "Graveyard of Blades " + grey + "[Sneak + Left Click]",
                    w + "Dread Presence " + grey + "[Sneak + Right Click]",
                    w + "Shadow Dash " + grey + "[Double-tap a movement key]", "",
                    head + "Passives", w + "Unfinished Business", w + "Borrowed Time"));
            m.setItemModel(new NamespacedKey("gilded", "thanatos"));
            m.setUnbreakable(true);
            m.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            g.stamp(m);
        });
        return i;
    }

    void addRecipe() {
        Bukkit.removeRecipe(key);
        if (g.getConfig().getBoolean("thanatosCrafted")) return;
        ShapedRecipe r = new ShapedRecipe(key, item());
        r.shape("CKC", "LSL", "CKC");
        r.setIngredient('C', Material.CRYING_OBSIDIAN);
        r.setIngredient('K', Material.WITHER_SKELETON_SKULL);
        r.setIngredient('L', Material.SOUL_LANTERN);
        r.setIngredient('S', Material.NETHERITE_SWORD);
        Bukkit.addRecipe(r);
    }

    void clear() {
        cooldowns.clear();
        marks.clear();
        combo.clear();
        ability.clear();
        orbit.values().forEach(ItemDisplay::remove);
        orbit.clear();
    }

    private boolean has(Player p) { return Arrays.stream(p.getInventory().getContents()).anyMatch(this::is); }

    private boolean holds(Player p) { return is(p.getInventory().getItemInMainHand()); }

    private boolean casting(Player p) { return holds(p) && ability.contains(p.getUniqueId()); }

    @EventHandler public void craft(CraftItemEvent e) {
        if (!is(e.getRecipe().getResult())) return;
        if (g.getConfig().getBoolean("thanatosCrafted") || !e.getCursor().isEmpty()
                || (e.getClick() != ClickType.LEFT && e.getClick() != ClickType.RIGHT)) {
            e.setCancelled(true);
            return;
        }
        g.getConfig().set("thanatosCrafted", true);
        g.saveConfig();
        Bukkit.getScheduler().runTask(g, () -> Bukkit.removeRecipe(key));
        Bukkit.broadcastMessage(ChatColor.DARK_RED + e.getWhoClicked().getName() + " has awakened Thanatos...");
        for (Player p : Bukkit.getOnlinePlayers()) sound(p.getLocation(), "entity.wither.spawn", 0.5f, 0.6f);
    }

    // ---- input ----
    @EventHandler public void swap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (!holds(p) || !p.isSneaking() || g.aegis.isStunned(p)) return;
        e.setCancelled(true);
        boolean on = ability.add(p.getUniqueId());
        if (!on) ability.remove(p.getUniqueId());
        sound(p.getLocation(), on ? "block.sculk_shrieker.shriek" : "block.soul_sand.break", 0.7f, on ? 1.4f : 0.7f);
        violet(p.getLocation().add(0, 1, 0), 30, 0.5);
        red(p.getLocation().add(0, 1, 0), 20, 0.4);
    }

    @EventHandler public void use(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() == Action.PHYSICAL || !casting(p)
                || g.aegis.isStunned(p)) return;
        e.setCancelled(true);
        if (e.getAction().isRightClick()) right(p);
        else if (System.currentTimeMillis() - dropped.getOrDefault(p.getUniqueId(), 0L) > 100) left(p);
    }

    @EventHandler public void useOn(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !casting(e.getPlayer()) || g.aegis.isStunned(e.getPlayer())) return;
        e.setCancelled(true);
        right(e.getPlayer());
    }

    @EventHandler public void drop(PlayerDropItemEvent e) {
        dropped.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void melee(EntityDamageByEntityEvent e) {
        if (g.dealing || !(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)
                || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK || !holds(p)) return;
        if (ability.contains(p.getUniqueId())) {
            e.setCancelled(true);
            left(p);
            return;
        }
        if (borrowed.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis()) {
            double amount = e.getDamage() * 0.3;
            Bukkit.getScheduler().runTaskLater(g, () -> {
                if (v.isDead() || !p.isOnline()) return;
                slash(p.getEyeLocation(), p.getEyeLocation().getDirection(), 0.7, 2.8, false);
                g.strike(v, p, amount, DamageType.PLAYER_ATTACK);
            }, 10);
        }
    }

    // ---- Borrowed Time ----
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void borrowedTime(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !has(p)) return;
        long now = System.currentTimeMillis();
        if (borrowed.getOrDefault(p.getUniqueId(), 0L) > now) {
            e.setDamage(e.getDamage() * 0.7);
        } else if (p.getHealth() - e.getFinalDamage() <= 8 && p.getHealth() > e.getFinalDamage()
                && ready(p, "borrowed")) {
            start(p, "borrowed", 120);
            borrowed.put(p.getUniqueId(), now + 5000);
            sound(p.getLocation(), "entity.warden.heartbeat", 2, 0.8f);
            sound(p.getLocation(), "particle.soul_escape", 3, 0.6f);
            g.every(t -> {
                violet(p.getLocation().add(0, 1, 0), 4, 0.4);
                return t < 100 && p.isOnline() && !p.isDead();
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void death(PlayerDeathEvent e) {
        if (reaping != null) e.setDeathMessage(e.getEntity().getName() + " was claimed by " + reaping.getName()
                + "'s " + ChatColor.DARK_RED + "[Thanatos]" + ChatColor.RESET + ".");
    }

    // ---- cooldowns and display ----
    private boolean ready(Player p, String move) {
        return cooldowns.getOrDefault(p.getUniqueId() + move, 0L) <= System.currentTimeMillis();
    }

    private void start(Player p, String move, int seconds) {
        cooldowns.put(p.getUniqueId() + move, System.currentTimeMillis() + seconds * 1000L);
    }

    private String time(Player p, String move) {
        long ms = cooldowns.getOrDefault(p.getUniqueId() + move, 0L) - System.currentTimeMillis();
        return ChatColor.WHITE + " " + (ms <= 0 ? "Ready" : (ms + 999) / 1000 + "s") + "  " + ChatColor.DARK_RED;
    }

    void tick(int t) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            boolean open = casting(p) && !p.isDead();
            if (is(hand)) setModel(hand, open ? "thanatos_open" : "thanatos");
            ItemDisplay ghost = orbit.get(p.getUniqueId());
            if (!open || p.isInvisible()) {
                if (ghost != null) { ghost.remove(); orbit.remove(p.getUniqueId()); }
                if (is(hand) && t % 6 == 0 && !p.isInvisible()) violet(p.getLocation().add(0, 1, 0), 1, 0.3);
                continue;
            }
            double a = t * 0.12;
            Location at = p.getLocation().add(Math.cos(a) * 1.3, 1.1 + Math.sin(t * 0.08) * 0.2, Math.sin(a) * 1.3);
            if (ghost == null || !ghost.isValid() || ghost.getWorld() != p.getWorld()) {
                if (ghost != null) ghost.remove();
                ghost = display(at, "thanatos_ghost");
                orbit.put(p.getUniqueId(), ghost);
            }
            at.setYaw(0);
            at.setPitch(0);
            ghost.teleport(at);
            set(ghost, new Quaternionf().rotateY((float) -a).rotateZ(0.35f), 0.7f, 0.7f, 0.7f);
            violet(p.getLocation().add(0, 0.15, 0), 3, 0.45);
            if (t % 4 == 0) red(p.getLocation().add(0, 1, 0), 2, 0.4);
            if (t % 40 == 0) sound(p.getLocation(), "entity.warden.heartbeat", 0.4f, 0.7f);
            if (t % 5 == 0)
                p.sendActionBar(net.kyori.adventure.text.Component.text(ChatColor.DARK_RED + "Rend" + time(p, "rend")
                        + "Passage" + time(p, "passage") + "Graveyard" + time(p, "graveyard")
                        + "Dread" + time(p, "dread")));
        }
        orbit.entrySet().removeIf(en -> {
            if (Bukkit.getPlayer(en.getKey()) != null) return false;
            en.getValue().remove();
            return true;
        });
    }

    private void setModel(ItemStack i, String name) {
        NamespacedKey wanted = new NamespacedKey("gilded", name);
        if (!wanted.equals(i.getItemMeta().getItemModel())) i.editMeta(m -> m.setItemModel(wanted));
    }

    // ---- helpers ----
    private void sound(Location l, String s, float volume, float pitch) {
        l.getWorld().playSound(l, s, volume, pitch);
    }

    private void dust(Location l, int n, double spread, Color color, float size) {
        l.getWorld().spawnParticle(Particle.DUST, l, n, spread, spread, spread, new Particle.DustOptions(color, size));
    }

    private void violet(Location l, int n, double spread) {
        dust(l, n, spread, Color.fromRGB(120, 30, 200), 1.1f);
        l.getWorld().spawnParticle(Particle.PORTAL, l, n, spread, spread, spread, 0.1);
    }

    private void red(Location l, int n, double spread) { dust(l, n, spread, Color.fromRGB(200, 10, 30), 1.2f); }

    private ItemDisplay display(Location at, String model) {
        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(m -> m.setItemModel(new NamespacedKey("gilded", model)));
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return l.getWorld().spawn(l, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(3);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            set(d, new Quaternionf(), 0.01f, 0.01f, 0.01f);
        });
    }

    private void set(ItemDisplay d, Quaternionf turn, float x, float y, float z) {
        d.setInterpolationDelay(0);
        d.setTransformation(new Transformation(new Vector3f(), turn, new Vector3f(x, y, z), new Quaternionf()));
    }

    private static final class Piece {
        ItemDisplay d; Location at; Vector fly; Quaternionf turn; float wide, thick, len; int born, life;
    }

    /**
     * A cut built from solid fragments: it sweeps across the arc, holds, then shatters.
     * roll tilts the plane; a negative radius sweeps the other way.
     */
    private void slash(Location origin, Vector direction, double roll, double radius, boolean heavy) {
        Vector dir = direction.clone().normalize();
        Vector right = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 0.01) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = right.clone().crossProduct(dir).normalize();
        Vector u = right.multiply(Math.cos(roll)).add(up.multiply(Math.sin(roll)));
        double sweep = radius < 0 ? -1 : 1, r = Math.abs(radius);
        Vector normal = u.clone().crossProduct(dir).normalize();
        int count = heavy ? 22 : 16;
        double span = Math.toRadians(170);
        float length = (float) (r * span / count * 1.7);
        String[] layers = {"cut_core", "cut_edge", "cut_flash", "cut_ghost"};
        List<Piece> pieces = new ArrayList<>();
        g.every(t -> {
            for (int i = t * 5; i < Math.min(count, t * 5 + 5); i++) {
                double phi = sweep * (-span / 2 + span * (i + 0.5) / count);
                float taper = (float) Math.sin(Math.PI * (i + 0.5) / count);
                Vector radial = dir.clone().multiply(Math.cos(phi)).add(u.clone().multiply(Math.sin(phi)));
                Vector tangent = u.clone().multiply(Math.cos(phi)).subtract(dir.clone().multiply(Math.sin(phi)));
                Vector x = normal.clone().crossProduct(tangent).normalize();
                Quaternionf turn = new Quaternionf().setFromNormalized(new Matrix3f(
                        x.toVector3f(), normal.toVector3f(), tangent.normalize().toVector3f()));
                double[] offset = {0, 0.42 * taper, 0.58 * taper, -0.75 * taper};
                float[] width = {0.9f, 0.28f, 0.1f, 0.55f};
                for (int layer = 0; layer < layers.length; layer++) {
                    Piece q = new Piece();
                    q.at = origin.clone().add(radial.clone().multiply(r * (heavy ? 1 : 0.95) + offset[layer]));
                    q.at.setYaw(0);
                    q.at.setPitch(0);
                    q.fly = radial.clone().multiply(0.18 + Math.random() * 0.2)
                            .add(Vector.getRandom().subtract(new Vector(0.5, 0.5, 0.5)).multiply(0.25));
                    q.turn = turn;
                    q.wide = width[layer] * taper * (heavy ? 1.6f : 1f);
                    q.thick = layer == 0 ? 0.16f : 0.1f;
                    q.len = length;
                    q.born = t + (layer == 3 ? 3 : 0);
                    q.life = layer == 2 ? 3 : heavy ? 9 : 6;
                    q.d = display(q.at, layers[layer]);
                    pieces.add(q);
                }
                if (i % 2 == 0) {
                    Location tip = origin.clone().add(radial.clone().multiply(r + 0.6));
                    violet(tip, 2, 0.15);
                    red(tip, 2, 0.1);
                }
            }
            pieces.removeIf(q -> {
                int age = t - q.born;
                if (age < 0) return false;
                if (age < q.life) {
                    set(q.d, q.turn, q.wide, q.thick, q.len);
                    return false;
                }
                int shard = age - q.life; // shatter
                if (shard >= 6 || q.len < 0.05f) { q.d.remove(); return true; }
                q.at.add(q.fly);
                q.d.teleport(q.at);
                float k = 1 - shard / 6f;
                set(q.d, new Quaternionf(q.turn).rotateXYZ(shard * 0.5f, shard * 0.4f, 0),
                        q.wide * k, q.thick * k, q.len * k * 0.6f);
                return false;
            });
            return !pieces.isEmpty() || t * 5 < count;
        });
        sound(origin, "entity.player.attack.sweep", 1.2f, 0.5f);
        sound(origin, "item.trident.riptide_1", 0.5f, 1.8f);
        sound(origin, "block.respawn_anchor.deplete", 0.4f, 1.9f);
    }

    /** A burning wound in the ground. */
    private void gash(Location from, Vector dir, float width, float length) {
        var floor = from.getWorld().rayTraceBlocks(from, new Vector(0, -1, 0), 6);
        if (floor == null) return;
        Location l = floor.getHitPosition().toLocation(from.getWorld()).add(0, 0.05, 0);
        ItemDisplay d = display(l, "gash");
        float yaw = (float) Math.atan2(dir.getX(), dir.getZ());
        g.every(t -> {
            float fade = t > 40 ? (60 - t) / 20f : 1;
            set(d, new Quaternionf().rotateY(yaw), width * fade, 1, length * Math.min(1, (t + 1) / 4f));
            if (t % 3 == 0 && t < 40) {
                Location p = l.clone().add(dir.clone().setY(0).multiply((Math.random() - 0.5) * length));
                p.getWorld().spawnParticle(Particle.DUST, p.add(0, 0.3, 0), 3, 0.2, 0.4, 0.2,
                        new Particle.DustOptions(Color.fromRGB(200, 10, 30), 1f));
            }
            if (t < 60) return true;
            d.remove();
            return false;
        });
        sound(l, "block.deepslate.break", 1.5f, 0.5f);
    }

    /** A frozen afterimage of the wielder. */
    private ArmorStand spirit(Player p, Location at) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, m -> m.setOwningPlayer(p));
        ArmorStand stand = at.getWorld().spawn(at, ArmorStand.class, a -> {
            a.setInvisible(true);
            a.setMarker(true);
            a.setPersistent(false);
            a.getEquipment().setHelmet(head);
            a.getEquipment().setChestplate(new ItemStack(Material.CHAINMAIL_CHESTPLATE));
            a.getEquipment().setItemInMainHand(item());
        });
        return stand;
    }

    private void mark(Player p, LivingEntity v) {
        long now = System.currentTimeMillis();
        Mark m = marks.computeIfAbsent("" + p.getUniqueId() + v.getUniqueId(), k -> new Mark());
        if (m.until < now) m.count = 0;
        m.count++;
        m.until = now + 8000;
        violet(v.getLocation().add(0, v.getHeight() + 0.4, 0), 6 * m.count, 0.15);
        sound(v.getLocation(), "block.soul_sand.place", 1, 0.6f);
        if (m.count < 3) return;
        m.count = 0;
        m.until = 0;
        slash(v.getLocation().add(0, 1, 0).subtract(p.getEyeLocation().getDirection()),
                p.getEyeLocation().getDirection(), 0.8, 1.6, false);
        slash(v.getLocation().add(0, 1, 0).subtract(p.getEyeLocation().getDirection()),
                p.getEyeLocation().getDirection(), -0.8, -1.6, false);
        sound(v.getLocation(), "entity.wither.break_block", 0.8f, 0.6f);
        reaping = p;
        g.hurt(v, p, 4);
        reaping = null;
        p.setHealth(Math.min(p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue(), p.getHealth() + 2));
    }

    // ---- abilities ----
    private void left(Player p) {
        if (busy.contains(p.getUniqueId())) return;
        if (p.isSneaking()) graveyard(p);
        else rend(p);
    }

    private void right(Player p) {
        if (busy.contains(p.getUniqueId())) return;
        if (p.isSneaking()) dread(p);
        else passage(p);
    }

    private List<LivingEntity> near(Player p, Location l, double radius) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : l.getNearbyLivingEntities(radius))
            if (e != p && !(e instanceof ArmorStand)
                    && !(e instanceof Player o && o.getGameMode() == GameMode.SPECTATOR)) out.add(e);
        return out;
    }

    private static Location middle(LivingEntity e) { return e.getLocation().add(0, e.getHeight() / 2, 0); }

    /** Three cuts in a row; the third splits the ground. */
    private void rend(Player p) {
        if (!ready(p, "rend")) return;
        int now = Bukkit.getCurrentTick();
        int[] c = combo.computeIfAbsent(p.getUniqueId(), k -> new int[] {0, 0});
        if (now - c[1] < 6) return;
        if (now - c[1] > 30) c[0] = 0;
        c[1] = now;
        int step = c[0];
        c[0] = (step + 1) % 3;
        Location eye = p.getEyeLocation().add(0, -0.3, 0);
        Vector dir = p.getEyeLocation().getDirection();
        boolean last = step == 2;
        slash(eye, dir, step == 0 ? 0.45 : step == 1 ? -0.45 : 1.5, step == 1 ? -3.8 : last ? 5 : 3.8, last);
        tearFloor(p, dir, last ? 9 : 5, last ? 1 : 0, last ? 2 : 1);
        for (LivingEntity e : near(p, eye, last ? 7 : 5)) {
            Vector to = middle(e).toVector().subtract(eye.toVector());
            if (to.length() > 1.2 && to.normalize().dot(dir) < (last ? 0.7 : 0.45)) continue;
            g.strike(e, p, last ? 10 : 7, DamageType.PLAYER_ATTACK);
            if (last) mark(p, e);
        }
        if (last) {
            Vector flat = dir.clone().setY(0);
            if (flat.lengthSquared() < 0.01) flat = new Vector(1, 0, 0);
            flat.normalize();
            gash(p.getLocation().add(flat.clone().multiply(4)).add(0, 1, 0), flat, 2.2f, 7);
            sound(eye, "entity.wither.break_block", 1, 0.6f);
            start(p, "rend", 4);
        }
    }

    /** Cross the target, then every cut lands at once. */
    private void passage(Player p) {
        if (!ready(p, "passage")) return;
        start(p, "passage", 14);
        Location home = p.getLocation();
        Vector dir = p.getEyeLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(1, 0, 0);
        dir.normalize();
        Vector way = dir;
        Location end = home.clone();
        for (double d = 0.5; d <= 10; d += 0.5) {
            Location step = home.clone().add(way.clone().multiply(d));
            if (!step.getBlock().isPassable() || !step.clone().add(0, 1, 0).getBlock().isPassable()) break;
            end = step;
        }
        Location landing = end; // fixed copy for the delayed cuts
        double length = landing.distance(home);
        List<ArmorStand> images = new ArrayList<>();
        Set<LivingEntity> crossed = new HashSet<>();
        for (double d = 0; d <= length; d += 2.5) {
            Location at = home.clone().add(way.clone().multiply(d));
            images.add(spirit(p, at));
            violet(at.clone().add(0, 1, 0), 25, 0.5);
            for (LivingEntity e : near(p, at, 2.5)) if (crossed.add(e)) g.strike(e, p, 6, DamageType.PLAYER_ATTACK);
        }
        p.teleport(landing);
        p.setInvisible(true);
        sound(home, "entity.wither.shoot", 0.8f, 1.7f);
        sound(landing, "particle.soul_escape", 3, 0.5f);
        g.every(t -> {
            if (t == 8) p.setInvisible(false);
            if (t < 14) return true;
            p.setInvisible(false);
            for (ArmorStand image : images) {
                Location at = image.getLocation().add(0, 1, 0);
                slash(at.clone().subtract(way), way, 0.8, 1.9, false);
                slash(at.clone().subtract(way), way, -0.8, -1.9, false);
                image.remove();
            }
            gash(home.clone().add(way.clone().multiply(length / 2)).add(0, 1, 0), way, 1.2f, (float) length + 2);
            sound(landing, "entity.lightning_bolt.impact", 1.5f, 0.6f);
            for (LivingEntity e : crossed) {
                if (e.isDead() || !e.isValid() || !p.isOnline()) continue;
                g.strike(e, p, 8, DamageType.PLAYER_ATTACK);
                mark(p, e);
            }
            return false;
        });
    }

    /** Swords claw out of the ground, circle overhead, then fly one by one. */
    private void graveyard(Player p) {
        if (!ready(p, "graveyard")) return;
        start(p, "graveyard", 35);
        int count = 14;
        Location base = p.getLocation();
        ItemDisplay[] swords = new ItemDisplay[count];
        Location[] at = new Location[count];
        Vector[] flight = new Vector[count];
        int[] age = new int[count];
        for (int i = 0; i < count; i++) {
            double a = i * Math.PI * 2 / count;
            at[i] = base.clone().add(Math.cos(a) * 3, -1, Math.sin(a) * 3);
            swords[i] = display(at[i], "thanatos");
            seal(at[i].clone().add(0, 1, 0), 1.2f, 30);
        }
        sound(base, "block.sculk_shrieker.shriek", 1, 0.7f);
        sound(base, "entity.wither.ambient", 1, 0.6f);
        g.every(t -> {
            if (!p.isOnline() || p.isDead() || p.getWorld() != base.getWorld() || t > 100) {
                for (ItemDisplay d : swords) d.remove();
                return false;
            }
            for (int i = 0; i < count; i++) {
                if (!swords[i].isValid()) continue;
                Location view = p.getLocation();
                double yaw = Math.toRadians(view.getYaw());
                Quaternionf pose = new Quaternionf().rotateY((float) -yaw);
                if (t < 12) at[i].add(0, 0.17, 0); // rising, tip up
                else if (flight[i] == null) {
                    Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
                    Vector side = new Vector(Math.cos(yaw), 0, Math.sin(yaw));
                    double across = (i - (count - 1) / 2.0) * 0.55;
                    Location slot = view.clone().add(side.multiply(across)).subtract(forward.multiply(1.2))
                            .add(0, 3.4 - across * across * 0.09, 0);
                    at[i].add(slot.toVector().subtract(at[i].toVector()).multiply(0.45));
                    var hit = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(),
                            30, 0.8, e -> e != p && e instanceof LivingEntity && !(e instanceof ArmorStand));
                    Location goal = hit != null ? middle((LivingEntity) hit.getHitEntity())
                            : p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(20));
                    Vector aim = goal.toVector().subtract(at[i].toVector()).normalize();
                    pose = pointing(aim);
                    if (t >= 22 + i * 3) {
                        flight[i] = aim;
                        g.fx.pushRing(at[i], aim, 1.6f, 0.1, 8);
                        sound(at[i], "item.trident.throw", 1, 0.6f);
                    }
                }
                if (flight[i] != null) {
                    at[i].add(flight[i].clone().multiply(1.6));
                    pose = pointing(flight[i]);
                    red(at[i], 3, 0.1);
                    violet(at[i], 3, 0.15);
                    List<LivingEntity> struck = near(p, at[i], 1.2);
                    if (!struck.isEmpty()) g.strike(struck.get(0), p, 2, DamageType.PLAYER_ATTACK);
                    if (!struck.isEmpty() || ++age[i] > 18 || !at[i].getBlock().isPassable()) {
                        slash(at[i].clone().subtract(flight[i]), flight[i], Math.random() * 3, 1.2, false);
                        swords[i].remove();
                        continue;
                    }
                }
                swords[i].teleport(at[i]);
                set(swords[i], pose, 1.1f, 1.1f, 1.1f);
            }
            for (ItemDisplay d : swords) if (d.isValid()) return true;
            return false;
        });
    }

    /** Turns a model's upright blade to point along a direction, without any spin. */
    private Quaternionf pointing(Vector dir) {
        return new Quaternionf().rotateY((float) Math.atan2(dir.getX(), dir.getZ()))
                .rotateX((float) Math.acos(Math.max(-1, Math.min(1, dir.getY()))));
    }

    /** Thanatos's own thorned seal. */
    private void seal(Location at, float size, int ticks) {
        ItemDisplay d = display(at.clone().add(0, 0.05, 0), "dread_seal");
        g.every(t -> {
            if (t >= ticks) { d.remove(); return false; }
            float grow = (float) Math.min(1, Math.min((t + 1) / 6.0, (ticks - t) / 10.0));
            set(d, new Quaternionf().rotateY(t * 0.03f), size * grow, 1, size * grow);
            return true;
        });
    }

    /** Breaks a trench in the floor ahead. Containers and bedrock survive. */
    private void tearFloor(Player p, Vector dir, int length, int halfWidth, int depth) {
        Vector flat = dir.clone().setY(0);
        if (flat.lengthSquared() < 0.01) return;
        flat.normalize();
        Vector side = new Vector(-flat.getZ(), 0, flat.getX());
        Location feet = p.getLocation().add(0, -0.5, 0);
        g.every(t -> {
            int d = t + 2;
            if (d > length) return false;
            for (int w = -halfWidth; w <= halfWidth; w++)
                for (int y = 0; y < depth; y++) {
                    var b = feet.clone().add(flat.clone().multiply(d)).add(side.clone().multiply(w)).add(0, -y, 0)
                            .getBlock();
                    if (b.isEmpty()) continue;
                    b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 1, 0.5), 8, 0.3, 0.2, 0.3,
                            b.getBlockData());
                    g.breakBlock(b, false);
                }
            return true;
        });
    }

    /** Spooks everyone close by for 7 seconds. */
    private void dread(Player p) {
        if (!ready(p, "dread")) return;
        List<LivingEntity> victims = near(p, p.getLocation(), 12);
        if (victims.isEmpty()) return;
        start(p, "dread", 60);
        seal(p.getLocation(), 12, 40);
        violet(p.getLocation().add(0, 1, 0), 150, 2.5);
        red(p.getLocation().add(0, 1, 0), 80, 2);
        sound(p.getLocation(), "entity.warden.roar", 1.5f, 0.6f);
        sound(p.getLocation(), "entity.phantom.ambient", 2, 0.5f);
        for (LivingEntity e : victims) {
            e.addPotionEffect(effect(org.bukkit.potion.PotionEffectType.SLOWNESS));
            e.addPotionEffect(effect(org.bukkit.potion.PotionEffectType.DARKNESS));
            e.addPotionEffect(effect(org.bukkit.potion.PotionEffectType.NAUSEA));
            if (e instanceof Player o) spook(o);
        }
    }

    private org.bukkit.potion.PotionEffect effect(org.bukkit.potion.PotionEffectType type) {
        return new org.bukkit.potion.PotionEffect(type, 140, 0);
    }

    private void spook(Player o) {
        g.silence(o, 7);
        var bar = Bukkit.createBossBar(ChatColor.DARK_PURPLE + "" + ChatColor.BOLD + "SPOOKED",
                org.bukkit.boss.BarColor.PURPLE, org.bukkit.boss.BarStyle.SOLID);
        bar.addPlayer(o);
        float drain = o.getSaturation() / 7f;
        g.every(t -> {
            if (t >= 140 || !o.isOnline() || o.isDead()) { bar.removeAll(); return false; }
            bar.setProgress(1 - t / 140.0);
            if (t % 20 == 0) {
                o.setSaturation(Math.max(0, o.getSaturation() - drain));
                o.playSound(o.getLocation(), "entity.warden.heartbeat", 1, 0.7f);
            }
            if (t % 4 == 0) violet(o.getLocation().add(0, 2.2, 0), 2, 0.25);
            return true;
        });
    }

    // ---- Shadow Dash ----
    private final Map<String, Integer> tapped = new HashMap<>();
    private final Map<UUID, org.bukkit.Input> held = new HashMap<>();

    @EventHandler public void input(PlayerInputEvent e) {
        Player p = e.getPlayer();
        org.bukkit.Input now = e.getInput(), before = held.put(p.getUniqueId(), now);
        if (before == null || !casting(p) || g.aegis.isStunned(p)) return;
        if (now.isForward() && !before.isForward()) tap(p, "w", 0);
        if (now.isBackward() && !before.isBackward()) tap(p, "s", 180);
        if (now.isLeft() && !before.isLeft()) tap(p, "a", -90);
        if (now.isRight() && !before.isRight()) tap(p, "d", 90);
    }

    private void tap(Player p, String move, int turn) {
        int tick = Bukkit.getCurrentTick();
        Integer last = tapped.put(p.getUniqueId() + move, tick);
        if (last == null || tick - last > 6 || !ready(p, "dash")) return;
        start(p, "dash", 1);
        tapped.remove(p.getUniqueId() + move);
        double yaw = Math.toRadians(p.getLocation().getYaw() + turn);
        Vector push = new Vector(-Math.sin(yaw), 0, Math.cos(yaw)); // 1 block a tick for 3 ticks
        sound(p.getLocation(), "entity.wither.shoot", 0.4f, 2);
        g.every(t -> {
            if (!p.isOnline() || p.isDead()) return false;
            if (t >= 3) {
                p.setVelocity(push.clone().multiply(0.2));
                return false;
            }
            p.setVelocity(push.clone().setY(0.05));
            violet(p.getLocation().add(0, 1, 0), 12, 0.3);
            red(p.getLocation().add(0, 1, 0), 6, 0.3);
            return true;
        });
    }

    /** In daily use: only a thin red afterimage on each swing. */
    @EventHandler public void swing(PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        if (!holds(p) || casting(p) || p.isInvisible()) return;
        Location eye = p.getEyeLocation().add(0, -0.3, 0);
        Vector dir = eye.getDirection(), right = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 0.01) return;
        right.normalize();
        for (double a = -1; a <= 1; a += 0.15)
            dust(eye.clone().add(dir.clone().multiply(Math.cos(a) * 2)).add(right.clone().multiply(Math.sin(a) * 2))
                    .add(0, a * 0.35, 0), 1, 0, Color.fromRGB(170, 0, 30), 0.6f);
    }
}
