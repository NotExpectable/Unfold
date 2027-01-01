package gilded;

import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The Controller of Aegis: base moves and Super ultimates. */
final class Aegis {
    private final GildedChains g;
    final Set<UUID> superMode = new HashSet<>();
    final Map<UUID, Long> stunned = new HashMap<>(), healOnly = new HashMap<>();
    final Map<UUID, Location> locked = new HashMap<>();
    final Set<UUID> marked = new HashSet<>();
    final Map<UUID, Pin> pins = new HashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();

    static final class Pin { UUID owner; int left = 40, total = 40, sinceHit = 0; }

    Aegis(GildedChains g) { this.g = g; }

    boolean isStunned(Entity e) { return stunned.getOrDefault(e.getUniqueId(), 0L) > System.currentTimeMillis(); }
    boolean healingAllowed(Entity e) { return healOnly.getOrDefault(e.getUniqueId(), 0L) > System.currentTimeMillis(); }

    void toggle(Player p) {
        boolean on = superMode.add(p.getUniqueId());
        if (!on) superMode.remove(p.getUniqueId());
        Location l = mid(p);
        if (on) {
            p.getWorld().spawnParticle(Particle.EXPLOSION, l, 4, 0.6, 0.6, 0.6, 0);
            blue(l, 120, 1.2);
            white(p.getLocation().add(0, 0.1, 0), 80, 1.5);
            sound(l, "block.respawn_anchor.deplete", 1, 1.6f);
            sound(l, "entity.warden.sonic_boom", 0.6f, 0.6f);
            g.fx.pillar(p.getLocation(), 1.2f, 16);
            g.fx.impact(p.getLocation(), 4);
        } else {
            blue(l, 40, 0.6);
            sound(l, "block.beacon.deactivate", 1, 1.5f);
        }
    }

    void left(Player p) {
        if (busy.contains(p.getUniqueId()) || g.aegisDisabled(p)) return;
        if (superMode.contains(p.getUniqueId())) verdict(p);
        else if (p.isSneaking()) shadowPin(p);
        else binding(p);
    }

    void right(Player p) {
        if (busy.contains(p.getUniqueId()) || g.aegisDisabled(p)) return;
        if (superMode.contains(p.getUniqueId())) genesis(p);
        else if (p.isSneaking()) judgement(p);
        else phantom(p);
    }

    // ---- cooldowns ----
    String left(Player p, String move) {
        long ms = Math.max(cooldowns.getOrDefault(p.getUniqueId() + move, 0L),
                cooldowns.getOrDefault(p.getUniqueId() + "lock", 0L)) - System.currentTimeMillis();
        return ms <= 0 ? "Ready" : (ms + 999) / 1000 + "s";
    }

    private boolean ready(Player p, String move) { return left(p, move).equals("Ready"); }

    private void start(Player p, String move, int seconds) {
        cooldowns.put(p.getUniqueId() + move,
                System.currentTimeMillis() + g.getConfig().getInt("aegis." + move, seconds) * 1000L);
    }

    /** Ultimates lock every Aegis ability for 10 seconds. */
    private void lockout(Player p) { cooldowns.put(p.getUniqueId() + "lock", System.currentTimeMillis() + 10000); }

    void clearCooldowns() { cooldowns.clear(); superMode.clear(); }

    // ---- helpers ----
    private static Location mid(Entity e) { return e.getLocation().add(0, e.getHeight() / 2, 0); }

    private void sound(Location l, String s, float volume, float pitch) {
        l.getWorld().playSound(l, s, volume, pitch);
    }

    private void dust(Location l, Color color, float size, int count, double spread) {
        l.getWorld().spawnParticle(Particle.DUST, l, count, spread, spread, spread, 0,
                new Particle.DustOptions(color, size), true);
    }

    private void blue(Location l, int n, double s) { dust(l, Color.fromRGB(40, 150, 255), 1.4f, n, s); }
    private void gold(Location l, int n, double s) { dust(l, Color.fromRGB(255, 205, 60), 1f, n, s); }
    private void white(Location l, int n, double s) { dust(l, Color.WHITE, 1.2f, n, s); }

    private void ring(Location c, Vector a, Vector b, double r, Color color, float size) {
        int points = (int) Math.max(16, r * 14);
        for (int i = 0; i < points; i++) {
            double t = Math.PI * 2 * i / points;
            dust(c.clone().add(a.clone().multiply(Math.cos(t) * r)).add(b.clone().multiply(Math.sin(t) * r)),
                    color, size, 1, 0);
        }
    }

    private void flatRing(Location c, double r, Color color) {
        ring(c, new Vector(1, 0, 0), new Vector(0, 0, 1), r, color, 1.3f);
    }

    private LivingEntity aimed(Player p, int range) {
        Entity e = p.getTargetEntity(range);
        return e instanceof LivingEntity l && !(e instanceof ArmorStand) ? l : null;
    }

    private List<LivingEntity> foes(Player p, Location l, double radius) {
        List<LivingEntity> list = new ArrayList<>();
        for (LivingEntity e : l.getNearbyLivingEntities(radius)) {
            boolean player = e instanceof Player o && o.getGameMode() != GameMode.SPECTATOR
                    && o.getGameMode() != GameMode.CREATIVE;
            if (e != p && (player || e instanceof Enemy)) list.add(e);
        }
        list.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(l)));
        return list;
    }

    void stun(LivingEntity e, int ticks) {
        stunned.put(e.getUniqueId(), System.currentTimeMillis() + ticks * 50L);
        locked.put(e.getUniqueId(), e.getLocation());
        g.every(t -> {
            Location at = locked.get(e.getUniqueId());
            if (t < ticks && !e.isDead() && e.isValid() && isStunned(e) && at != null) {
                e.setVelocity(new Vector());
                if (e.getLocation().distanceSquared(at) > 0.01) e.teleport(at);
                return true;
            }
            stunned.remove(e.getUniqueId());
            locked.remove(e.getUniqueId());
            return false;
        });
    }

    // ---- base moves ----
    private void binding(Player p) {
        if (!ready(p, "binding")) return;
        LivingEntity target = aimed(p, 20);
        if (target == null) return;
        start(p, "binding", 30);
        Location home = p.getLocation();
        Vector back = target.getLocation().getDirection().setY(0);
        if (back.lengthSquared() < 0.01) back = new Vector(1, 0, 0);
        Location behind = target.getLocation().subtract(back.normalize().multiply(1.5));
        if (!behind.getBlock().isPassable()) behind = target.getLocation();
        blue(mid(p), 50, 0.5);
        p.teleport(behind);
        blue(mid(p), 50, 0.5);
        sound(behind, "entity.enderman.teleport", 1, 1.4f);
        sound(target.getLocation(), "block.beacon.activate", 1, 0.7f);
        stun(target, 60);
        g.wearAll(target, 0.04);
        g.fx.pillar(target.getLocation(), 0.9f, 60);
        g.fx.impact(target.getLocation(), 3.5f);
        g.every(t -> {
            if (t == 8 && p.isOnline() && !p.isDead()) {
                p.teleport(home);
                blue(mid(p), 50, 0.5);
                sound(home, "entity.enderman.teleport", 1, 1.4f);
            }
            if (t % 5 == 0) {
                Location top = target.getLocation().add(0, 4, 0);
                flatRing(top, 1.6, Color.fromRGB(40, 150, 255));
                g.star(top, new Vector(1, 0, 0), new Vector(0, 0, 1), 1.6);
            }
            return t < 60;
        });
    }

    private void shadowPin(Player p) {
        if (!ready(p, "pin")) return;
        List<LivingEntity> near = foes(p, p.getLocation(), 7);
        if (near.isEmpty()) return;
        start(p, "pin", 45);
        LivingEntity victim = near.get(0);
        for (LivingEntity e : near) {
            if (e == victim) continue;
            Vector away = e.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
            if (away.lengthSquared() > 0.01) e.setVelocity(away.normalize().multiply(1.8).setY(0.6));
        }
        for (double r = 1; r <= 7; r += 1.5) flatRing(p.getLocation().add(0, 0.2, 0), r, Color.fromRGB(40, 150, 255));
        sound(p.getLocation(), "entity.warden.sonic_boom", 1, 1.4f);
        Pin pin = new Pin();
        pin.owner = p.getUniqueId();
        pins.put(victim.getUniqueId(), pin);
        stun(victim, 80);
        g.fx.sigil(victim.getLocation(), 3.5f, 90);
        g.fx.shockwave(p.getLocation(), 14);
        g.every(t -> {
            pin.sinceHit++;
            if (victim.isDead() || !victim.isValid() || pin.left-- <= 0) {
                pins.remove(victim.getUniqueId());
                stunned.remove(victim.getUniqueId());
                return false;
            }
            white(victim.getLocation().add(0, 0.1, 0), 14, 0.7);
            if (t % 4 == 0) flatRing(victim.getLocation().add(0, 0.15, 0), 1.2, Color.WHITE);
            if (t % 10 == 9) g.hurt(victim, p, 1);
            return true;
        });
    }

    /** A hit from the owner adds half a second, up to four seconds in all. */
    void pinHit(LivingEntity victim, Player by) {
        Pin pin = pins.get(victim.getUniqueId());
        if (pin == null || !pin.owner.equals(by.getUniqueId()) || pin.sinceHit > 20) return;
        int add = Math.min(10, 80 - pin.total);
        pin.left += add;
        pin.total += add;
        pin.sinceHit = 0;
    }

    private void clone(Player p, Location at) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, m -> m.setOwningPlayer(p));
        ItemStack chest = new ItemStack(Material.LEATHER_CHESTPLATE);
        chest.editMeta(LeatherArmorMeta.class, m -> m.setColor(Color.fromRGB(40, 150, 255)));
        ArmorStand stand = at.getWorld().spawn(at, ArmorStand.class, a -> {
            a.setArms(true);
            a.setBasePlate(false);
            a.setMarker(true);
            a.setPersistent(false);
            a.getEquipment().setHelmet(head);
            a.getEquipment().setChestplate(chest);
            a.getEquipment().setItemInMainHand(new ItemStack(Material.NETHERITE_SWORD));
            a.setRightArmPose(new EulerAngle(Math.toRadians(-140), 0, 0));
        });
        blue(at.clone().add(0, 1, 0), 25, 0.4);
        g.every(t -> {
            if (t == 4) stand.setRightArmPose(new EulerAngle(Math.toRadians(-30), 0, 0));
            if (t < 16) return true;
            stand.remove();
            return false;
        });
    }

    private Location beside(LivingEntity target, double angle) {
        Location at = target.getLocation().add(Math.cos(angle) * 1.4, 0, Math.sin(angle) * 1.4);
        Vector face = target.getLocation().toVector().subtract(at.toVector());
        return at.setDirection(face);
    }

    private void phantom(Player p) {
        if (!ready(p, "phantom")) return;
        List<LivingEntity> near = foes(p, p.getLocation(), 15);
        if (near.isEmpty()) return;
        start(p, "phantom", 20);
        List<LivingEntity> chain = new ArrayList<>(near.subList(0, Math.min(3, near.size())));
        boolean single = chain.size() == 1;
        busy.add(p.getUniqueId());
        chain.forEach(e -> marked.add(e.getUniqueId()));
        g.every(t -> {
            int i = t / 6;
            if (t % 6 == 0 && i < chain.size() && p.isOnline() && !p.isDead()) {
                LivingEntity e = chain.get(i);
                p.teleport(beside(e, i * 2.1));
                sound(e.getLocation(), "entity.player.attack.sweep", 1, 1.4f);
                if (single) { clone(p, beside(e, 0)); clone(p, beside(e, Math.PI)); }
                else clone(p, beside(e, i * 2.1 + Math.PI));
            }
            if (t < chain.size() * 6 + 4) return true;
            busy.remove(p.getUniqueId());
            for (LivingEntity e : chain) {
                marked.remove(e.getUniqueId());
                if (e.isDead() || !p.isOnline()) continue;
                g.strike(e, p, single ? 16 : 8, DamageType.PLAYER_ATTACK);
                gold(mid(e), 30, 0.5);
                g.fx.sigil(e.getLocation(), 2.5f, 40);
                g.fx.shards(mid(e), 8);
                sound(e.getLocation(), "entity.player.attack.crit", 1, 0.8f);
            }
            return false;
        });
    }

    private ItemDisplay disc(Location at, String model, float size) {
        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(m -> m.setItemModel(new NamespacedKey("gilded", model)));
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return l.getWorld().spawn(l, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                    new Vector3f(size, 1, size), new Quaternionf()));
        });
    }

    private void spin(ItemDisplay d, float angle, float size) {
        d.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateY(angle),
                new Vector3f(size, 1, size), new Quaternionf()));
    }

    private void judgement(Player p) {
        if (!ready(p, "judgement")) return;
        start(p, "judgement", 40);
        busy.add(p.getUniqueId());
        g.fallSafe.add(p.getUniqueId());
        Location origin = p.getLocation();
        boolean low = p.getWorld().rayTraceBlocks(origin, new Vector(0, -1, 0), 3) != null;
        int rise = low ? 20 : 0;
        ItemDisplay[] rings = new ItemDisplay[2];
        if (low) {
            rings[0] = disc(origin.clone().add(0, 0.1, 0), "launch_ring", 3);
            sound(origin, "entity.wind_charge.wind_burst", 1, 0.8f);
        }
        boolean[] dashing = {false};
        Vector[] dir = {null};
        g.every(t -> {
            if (!p.isOnline() || p.isDead()) { end(p, rings); return false; }
            if (t < rise) {
                p.setVelocity(new Vector(0, t < 5 ? -0.15 : 0.62, 0));
                p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 6, 0.4, 0.1, 0.4, 0.05);
                return true;
            }
            if (t == rise) {
                if (rings[0] != null) rings[0].remove();
                p.setGravity(false);
                p.setRiptiding(true);
                rings[1] = disc(p.getLocation(), "charge_ring", 2.5f);
                for (LivingEntity e : foes(p, origin, 10))
                    e.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 40, 0));
            }
            if (t < rise + 20) {
                p.setVelocity(new Vector());
                if (rings[1].isValid()) {
                    Location flat = p.getLocation().add(0, -0.1, 0);
                    flat.setYaw(0);
                    flat.setPitch(0);
                    rings[1].teleport(flat);
                    spin(rings[1], t * 0.4f, 1.5f + (t - rise) * 0.08f);
                }
                if (t % 5 == 0) sound(p.getLocation(), "block.note_block.chime", 1, 0.8f + (t - rise) * 0.05f);
                return true;
            }
            if (!dashing[0]) {
                dashing[0] = true;
                dir[0] = p.getEyeLocation().getDirection();
                rings[1].remove();
                rings[0] = disc(p.getLocation(), "launch_ring", 4);
                sound(p.getLocation(), "item.trident.riptide_3", 1, 1);
            }
            if (t > rise + 56) { end(p, rings); return false; }
            p.setVelocity(dir[0].clone().multiply(1.8));
            blue(mid(p), 12, 0.3);
            for (LivingEntity e : p.getLocation().getNearbyLivingEntities(2)) {
                if (e == p || e instanceof ArmorStand) continue;
                end(p, rings);
                p.setVelocity(dir[0].clone().multiply(-0.7).setY(1));
                g.fx.pillar(e.getLocation(), 1.5f, 24);
                g.fx.impact(e.getLocation(), 5);
                sound(e.getLocation(), "entity.lightning_bolt.impact", 1, 1.2f);
                g.hurt(e, p, 8);
                if (e instanceof Player o) g.disarm(o, 8);
                return false;
            }
            boolean ground = t > rise + 22 && (p.isOnGround()
                    || p.getWorld().rayTraceBlocks(mid(p), dir[0], 2) != null);
            if (ground) {
                end(p, rings);
                drill(p);
                return false;
            }
            return true;
        });
    }

    private void end(Player p, ItemDisplay[] rings) {
        for (ItemDisplay d : rings) if (d != null) d.remove();
        p.setGravity(true);
        p.setRiptiding(false);
        busy.remove(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(g, () -> g.fallSafe.remove(p.getUniqueId()), 60);
    }

    private void drill(Player p) {
        g.every(t -> {
            if (!p.isOnline() || p.isDead()) return false;
            if (t % 2 == 0) {
                Location l = p.getLocation();
                for (int x = -1; x <= 1; x++)
                    for (int z = -1; z <= 1; z++) g.breakBlock(l.getBlock().getRelative(x, -1, z), false);
                p.teleport(l.clone().add(0, -1, 0).getBlock().isPassable() ? l.clone().add(0, -1, 0) : l);
                for (int i = 0; i < 3; i++) {
                    double a = t * 0.9 + i * 2.1;
                    blue(l.clone().add(Math.cos(a) * 1.3, 0.5, Math.sin(a) * 1.3), 4, 0.1);
                }
                sound(l, "block.stone.break", 1, 0.7f);
            }
            if (t < 9) return true;
            sound(p.getLocation(), "block.anvil.place", 0.5f, 2);
            g.fx.impact(p.getLocation(), 5);
            return false;
        });
    }

    // ---- super moves ----
    private void verdict(Player p) {
        if (!ready(p, "verdict")) return;
        LivingEntity target = aimed(p, 20);
        if (target == null) return;
        start(p, "verdict", 180);
        lockout(p);
        g.fallSafe.add(p.getUniqueId());
        p.setVelocity(new Vector(0, 1.3, 0));
        flatRing(p.getLocation(), 2, Color.fromRGB(40, 150, 255));
        sound(p.getLocation(), "entity.wind_charge.wind_burst", 1, 0.6f);
        sound(target.getLocation(), "block.beacon.deactivate", 2, 0.5f);
        g.every(t -> {
            if (t < 15) return true;
            if (!target.isDead() && p.isOnline()) judge(p, target);
            Bukkit.getScheduler().runTaskLater(g, () -> g.fallSafe.remove(p.getUniqueId()), 80);
            return false;
        });
    }

    private void judge(Player p, LivingEntity target) {
        Location base = target.getLocation();
        // slam visuals
        sound(base, "entity.generic.explode", 2, 0.5f);
        sound(base, "entity.warden.sonic_boom", 1, 0.5f);
        base.getWorld().spawnParticle(Particle.EXPLOSION, mid(target), 6, 1, 0.5, 1, 0);
        base.getWorld().spawnParticle(Particle.END_ROD, mid(target), 120, 0.3, 0.3, 0.3, 0.5);
        double drain = target.getHealth() * 0.75;
        Map<EquipmentSlot, Integer> wear = g.halfDurability(target);
        g.fx.pillar(base, 3, 105);
        g.fx.impact(base, 8);
        g.fx.sigil(base, 11, 180);
        stun(target, 100);
        healOnly.put(target.getUniqueId(), System.currentTimeMillis() + 5000);
        g.every(t -> {
            if (target.isDead() || !target.isValid()) return false;
            Location at = base.clone().add(0, Math.min(3, t * 0.1), 0);
            locked.put(target.getUniqueId(), at.clone().setDirection(target.getLocation().getDirection()));
            target.setFallDistance(0);
            if (t < 20) {
                flatRing(base.clone().add(0, 0.2, 0), 1 + t * 0.4, Color.fromRGB(40, 150, 255));
                if (t % 3 == 0) flatRing(base.clone().add(0, 0.25, 0), 1.4 + t * 0.4, Color.fromRGB(255, 205, 60));
            }
            if (t % 10 == 0) {
                g.fx.shockwave(base, 10);
                sound(base, "block.bell.resonate", 2, 0.5f);
                g.star(base.clone().add(0, 0.2, 0), new Vector(1, 0, 0), new Vector(0, 0, 1), 4);
                white(base.clone().add(0, 0.1, 0), 40, 2);
                if (t < 100) {
                    g.hurt(target, p, drain / 10);
                    wear.forEach((slot, total) -> g.wearBy(target, slot, Math.max(1, total / 10)));
                }
            }
            return t < 100;
        });
    }

    private void genesis(Player p) {
        if (!ready(p, "genesis")) return;
        start(p, "genesis", 300);
        lockout(p);
        busy.add(p.getUniqueId());
        Location[] from = {null};
        Vector[] aim = {null};
        Set<UUID> immune = new HashSet<>();
        FX.Beam[] ray = {null};
        sound(p.getLocation(), "block.conduit.activate", 2, 0.6f);
        g.every(t -> {
            if (!p.isOnline() || p.isDead()) { busy.remove(p.getUniqueId()); return false; }
            Vector look = p.getEyeLocation().getDirection();
            Vector a = look.clone().crossProduct(new Vector(0, 1, 0));
            if (a.lengthSquared() < 0.01) a = new Vector(1, 0, 0);
            a.normalize();
            Vector b = a.clone().crossProduct(look).normalize();
            if (t < 50) {
                int stage = t / 12;
                if (t % 2 == 0) g.fx.implode(p.getEyeLocation().add(look.clone().multiply(2)), 2 + stage);
                if (t % 12 == 0) sound(p.getLocation(), "block.respawn_anchor.charge", 2, 0.6f + stage * 0.2f);
                for (int i = 0; i <= Math.min(3, stage) && t % 3 == 0; i++)
                    ring(p.getEyeLocation().add(look.clone().multiply(2 + i * 2.0)), a, b, 0.6 + i * 0.7,
                            Color.fromRGB(40, 150, 255), 1.2f);
                if (t % 12 == 11) sound(p.getLocation(), "block.note_block.chime", 3, 0.6f + stage * 0.3f);
                return true;
            }
            if (t < 58) { // rings fall back and slow
                double back = 8 - 6 * Math.sin((t - 50) / 8.0 * Math.PI / 2);
                ring(p.getEyeLocation().add(look.clone().multiply(back)), a, b, 2.5, Color.WHITE, 1.4f);
                return true;
            }
            if (from[0] == null) {
                aim[0] = look.clone();
                from[0] = p.getEyeLocation().add(look.clone().multiply(2));
                sound(from[0], "entity.ender_dragon.growl", 3, 0.6f);
                sound(from[0], "entity.lightning_bolt.thunder", 3, 0.6f);
                sound(from[0], "item.trident.thunder", 3, 0.5f);
                ray[0] = g.fx.beam(from[0], look, 0.1, 4.5f, 62);
                p.setVelocity(look.clone().multiply(-0.9).setY(0.25));
                sound(from[0], "entity.warden.sonic_boom", 3, 0.5f);
            }
            int k = t - 58;
            // the beam swings after the crosshair, slowly enough to be dodged
            aim[0].add(look.clone().subtract(aim[0]).multiply(0.18)).normalize();
            from[0] = p.getEyeLocation().add(aim[0].clone().multiply(2));
            ray[0].from = from[0].clone();
            ray[0].dir = aim[0].clone();
            double length = k < 5 ? 2 * (k + 1) : Math.min(65, 10 * Math.pow(1.1, k - 5));
            ray[0].length = length;
            if (k % 8 == 0) sound(from[0], "entity.warden.sonic_boom", 3, 0.5f);
            Vector side = aim[0].clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 0.01) side = new Vector(1, 0, 0);
            side.normalize();
            Vector up = side.clone().crossProduct(aim[0]).normalize();
            ring(from[0], side, up, 3, Color.fromRGB(255, 205, 60), 2);
            for (double d = 0; d < length; d += 1) {
                Location c = from[0].clone().add(aim[0].clone().multiply(d));
                for (int x = -2; x <= 2; x++)
                    for (int y = -2; y <= 2; y++)
                        g.breakBlock(c.clone().add(side.clone().multiply(x)).add(up.clone().multiply(y)).getBlock(), false);
                if (k % 3 == 0 && (int) d % 8 == k % 8) ring(c, side, up, 3.2, Color.WHITE, 1.5f);
            }
            if (k % 10 == 9) {
                for (LivingEntity e : from[0].getNearbyLivingEntities(length + 3)) {
                    if (e == p || immune.contains(e.getUniqueId())) continue;
                    Vector rel = mid(e).toVector().subtract(from[0].toVector());
                    double along = rel.dot(aim[0]);
                    if (along < 0 || along > length || Math.abs(rel.dot(side)) > 2.8
                            || Math.abs(rel.dot(up)) > 2.8) continue;
                    if (g.popTotem(e)) { immune.add(e.getUniqueId()); continue; }
                    e.removePotionEffect(PotionEffectType.REGENERATION);
                    e.removePotionEffect(PotionEffectType.RESISTANCE);
                    g.atomizer = p;
                    g.strike(e, p, 4, DamageType.PLAYER_ATTACK);
                    g.atomizer = null;
                }
            }
            if (k < 60) return true;
            busy.remove(p.getUniqueId());
            return false;
        });
    }

    /** White shadow, blue rain, and a glitching outline in Super. */
    void aura(Player p, int t) {
        Location l = p.getLocation();
        if (t % 4 == 0) {
            white(l.clone().add(0, 0.05, 0), 8, 0.35);
            blue(l.clone().add(Math.random() * 2 - 1, 2.6 + Math.random(), Math.random() * 2 - 1), 1, 0);
        }
        if (superMode.contains(p.getUniqueId()) && t % 2 == 0) {
            Color[] c = {Color.fromRGB(40, 150, 255), Color.WHITE, Color.fromRGB(255, 205, 60)};
            for (int i = 0; i < 5; i++)
                dust(l.clone().add((Math.random() - 0.5) * 0.9, Math.random() * 2, (Math.random() - 0.5) * 0.9),
                        c[(int) (Math.random() * 3)], 0.6f, 3, 0.08);
        }
    }
}
