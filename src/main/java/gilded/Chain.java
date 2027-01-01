package gilded;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A chain drawn with item displays: one-block links plus a spearhead. */
final class Chain {
    private final List<ItemDisplay> links = new ArrayList<>();
    private ItemDisplay head;
    private final String link;
    private final float thick;

    Chain(String link, float thick) { this.link = link; this.thick = thick; }

    void draw(Location from, Location to) {
        Vector v = to.toVector().subtract(from.toVector());
        double len = v.length();
        if (len < 0.05) return;
        Vector dir = v.clone().normalize();
        int n = (int) Math.ceil(len);
        while (links.size() < n) links.add(spawn(from, link));
        while (links.size() > n) links.remove(links.size() - 1).remove();
        double seg = len / n;
        for (int i = 0; i < n; i++)
            place(links.get(i), from.clone().add(dir.clone().multiply(seg * (i + 0.5))), dir, (float) seg);
        if (head == null) head = spawn(to, "spear");
        place(head, to, dir, 1f);
    }

    private ItemDisplay spawn(Location at, String model) {
        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(m -> m.setItemModel(new NamespacedKey("gilded", model)));
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        return l.getWorld().spawn(l, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setTeleportDuration(1);
        });
    }

    private void place(ItemDisplay d, Location at, Vector dir, float length) {
        Location l = at.clone();
        l.setYaw(0);
        l.setPitch(0);
        d.teleport(l);
        Quaternionf rot = new Quaternionf().rotationTo(new Vector3f(0, 0, 1), dir.toVector3f());
        d.setTransformation(new Transformation(new Vector3f(), rot,
                new Vector3f(thick, thick, length), new Quaternionf()));
    }

    void remove() {
        links.forEach(ItemDisplay::remove);
        links.clear();
        if (head != null) head.remove();
        head = null;
    }
}
