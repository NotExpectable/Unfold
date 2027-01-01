package gilded;

import org.bukkit.*;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Solid, glowing effects made from textured display models. */
final class FX {
    private final GildedChains g;
    FX(GildedChains g) { this.g = g; }

    static final class Beam { double length; Location from; Vector dir; Beam(double length) { this.length = length; } }

    private ItemDisplay model(Location at, String name) {
        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(m -> m.setItemModel(new NamespacedKey("gilded", name)));
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return l.getWorld().spawn(l, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(4);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(2);
            shape(d, new Quaternionf(), 0.01f, 0.01f, 0.01f);
        });
    }

    private void shape(ItemDisplay d, Quaternionf turn, float x, float y, float z) {
        d.setInterpolationDelay(0);
        d.setTransformation(new Transformation(new Vector3f(), turn, new Vector3f(x, y, z), new Quaternionf()));
    }

    private void dust(Location l, Color c, float size) {
        l.getWorld().spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, new Particle.DustOptions(c, size), true);
    }

    /** A needle that snaps to full width, pulses, then collapses. White core, blue shells, gold strands. */
    Beam beam(Location from, Vector direction, double length, float width, int ticks) {
        Beam beam = new Beam(length);
        Vector dir = direction.clone().normalize();
        ItemDisplay[] layers = {model(from, "beam_core"), model(from, "beam_shell"), model(from, "beam_shell")};
        float[] scale = {0.4f, 0.75f, 1.1f};
        beam.from = from.clone();
        beam.dir = dir.clone();
        g.every(t -> {
            Vector side = beam.dir.clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 0.01) side = new Vector(1, 0, 0);
            Vector a = side.normalize(), b = beam.dir.clone().crossProduct(a).normalize();
            Quaternionf aim = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), beam.dir.toVector3f());
            if (t >= ticks) {
                for (ItemDisplay d : layers) d.remove();
                beam.from.getWorld().playSound(beam.from, "block.beacon.deactivate", 1.5f, 1.8f);
                return false;
            }
            double open = t < 3 ? 0.08 : t > ticks - 6 ? Math.max(0.05, (ticks - t) / 6.0) : 1 + Math.sin(t * 1.3) * 0.08;
            float len = (float) Math.max(0.1, beam.length);
            Location middle = beam.from.clone().add(beam.dir.clone().multiply(len / 2));
            middle.setYaw(0);
            middle.setPitch(0);
            for (int i = 0; i < layers.length; i++) {
                layers[i].teleport(middle);
                float w = (float) (width * scale[i] * open);
                Quaternionf roll = new Quaternionf(aim).rotateZ(t * (i == 1 ? 0.25f : -0.18f));
                shape(layers[i], roll, w, w, len);
            }
            double r = width * 0.75 * open;
            for (double d = 0; d < len; d += 0.8) {
                double angle = d * 0.7 - t * 0.6;
                for (int strand = 0; strand < 2; strand++) {
                    double s = angle + strand * Math.PI;
                    dust(beam.from.clone().add(beam.dir.clone().multiply(d)).add(a.clone().multiply(Math.cos(s) * r))
                            .add(b.clone().multiply(Math.sin(s) * r)), Color.fromRGB(255, 205, 60), 1.1f);
                }
            }
            // pressure rings: they burst off the beam and race along it
            if (t >= 2 && t < ticks - 6 && t % 4 == 2) {
                for (double d = 2 + (t % 8); d < len; d += 14)
                    airRing(beam.from.clone().add(beam.dir.clone().multiply(d)), beam.dir, width * 2.2f + 2.5f);
                if (t % 8 == 2) beam.from.getWorld().playSound(beam.from, "entity.wind_charge.wind_burst", 1.5f, 0.7f);
            }
            return true;
        });
        // one large shockwave where it breaks out
        airRing(from.clone().add(dir.clone().multiply(1.5)), dir, width * 4 + 4);
        return beam;
    }

    /** A ring facing along the beam that widens as it travels, with a puff of air. */
    private void airRing(Location at, Vector dir, float size) {
        ItemDisplay ring = model(at, "shockwave");
        Quaternionf face = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir.toVector3f());
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        Vector side = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (side.lengthSquared() < 0.01) side = new Vector(1, 0, 0);
        Vector a = side.normalize(), b = dir.clone().crossProduct(a).normalize();
        for (double angle = 0; angle < Math.PI * 2; angle += Math.PI / 10) {
            Vector out = a.clone().multiply(Math.cos(angle)).add(b.clone().multiply(Math.sin(angle)));
            l.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(out.clone().multiply(size * 0.2)),
                    0, out.getX(), out.getY(), out.getZ(), 0.3);
        }
        g.every(t -> {
            if (t >= 10) { ring.remove(); return false; }
            float s = (float) (size * Math.sin((t + 1) / 10.0 * Math.PI / 2));
            l.add(dir.clone().multiply(0.6));
            ring.teleport(l);
            shape(ring, face, s, 1, s);
            return true;
        });
    }

    /** A wind ring thrown forward fast that eases down to the base speed. */
    void pushRing(Location from, Vector direction, float size, double base, int ticks) {
        Vector dir = direction.clone().normalize();
        ItemDisplay ring = model(from, "windring");
        Quaternionf face = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir.toVector3f());
        Location l = from.clone();
        l.setYaw(0);
        l.setPitch(0);
        g.every(t -> {
            if (t >= ticks) { ring.remove(); return false; }
            l.add(dir.clone().multiply(base + 0.8 * Math.exp(-t / 5.0)));
            float s = size * (float) Math.min(1, (t + 1) / 4.0);
            if (t > ticks - 8) s *= (ticks - t) / 8f;
            shape(ring, new Quaternionf(face).rotateY(t * 0.25f), s, 1, s);
            ring.teleport(l);
            return true;
        });
    }

    /** A wind shockwave that spreads flat along the ground. */
    void windBurst(Location ground, float size) {
        ItemDisplay ring = model(ground.clone().add(0, 0.3, 0), "windring");
        g.every(t -> {
            if (t >= 14) { ring.remove(); return false; }
            float s = (float) (size * Math.sin((t + 1) / 14.0 * Math.PI / 2));
            shape(ring, new Quaternionf().rotateY(t * 0.3f), s, 1, s);
            return true;
        });
    }

    /** A bone-white crescent facing along the cut, tilted by roll. */
    void slash(Location at, Vector dir, float size, float roll) {
        ItemDisplay arc = model(at, "slash");
        Quaternionf face = new Quaternionf()
                .rotationTo(new Vector3f(0, 0, 1), dir.clone().normalize().toVector3f()).rotateZ(roll);
        g.every(t -> {
            if (t >= 7) { arc.remove(); return false; }
            float s = size * (0.55f + 0.45f * (float) Math.sin((t + 1) / 7.0 * Math.PI / 2));
            shape(arc, new Quaternionf(face).rotateX(1.2f), s, 1, s * (1 - t / 10f));
            return true;
        });
    }

    void pillar(Location foot, float width, int ticks) {
        beam(foot, new Vector(0, 1, 0), 45, width, ticks);
        foot.getWorld().playSound(foot, "entity.warden.sonic_boom", 1.5f, 1.5f);
        foot.getWorld().playSound(foot, "item.trident.thunder", 2, 0.8f);
        foot.getWorld().playSound(foot, "block.beacon.power_select", 2, 0.6f);
    }

    /** Two counter-rotating seals stamped on the ground. They linger, then shrink away. */
    void sigil(Location at, float size, int ticks) {
        Location l = at.clone().add(0, 0.06, 0);
        ItemDisplay outer = model(l, "sigil"), inner = model(l.clone().add(0, 0.03, 0), "sigil_core");
        l.getWorld().playSound(l, "block.amethyst_block.resonate", 2, 0.6f);
        l.getWorld().playSound(l, "block.respawn_anchor.set_spawn", 1, 1.6f);
        g.every(t -> {
            if (t >= ticks) { outer.remove(); inner.remove(); return false; }
            float grow = (float) Math.min(1, Math.min(t / 6.0, (ticks - t) / 15.0));
            shape(outer, new Quaternionf().rotateY(t * 0.04f), size * grow, 1, size * grow);
            shape(inner, new Quaternionf().rotateY(-t * 0.09f), size * 0.55f * grow, 1, size * 0.55f * grow);
            if (t % 3 == 0) {
                double a = Math.random() * Math.PI * 2, r = Math.random() * size / 2;
                l.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(Math.cos(a) * r, 0.1, Math.sin(a) * r),
                        0, 0, 1, 0, 0.08);
            }
            return true;
        });
    }

    void shockwave(Location at, float size) {
        ItemDisplay ring = model(at.clone().add(0, 0.25, 0), "shockwave");
        g.every(t -> {
            if (t >= 12) { ring.remove(); return false; }
            float s = (float) (size * Math.sin((t + 1) / 12.0 * Math.PI / 2));
            shape(ring, new Quaternionf().rotateY(t * 0.1f), s, 1, s);
            return true;
        });
    }

    /** Glowing fragments that burst out, fall and shrink. */
    void shards(Location at, int count) {
        for (int i = 0; i < count; i++) {
            ItemDisplay d = model(at, i % 2 == 0 ? "shard" : "beam_core");
            Vector v = new Vector(Math.random() - 0.5, Math.random() * 0.7 + 0.25, Math.random() - 0.5).multiply(0.7);
            Location l = at.clone();
            l.setYaw(0);
            l.setPitch(0);
            g.every(t -> {
                if (t >= 24) { d.remove(); return false; }
                l.add(v);
                v.setY(v.getY() - 0.06);
                d.teleport(l);
                float s = 0.3f * (1 - t / 24f);
                shape(d, new Quaternionf().rotateXYZ(t * 0.5f, t * 0.3f, 0), s, s, s);
                return true;
            });
        }
    }

    /** Energy sucked into a point. */
    void implode(Location center, double radius) {
        for (int i = 0; i < 14; i++) {
            Vector v = Vector.getRandom().subtract(new Vector(0.5, 0.5, 0.5)).normalize().multiply(radius);
            Location from = center.clone().add(v);
            // count 0 turns the offsets into a velocity: straight back to the center
            center.getWorld().spawnParticle(Particle.END_ROD, from, 0, -v.getX(), -v.getY(), -v.getZ(), 0.11);
            dust(from, Color.fromRGB(40, 150, 255), 1.3f);
        }
    }

    void impact(Location ground, float size) {
        sigil(ground, size, 100);
        shockwave(ground, size * 2);
        shards(ground.clone().add(0, 0.5, 0), 14);
        ground.getWorld().spawnParticle(Particle.EXPLOSION, ground.clone().add(0, 1, 0), 3, 0.5, 0.3, 0.5, 0);
        ground.getWorld().playSound(ground, "entity.generic.explode", 2, 0.6f);
        ground.getWorld().playSound(ground, "entity.lightning_bolt.impact", 2, 0.5f);
        ground.getWorld().playSound(ground, "block.anvil.land", 0.6f, 0.5f);
    }
}
