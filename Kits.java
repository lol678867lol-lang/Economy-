package de.donutmod.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.donutmod.core.AuctionHouse;
import de.donutmod.core.Stack;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * /bk und /buykit: Kits (Rüstung, Offhand, Inventar mit Verzauberungen) einspeichern und direkt im
 * Auktionshaus zusammenkaufen. Drei Kauf-Arten: Auffüllen, Rüstung + Auffüllen + Tools, Alles ersetzen.
 * Gespeichert pro Spieler und pro Welt. Die Standard-Kits stehen in defaults().
 */
public final class Kits {
    private Kits() {}

    static final int MAX_KITS = 14;
    static final int HEAD = 100, CHEST = 101, LEGS = 102, FEET = 103, OFF = 104;
    static final int DEPTH = 150;   // so viele guenstigste Angebote je Kit-Teil werden betrachtet
    static final String[] CATS = {"Rüstung", "Offhand", "Hotbar", "Inventar"};

    static final class KitItem {
        String id;
        int count = 1;
        Map<String, Integer> ench = new LinkedHashMap<>();
    }

    static final class Kit {
        String name;
        Map<Integer, KitItem> items = new TreeMap<>();
    }

    static Map<String, List<Kit>> KITS = new HashMap<>();
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static Path file() { return DonutMod.worldDir().resolve("donutmod-kits.json"); }

    static void load() {
        KITS = new HashMap<>();
        try {
            if (!Files.exists(file())) return;
            Map<String, List<Kit>> m = GSON.fromJson(Files.readString(file()), new TypeToken<Map<String, List<Kit>>>() {}.getType());
            if (m != null) KITS = m;
        } catch (Exception e) { System.err.println("[DonutMod] Kits laden fehlgeschlagen: " + e); }
    }

    static void save() {
        try { DonutMod.writeSafe(file(), GSON.toJson(KITS)); }
        catch (Exception e) { System.err.println("[DonutMod] Kits speichern fehlgeschlagen: " + e); }
    }

    static List<Kit> kitsOf(DonutMod m, ServerPlayer p) {
        return KITS.computeIfAbsent(p.getUUID().toString(), k -> defaults(m));
    }

    // ---------- Standard-Kits ----------
    static Map<String, Integer> en(Object... kv) {
        Map<String, Integer> r = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) r.put("minecraft:" + kv[i], (Integer) kv[i + 1]);
        return r;
    }

    static void put(Kit k, int slot, String id, int count, Map<String, Integer> ench) {
        KitItem x = new KitItem();
        x.id = id.contains(":") ? id : "minecraft:" + id;
        x.count = count;
        x.ench = new LinkedHashMap<>(ench);
        k.items.put(slot, x);
    }

    /** Crystal-PvP-Kit: Material "diamond" oder "netherite". */
    static Kit crystal(String name, String mat) {
        Kit k = new Kit();
        k.name = name;
        Map<String, Integer> blast = en("blast_protection", 4, "unbreaking", 3, "mending", 1);
        Map<String, Integer> prot = en("protection", 4, "unbreaking", 3, "mending", 1);
        put(k, HEAD, mat + "_helmet", 1, blast);
        put(k, CHEST, mat + "_chestplate", 1, blast);
        put(k, LEGS, mat + "_leggings", 1, prot);
        put(k, FEET, mat + "_boots", 1, prot);
        put(k, 0, mat + "_sword", 1, en("knockback", 1, "sharpness", 5, "mending", 1, "unbreaking", 3));
        put(k, 1, "end_crystal", 64, Map.of());
        put(k, 2, "obsidian", 64, Map.of());
        put(k, 3, "totem_of_undying", 1, Map.of());
        put(k, 4, "respawn_anchor", 64, Map.of());
        put(k, 5, "glowstone", 64, Map.of());
        put(k, 6, "shield", 1, en("unbreaking", 3, "mending", 1));
        put(k, 7, "ender_pearl", 16, Map.of());
        put(k, 8, "golden_apple", 64, Map.of());
        for (int s = 9; s <= 29; s++) put(k, s, "totem_of_undying", 1, Map.of());      // 21 Totems
        put(k, 30, "experience_bottle", 64, Map.of());
        put(k, 31, "ender_pearl", 16, Map.of());
        put(k, 32, "ender_pearl", 16, Map.of());
        put(k, 33, "ender_pearl", 16, Map.of());
        put(k, 34, mat + "_pickaxe", 1, en("efficiency", 5, "unbreaking", 3, "mending", 1, "silk_touch", 1));
        put(k, 35, mat + "_axe", 1, en("efficiency", 5, "sharpness", 5, "mending", 1, "unbreaking", 3));
        return k;
    }

    /** Elytra + Mace (Netherite). */
    static Kit elytraMace() {
        Kit k = new Kit();
        k.name = "Elytra + Mace";
        Map<String, Integer> prot = en("protection", 4, "unbreaking", 3, "mending", 1);
        put(k, HEAD, "netherite_helmet", 1, prot);
        put(k, CHEST, "elytra", 1, en("unbreaking", 3, "mending", 1));
        put(k, LEGS, "netherite_leggings", 1, prot);
        put(k, FEET, "netherite_boots", 1, en("protection", 4, "feather_falling", 4, "unbreaking", 3, "mending", 1));
        put(k, OFF, "totem_of_undying", 1, Map.of());
        put(k, 0, "mace", 1, en("density", 5, "wind_burst", 3, "unbreaking", 3, "mending", 1));
        put(k, 1, "firework_rocket", 64, Map.of());
        put(k, 2, "totem_of_undying", 1, Map.of());
        put(k, 3, "golden_apple", 64, Map.of());
        put(k, 4, "ender_pearl", 16, Map.of());
        put(k, 5, "wind_charge", 64, Map.of());
        put(k, 6, "water_bucket", 1, Map.of());
        put(k, 7, "shield", 1, en("unbreaking", 3, "mending", 1));
        put(k, 8, "experience_bottle", 64, Map.of());
        for (int s = 9; s <= 13; s++) put(k, s, "totem_of_undying", 1, Map.of());
        put(k, 14, "firework_rocket", 64, Map.of());
        put(k, 15, "firework_rocket", 64, Map.of());
        put(k, 16, "golden_apple", 64, Map.of());
        put(k, 17, "netherite_pickaxe", 1, en("efficiency", 5, "unbreaking", 3, "mending", 1));
        return k;
    }

    /** Speer + Mace (Netherite). */
    static Kit spearMace() {
        Kit k = new Kit();
        k.name = "Speer + Mace";
        Map<String, Integer> prot = en("protection", 4, "unbreaking", 3, "mending", 1);
        put(k, HEAD, "netherite_helmet", 1, prot);
        put(k, CHEST, "netherite_chestplate", 1, prot);
        put(k, LEGS, "netherite_leggings", 1, prot);
        put(k, FEET, "netherite_boots", 1, prot);
        put(k, OFF, "totem_of_undying", 1, Map.of());
        put(k, 0, "netherite_spear", 1, en("lunge", 3, "sharpness", 5, "unbreaking", 3, "mending", 1));
        put(k, 1, "mace", 1, en("density", 5, "wind_burst", 3, "unbreaking", 3, "mending", 1));
        put(k, 2, "shield", 1, en("unbreaking", 3, "mending", 1));
        put(k, 3, "totem_of_undying", 1, Map.of());
        put(k, 4, "golden_apple", 64, Map.of());
        put(k, 5, "ender_pearl", 16, Map.of());
        put(k, 6, "wind_charge", 64, Map.of());
        put(k, 7, "water_bucket", 1, Map.of());
        put(k, 8, "experience_bottle", 64, Map.of());
        for (int s = 9; s <= 13; s++) put(k, s, "totem_of_undying", 1, Map.of());
        return k;
    }

    /** Entfernt Items/Verzauberungen, die es in dieser Version nicht gibt. */
    static void sanitize(DonutMod m, Kit k) {
        Set<String> names = new HashSet<>();
        for (var h : m.enchList) names.add(h.getRegisteredName());
        k.items.values().removeIf(x -> !DonutMod.ITEM_BY_ID.containsKey(x.id) && !Custom.BASE.containsKey(x.id));
        for (KitItem x : k.items.values()) x.ench.keySet().removeIf(n -> !names.contains(n));
    }

    static List<Kit> defaults(DonutMod m) {
        List<Kit> l = new ArrayList<>();
        l.add(crystal("Crystal (Diamant)", "diamond"));
        l.add(crystal("Crystal (Netherit)", "netherite"));
        l.add(elytraMace());
        l.add(spearMace());
        for (Kit k : l) sanitize(m, k);
        return l;
    }

    // ---------- Kit-Teile im Spieler ----------
    static boolean isArmor(int code) { return code >= HEAD && code <= FEET; }

    static int cat(int code) { return isArmor(code) ? 0 : code == OFF ? 1 : code < 9 ? 2 : 3; }

    static String slotName(int code) {
        return switch (code) {
            case HEAD -> "Helm";
            case CHEST -> "Brustplatte";
            case LEGS -> "Hose";
            case FEET -> "Schuhe";
            case OFF -> "Offhand";
            default -> code < 9 ? "Hotbar " + (code + 1) : "Inventar " + (code - 8);
        };
    }

    static ItemStack cur(ServerPlayer p, int code) {
        return switch (code) {
            case HEAD -> p.getItemBySlot(EquipmentSlot.HEAD);
            case CHEST -> p.getItemBySlot(EquipmentSlot.CHEST);
            case LEGS -> p.getItemBySlot(EquipmentSlot.LEGS);
            case FEET -> p.getItemBySlot(EquipmentSlot.FEET);
            case OFF -> p.getItemBySlot(EquipmentSlot.OFFHAND);
            default -> p.getInventory().getItem(code);
        };
    }

    static void set(ServerPlayer p, int code, ItemStack st) {
        switch (code) {
            case HEAD -> p.setItemSlot(EquipmentSlot.HEAD, st);
            case CHEST -> p.setItemSlot(EquipmentSlot.CHEST, st);
            case LEGS -> p.setItemSlot(EquipmentSlot.LEGS, st);
            case FEET -> p.setItemSlot(EquipmentSlot.FEET, st);
            case OFF -> p.setItemSlot(EquipmentSlot.OFFHAND, st);
            default -> p.getInventory().setItem(code, st);
        }
    }

    static List<Integer> allCodes() {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < 36; i++) l.add(i);
        l.add(HEAD); l.add(CHEST); l.add(LEGS); l.add(FEET); l.add(OFF);
        return l;
    }

    /** Weniger als 20 % Haltbarkeit uebrig? */
    static boolean damaged(ItemStack st) {
        return st.isDamageableItem() && st.getMaxDamage() > 0 && (st.getMaxDamage() - st.getDamageValue()) * 5 < st.getMaxDamage();
    }

    static String keyOf(String id, Map<String, Integer> ench) {
        StringBuilder sb = new StringBuilder(id);
        new TreeMap<>(ench).forEach((k, v) -> sb.append('|').append(k).append('=').append(v));
        return sb.toString();
    }

    static String keyOf(KitItem x) { return keyOf(x.id, x.ench); }

    static String niceName(String key) {
        String id = key.contains("|") ? key.substring(0, key.indexOf('|')) : key;
        return Custom.pretty(id.substring(id.indexOf(':') + 1));
    }

    static String describe(Map<String, Integer> ench) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, Integer> e : ench.entrySet()) l.add(Custom.pretty(e.getKey()) + " " + e.getValue());
        return String.join(", ", l);
    }

    // ---------- AH-Index: billigste passende Angebote je Kit-Teil ----------
    static final class Cand {
        final AuctionHouse.Listing l; final double unit;
        Cand(AuctionHouse.Listing l, double unit) { this.l = l; this.unit = unit; }
    }

    static final class Idx {
        final Map<String, List<String>> keysById = new HashMap<>();
        final Map<String, Map<String, Integer>> enchOf = new HashMap<>();
        final Map<String, PriorityQueue<Cand>> heaps = new HashMap<>();
        final Map<String, List<Cand>> sorted = new HashMap<>();
    }

    static Idx index(DonutMod m, UUID buyer, Iterable<KitItem> items) {
        Idx ix = new Idx();
        for (KitItem x : items) {
            String k = keyOf(x);
            if (ix.enchOf.putIfAbsent(k, x.ench) == null) {
                ix.keysById.computeIfAbsent(x.id, z -> new ArrayList<>()).add(k);
                ix.heaps.put(k, new PriorityQueue<>((a, b) -> Double.compare(b.unit, a.unit)));
            }
        }
        for (AuctionHouse.Listing l : m.ah.all()) {
            List<String> ks = ix.keysById.get(l.stack.id());
            if (ks == null || l.removed || buyer.equals(l.seller)) continue;
            double unit = (double) l.price / Math.max(1, l.stack.count());
            for (String k : ks)
                if (Gui.satisfies(l.stack, ix.enchOf.get(k))) {
                    PriorityQueue<Cand> h = ix.heaps.get(k);
                    h.add(new Cand(l, unit));
                    if (h.size() > DEPTH) h.poll();
                }
        }
        for (Map.Entry<String, PriorityQueue<Cand>> e : ix.heaps.entrySet()) {
            List<Cand> l = new ArrayList<>(e.getValue());
            l.sort(Comparator.comparingDouble(c -> c.unit));
            ix.sorted.put(e.getKey(), l);
        }
        return ix;
    }

    // ---------- Kauf-Plan ----------
    static final class Place {
        final int slot, count, cat; final String key;   // slot -1 = irgendein freier Inventarplatz
        Place(int slot, String key, int count, int cat) { this.slot = slot; this.key = key; this.count = count; this.cat = cat; }
    }

    static final class Plan {
        final List<Place> places = new ArrayList<>();
        final List<Integer> drops = new ArrayList<>();          // Slots, deren altes Item weggeworfen wird
        boolean dropAll, noRoom;
        final Map<String, List<AuctionHouse.Listing>> picks = new LinkedHashMap<>();
        final long[] catCost = new long[4];
        long total;
        final Map<String, Integer> missing = new LinkedHashMap<>();
    }

    /** mode 1 = Auffuellen, 2 = Ruestung + Auffuellen + Tools, 3 = Alles ersetzen. */
    static Plan makePlan(DonutMod m, ServerPlayer p, Kit kit, int mode, Idx ix) {
        Plan pl = new Plan();
        if (mode == 3) {
            pl.dropAll = true;
            for (Map.Entry<Integer, KitItem> e : new TreeMap<>(kit.items).entrySet())
                pl.places.add(new Place(e.getKey(), keyOf(e.getValue()), e.getValue().count, cat(e.getKey())));
        } else {
            refill(m, p, kit, mode == 2, pl);
        }
        allocate(pl, ix);
        return pl;
    }

    static String matchKey(Stack s, Map<String, KitItem> sample, Map<String, Integer> need) {
        String best = null;
        int bestN = -1;
        for (Map.Entry<String, KitItem> e : sample.entrySet()) {
            KitItem x = e.getValue();
            if (!need.containsKey(e.getKey()) || !x.id.equals(s.id()) || !Gui.satisfies(s, x.ench)) continue;
            if (x.ench.size() > bestN) { best = e.getKey(); bestN = x.ench.size(); }
        }
        return best;
    }

    static void refill(DonutMod m, ServerPlayer p, Kit kit, boolean armorFirst, Plan pl) {
        TreeMap<Integer, KitItem> ents = new TreeMap<>(kit.items);
        Map<String, KitItem> sample = new LinkedHashMap<>();
        Map<String, Integer> need = new HashMap<>(), have = new HashMap<>();
        Set<String> nonArmorKeys = new HashSet<>();
        for (Map.Entry<Integer, KitItem> e : ents.entrySet()) {
            int code = e.getKey();
            KitItem x = e.getValue();
            String k = keyOf(x);
            sample.putIfAbsent(k, x);
            if (!isArmor(code)) nonArmorKeys.add(k);
            if (armorFirst && isArmor(code)) continue;      // wird komplett ersetzt
            need.merge(k, x.count, Integer::sum);
        }

        // Bestand zaehlen; bei Modus 2 gelten Teile unter 20 % als nicht vorhanden und werden ersetzt
        Set<Integer> cleared = new LinkedHashSet<>();
        List<Integer> scan = new ArrayList<>();
        for (int i = 0; i < 36; i++) scan.add(i);
        scan.add(OFF);
        if (!armorFirst) { scan.add(HEAD); scan.add(CHEST); scan.add(LEGS); scan.add(FEET); }
        for (int code : scan) {
            ItemStack st = cur(p, code);
            if (st.isEmpty()) continue;
            String k = matchKey(DonutMod.toStack(st), sample, need);
            if (k == null) continue;
            if (armorFirst && damaged(st)) { cleared.add(code); continue; }
            have.merge(k, st.getCount(), Integer::sum);
        }
        pl.drops.addAll(cleared);

        // Ruestung ersetzen (Modus 2)
        if (armorFirst)
            for (Map.Entry<Integer, KitItem> e : ents.entrySet())
                if (isArmor(e.getKey())) {
                    pl.places.add(new Place(e.getKey(), keyOf(e.getValue()), 1, 0));
                    if (!cur(p, e.getKey()).isEmpty()) pl.drops.add(e.getKey());
                }

        Map<String, Integer> remaining = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : need.entrySet()) remaining.put(e.getKey(), Math.max(0, e.getValue() - have.getOrDefault(e.getKey(), 0)));

        // Durchgang 1: leere Slots fuellen, vorhandene Stacks auffuellen
        Set<Integer> reserved = new HashSet<>();
        for (Map.Entry<Integer, KitItem> e : ents.entrySet()) {
            int code = e.getKey();
            if (armorFirst && isArmor(code)) continue;
            KitItem x = e.getValue();
            String k = keyOf(x);
            int rem = remaining.getOrDefault(k, 0);
            if (rem <= 0) continue;
            ItemStack c = cur(p, code);
            if (c.isEmpty() || cleared.contains(code)) {
                int n = Math.min(rem, x.count);
                pl.places.add(new Place(code, k, n, cat(code)));
                remaining.put(k, rem - n);
                reserved.add(code);
            } else {
                Stack cs = DonutMod.toStack(c);
                if (cs.id().equals(x.id) && Gui.satisfies(cs, x.ench) && c.getMaxStackSize() > 1 && c.getCount() < x.count) {
                    int n = Math.min(rem, Math.min(x.count, c.getMaxStackSize()) - c.getCount());
                    if (n > 0) {
                        pl.places.add(new Place(code, k, n, cat(code)));
                        remaining.put(k, rem - n);
                    }
                }
            }
        }

        // Durchgang 2: was uebrig ist, kommt in freie Inventarplaetze
        int free = 0;
        for (int s = 0; s < 36; s++) if ((cur(p, s).isEmpty() || cleared.contains(s)) && !reserved.contains(s)) free++;
        for (Map.Entry<String, Integer> e : remaining.entrySet()) {
            String k = e.getKey();
            int rem = e.getValue();
            if (rem <= 0 || !nonArmorKeys.contains(k)) continue;
            KitItem x = sample.get(k);
            int mx = Math.max(1, m.buildStack(x.id, Map.of(), 1).getMaxStackSize());
            int c = 3;
            for (Map.Entry<Integer, KitItem> en : ents.entrySet()) if (keyOf(en.getValue()).equals(k)) { c = cat(en.getKey()); break; }
            while (rem > 0 && free > 0) {
                int n = Math.min(rem, mx);
                pl.places.add(new Place(-1, k, n, c));
                rem -= n;
                free--;
            }
            if (rem > 0) pl.noRoom = true;
        }
    }

    /** Aus den billigsten Angeboten ganze Angebote waehlen und die Kosten den Kategorien zuordnen. */
    static void allocate(Plan pl, Idx ix) {
        Map<String, List<Place>> byKey = new LinkedHashMap<>();
        for (Place pc : pl.places) byKey.computeIfAbsent(pc.key, z -> new ArrayList<>()).add(pc);
        Set<AuctionHouse.Listing> used = new HashSet<>();
        for (Map.Entry<String, List<Place>> e : byKey.entrySet()) {
            String k = e.getKey();
            List<Place> ps = e.getValue();
            int want = 0;
            for (Place pc : ps) want += pc.count;
            List<AuctionHouse.Listing> chosen = new ArrayList<>();
            int got = 0;
            for (Cand c : ix.sorted.getOrDefault(k, List.of())) {
                if (got >= want) break;
                if (used.contains(c.l)) continue;
                used.add(c.l);
                chosen.add(c.l);
                got += c.l.stack.count();
            }
            pl.picks.put(k, chosen);
            if (got < want) pl.missing.put(k, want - got);
            int pi = 0, rem = ps.get(0).count;
            for (AuctionHouse.Listing l : chosen) {
                pl.catCost[ps.get(Math.min(pi, ps.size() - 1)).cat] += l.price;
                pl.total += l.price;
                int avail = l.stack.count();
                while (avail > 0 && pi < ps.size()) {
                    int use = Math.min(avail, rem);
                    avail -= use;
                    rem -= use;
                    if (rem == 0) { pi++; if (pi < ps.size()) rem = ps.get(pi).count; }
                }
            }
        }
    }

    // ---------- Kaufen ----------
    static ItemStack take(ArrayDeque<ItemStack> dq, int n) {
        if (dq == null) return ItemStack.EMPTY;
        ItemStack out = ItemStack.EMPTY;
        while (n > 0 && !dq.isEmpty()) {
            ItemStack h = dq.peekFirst();
            if (!out.isEmpty() && !ItemStack.isSameItemSameComponents(out, h)) break;
            int k = Math.min(n, h.getCount());
            ItemStack part = h.split(k);
            if (h.isEmpty()) dq.pollFirst();
            if (out.isEmpty()) out = part; else out.grow(part.getCount());
            n -= k;
        }
        return out;
    }

    static void place(ServerPlayer p, int code, ItemStack st) {
        if (code == -1) { p.getInventory().placeItemBackInInventory(st); return; }
        ItemStack c = cur(p, code);
        if (c.isEmpty()) { set(p, code, st); return; }
        if (ItemStack.isSameItemSameComponents(c, st) && c.getCount() + st.getCount() <= c.getMaxStackSize()) { c.grow(st.getCount()); return; }
        p.getInventory().placeItemBackInInventory(st);
    }

    static void execute(DonutMod m, ServerPlayer p, Kit kit, int mode) {
        Idx ix = index(m, p.getUUID(), kit.items.values());
        Plan plan = makePlan(m, p, kit, mode, ix);
        if (plan.places.isEmpty()) { Gui.say(p, "§7Nichts zu kaufen - du hast schon alles vom Kit."); return; }
        if (mode == 3 && !plan.missing.isEmpty()) {
            Gui.say(p, "§c'Alles ersetzen' geht nur, wenn das ganze Kit im AH verfügbar ist. Es fehlt: " + missingText(plan));
            return;
        }
        boolean any = false;
        for (List<AuctionHouse.Listing> l : plan.picks.values()) if (!l.isEmpty()) any = true;
        if (!any) { Gui.say(p, "§cNichts davon ist im AH verfügbar."); return; }
        if (m.eco.get(p.getUUID()) < plan.total) { Gui.say(p, "§cNicht genug Geld. Du brauchst $" + DonutMod.fmt(plan.total) + "."); return; }

        Map<String, ArrayDeque<ItemStack>> pool = new HashMap<>();
        long paid = 0;
        for (Map.Entry<String, List<AuctionHouse.Listing>> e : plan.picks.entrySet())
            for (AuctionHouse.Listing l : e.getValue()) {
                if (!m.ah.buy(p.getUUID(), l)) continue;
                paid += l.price;
                m.market.ahRemoved(l);
                m.prices.trade(l.stack.id(), l.stack.count());
                m.market.onBought(l.stack.id(), 1.0);
                ItemStack it = m.ahItems.remove(l.id);
                if (it == null) it = m.buildStack(l.stack.id(), l.stack.enchants(), l.stack.count());
                if (!it.isEmpty()) pool.computeIfAbsent(e.getKey(), z -> new ArrayDeque<>()).add(it);
            }

        // Alte Teile vor dich werfen
        List<Integer> toDrop = plan.dropAll ? allCodes() : plan.drops;
        for (int code : toDrop) {
            ItemStack c = cur(p, code);
            if (c.isEmpty()) continue;
            p.drop(c.copy(), false);
            set(p, code, ItemStack.EMPTY);
        }
        for (Place pc : plan.places) {
            ItemStack st = take(pool.get(pc.key), pc.count);
            if (!st.isEmpty()) place(p, pc.slot, st);
        }
        for (ArrayDeque<ItemStack> dq : pool.values())
            for (ItemStack st : dq) if (!st.isEmpty()) p.getInventory().placeItemBackInInventory(st);

        DonutMod.ping(p, SoundEvents.VILLAGER_YES, 1.0f);
        String extra = "";
        if (!plan.missing.isEmpty()) extra += " §7| Fehlt im AH: " + missingText(plan);
        if (plan.noRoom) extra += " §7| §cInventar war zu voll für alles";
        Gui.say(p, "§aKit '" + kit.name + "' gekauft für $" + DonutMod.fmt(paid) + extra);
    }

    static String missingText(Plan pl) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, Integer> e : pl.missing.entrySet()) l.add(e.getValue() + "x " + niceName(e.getKey()));
        return String.join(", ", l);
    }

    // ---------- Menues ----------
    static List<String> priceLore(Plan pl) {
        List<String> l = new ArrayList<>();
        l.add("§7Preis: §a$" + DonutMod.fmt(pl.total));
        for (int i = 0; i < 4; i++) l.add("§8" + CATS[i] + ": §f$" + DonutMod.fmt(pl.catCost[i]));
        if (!pl.missing.isEmpty()) {
            l.add("§c⚠ Nicht (ganz) im AH:");
            int n = 0;
            for (Map.Entry<String, Integer> e : pl.missing.entrySet()) {
                if (n++ >= 4) { l.add("§c- ..."); break; }
                l.add("§c- " + e.getValue() + "x " + niceName(e.getKey()));
            }
        }
        if (pl.noRoom) l.add("§c⚠ Dein Inventar ist zu voll");
        return l;
    }

    static ItemStack iconOf(DonutMod m, Kit k) {
        KitItem x = k.items.get(HEAD);
        if (x == null && !k.items.isEmpty()) x = k.items.values().iterator().next();
        ItemStack st = x == null ? ItemStack.EMPTY : m.buildStack(x.id, x.ench, 1);
        if (st.isEmpty()) st = new ItemStack(Items.CHEST);
        st.set(DataComponents.CUSTOM_NAME, Gui.t("§6" + k.name));
        return st;
    }

    static void openMain(DonutMod m, ServerPlayer p) {
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            List<Kit> kits = kitsOf(m, p);
            List<KitItem> all = new ArrayList<>();
            for (Kit k : kits) all.addAll(k.items.values());
            Idx ix = index(m, p.getUUID(), all);
            int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
            for (int i = 0; i < kits.size() && i < slots.length; i++) {
                Kit k = kits.get(i);
                int idx = i;
                Plan full = makePlan(m, p, k, 3, ix);
                List<String> lore = new ArrayList<>();
                lore.add("§7Teile: §f" + k.items.size());
                lore.add("");
                lore.add("§6Komplett kaufen:");
                lore.addAll(priceLore(full));
                lore.add("");
                lore.add("§aKlick: Kit öffnen");
                x.put(slots[i], Gui.withLore(iconOf(m, k), lore.toArray(new String[0])), () -> openKit(m, p, idx));
            }
            x.put(45, Gui.named(Items.PAPER, "§aLeeres Kit anlegen", "§7Neues Kit ohne Items. Danach stellst du", "§7alles im Editor per Klick ein -", "§7die Items musst du nicht besitzen.",
                    "", "§eKlick, dann Namen in den Chat tippen"), () -> askNew(m, p));
            x.put(47, Gui.named(Items.WRITABLE_BOOK, "§aNeues Kit speichern", "§7Speichert dein aktuelles Inventar samt", "§7Rüstung und Offhand als Kit.",
                    "", "§eKlick, dann Namen in den Chat tippen"), () -> askSave(m, p));
            x.put(49, Gui.named(Items.GOLD_INGOT, "§6Dein Geld: §a$" + DonutMod.fmt(m.eco.get(p.getUUID())),
                    "§7Gekauft wird direkt aus dem Auktionshaus", "§7(die billigsten passenden Angebote)."), null);
            x.put(51, Gui.named(Items.BARRIER, "§cStandard-Kits wiederherstellen", "§7Ersetzt ALLE deine Kits durch die", "§7vier Standard-Kits.", "", "§eKlick, dann 'ja' im Chat"), () -> askResetKits(m, p));
        };
        pn.open(p, "Buyout-Kits");
    }

    static void openKit(DonutMod m, ServerPlayer p, int idx) {
        List<Kit> kits0 = kitsOf(m, p);
        if (idx < 0 || idx >= kits0.size()) { openMain(m, p); return; }
        String title = "Kit: " + kits0.get(idx).name;
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            List<Kit> kits = kitsOf(m, p);
            if (idx >= kits.size()) return;
            Kit k = kits.get(idx);
            Idx ix = index(m, p.getUUID(), k.items.values());
            int[] modes = {1, 2, 3};
            int[] slots = {11, 13, 15};
            Item[] icons = {Items.HOPPER, Items.NETHERITE_CHESTPLATE, Items.TNT};
            String[] names = {"§aAuffüllen", "§bRüstung + Auffüllen + Tools", "§cAlles ersetzen"};
            String[][] desc = {
                    {"§7Füllt alles auf, was du vom Kit hast,", "§7und belegt leere Slots mit den Kit-Items.", "§7Deine anderen Items bleiben."},
                    {"§7Ersetzt zuerst die Rüstung, füllt alles auf", "§7und tauscht Tools unter 20 % Haltbarkeit aus.", "§7Ersetzte Teile werden vor dich geworfen."},
                    {"§7Wirft dein ganzes Inventar vor dich", "§7und rüstet dich komplett mit dem Kit aus.", "§cNur möglich, wenn alles im AH ist."}};
            for (int i = 0; i < 3; i++) {
                int mode = modes[i];
                Plan pl = makePlan(m, p, k, mode, ix);
                List<String> lore = new ArrayList<>(List.of(desc[i]));
                lore.add("");
                lore.addAll(priceLore(pl));
                lore.add("");
                lore.add("§aKlick: kaufen");
                x.put(slots[i], Gui.named(icons[i], names[i], lore.toArray(new String[0])), () -> execute(m, p, k, mode));
            }
            x.put(27, Gui.named(Items.ARROW, "§eZurück"), () -> openMain(m, p));
            x.put(31, Gui.named(Items.ANVIL, "§eKit bearbeiten", "§7Items, Anzahl und Verzauberungen ändern"), () -> openEditor(m, p, idx));
            x.put(35, Gui.named(Items.BARRIER, "§cKit löschen", "§7Klick, dann 'ja' im Chat"), () -> askDelete(m, p, idx));
        };
        pn.open(p, title);
    }

    // ---------- Speichern / Bearbeiten ----------
    static int saveFromInventory(DonutMod m, ServerPlayer p, String name) {
        name = name.trim();
        if (name.isEmpty()) { Gui.say(p, "§cGib dem Kit einen Namen."); return 0; }
        if (name.length() > 30) name = name.substring(0, 30);
        List<Kit> kits = kitsOf(m, p);
        Kit target = null;
        for (Kit k : kits) if (k.name.equalsIgnoreCase(name)) target = k;
        boolean fresh = target == null;
        if (fresh) {
            if (kits.size() >= MAX_KITS) { Gui.say(p, "§cMaximal " + MAX_KITS + " Kits. Lösche erst eins."); return 0; }
            target = new Kit();
            target.name = name;
        }
        Map<Integer, KitItem> items = new TreeMap<>();
        for (int code : allCodes()) {
            ItemStack st = cur(p, code);
            if (st.isEmpty()) continue;
            Stack s = DonutMod.toStack(st);
            KitItem x = new KitItem();
            x.id = s.id();
            x.count = st.getCount();
            x.ench.putAll(s.enchants());
            items.put(code, x);
        }
        if (items.isEmpty()) { Gui.say(p, "§cDein Inventar ist leer."); return 0; }
        target.items = items;
        if (fresh) kits.add(target);
        save();
        Gui.say(p, "§aKit '" + target.name + "' gespeichert (" + items.size() + " Teile).");
        return 1;
    }

    static void askSave(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§eTippe den Namen für das neue Kit (dein Inventar samt Rüstung wird gespeichert). 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) saveFromInventory(m, p, q);
            openMain(m, p);
        });
    }

    /** Leeres Kit anlegen und direkt im Editor oeffnen. Gibt den Index zurueck oder -1. */
    static int newKit(DonutMod m, ServerPlayer p, String name) {
        name = name.trim();
        if (name.isEmpty()) { Gui.say(p, "§cGib dem Kit einen Namen."); return -1; }
        if (name.length() > 30) name = name.substring(0, 30);
        List<Kit> kits = kitsOf(m, p);
        for (Kit k : kits) if (k.name.equalsIgnoreCase(name)) { Gui.say(p, "§cDas Kit '" + k.name + "' gibt es schon."); return -1; }
        if (kits.size() >= MAX_KITS) { Gui.say(p, "§cMaximal " + MAX_KITS + " Kits. Lösche erst eins."); return -1; }
        Kit k = new Kit();
        k.name = name;
        kits.add(k);
        save();
        Gui.say(p, "§aLeeres Kit '" + name + "' angelegt. Stelle jetzt die Items im Editor ein.");
        return kits.size() - 1;
    }

    static void askNew(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§eTippe den Namen für das neue, leere Kit. 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            int idx = q.equalsIgnoreCase("abbrechen") ? -1 : newKit(m, p, q);
            if (idx >= 0) openEditor(m, p, idx); else openMain(m, p);
        });
    }

    static void askResetKits(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§cWirklich ALLE deine Kits durch die Standard-Kits ersetzen? Tippe 'ja' (alles andere bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (q.equalsIgnoreCase("ja")) { KITS.put(p.getUUID().toString(), defaults(m)); save(); Gui.say(p, "§aStandard-Kits wiederhergestellt."); }
            openMain(m, p);
        });
    }

    static void askDelete(DonutMod m, ServerPlayer p, int idx) {
        p.closeContainer();
        Gui.say(p, "§cKit wirklich löschen? Tippe 'ja' (alles andere bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            List<Kit> kits = kitsOf(m, p);
            if (q.equalsIgnoreCase("ja") && idx < kits.size()) { kits.remove(idx); save(); Gui.say(p, "§aKit gelöscht."); openMain(m, p); }
            else openKit(m, p, idx);
        });
    }

    /** Editor-Platz -> Kit-Slot (Reihe 1: Ruestung/Offhand, Reihe 2-4: Inventar, Reihe 5: Hotbar). */
    static int codeOfEditor(int e) {
        if (e >= 0 && e <= 3) return HEAD + e;
        if (e == 4) return OFF;
        if (e >= 9 && e <= 35) return e;
        if (e >= 36 && e <= 44) return e - 36;
        return -1;
    }

    static void openEditor(DonutMod m, ServerPlayer p, int idx) {
        List<Kit> kits0 = kitsOf(m, p);
        if (idx < 0 || idx >= kits0.size()) { openMain(m, p); return; }
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            List<Kit> kits = kitsOf(m, p);
            if (idx >= kits.size()) return;
            Kit k = kits.get(idx);
            for (int e = 0; e < 45; e++) {
                int code = codeOfEditor(e);
                if (code < 0) continue;
                KitItem it = k.items.get(code);
                if (it == null) {
                    x.put(e, Gui.named(Items.LIGHT_GRAY_STAINED_GLASS_PANE, "§7" + slotName(code) + " §8(leer)", "§eKlick: Item auswählen", "§7Shift-Klick: per Text oder 'hand'"),
                            () -> { if (Gui.SHIFT) askSlot(m, p, idx, code); else pickSlot(m, p, idx, code); });
                } else {
                    ItemStack st = m.buildStack(it.id, it.ench, it.count);
                    if (st.isEmpty()) st = Gui.named(Items.BARRIER, "§c" + it.id);
                    List<String> lore = new ArrayList<>();
                    lore.add("§7Platz: §f" + slotName(code));
                    if (!it.ench.isEmpty()) lore.add("§7Mindestens: §f" + describe(it.ench));
                    lore.add("");
                    lore.add("§eKlick: entfernen");
                    lore.add("§eShift-Klick: Anzahl ändern");
                    x.put(e, Gui.withLore(st, lore.toArray(new String[0])), () -> {
                        if (Gui.SHIFT) askCount(m, p, idx, code);
                        else { k.items.remove(code); save(); }
                    });
                }
            }
            x.put(45, Gui.named(Items.ARROW, "§eZurück"), () -> openKit(m, p, idx));
            x.put(47, Gui.named(Items.NAME_TAG, "§eUmbenennen", "§7Klick, dann neuen Namen in den Chat"), () -> askRename(m, p, idx));
            x.put(49, Gui.named(Items.CHEST, "§aAus meinem Inventar neu einlesen", "§7Ersetzt den Inhalt dieses Kits durch", "§7dein aktuelles Inventar samt Rüstung.", "", "§eKlick"),
                    () -> saveFromInventory(m, p, k.name));
            x.put(51, Gui.named(Items.PAPER, "§eHilfe", "§7Leerer Platz: Klick = Item auswählen", "§7(suchen, Verzauberungen und Anzahl klicken)", "§7Shift-Klick = per Text:", "§f64 end crystal", "§fnetherite helm prot 4 mending", "§fhand §7(Item in deiner Hand)"), null);
        };
        pn.open(p, "Kit bearbeiten");
    }

    /** Item suchen, Verzauberungen und Anzahl per Klick waehlen (das Item muss man nicht besitzen). */
    static void pickSlot(DonutMod m, ServerPlayer p, int idx, int code) {
        ItemPicker.start(m, p, "Kit: " + slotName(code), true, () -> openEditor(m, p, idx), (pl, id, ench, n) -> {
            List<Kit> kits = kitsOf(m, pl);
            if (idx < kits.size()) {
                KitItem x = new KitItem();
                x.id = id;
                x.ench.putAll(ench);
                int max = Math.max(1, m.buildStack(id, Map.of(), 1).getMaxStackSize());
                x.count = Math.max(1, Math.min(max, n));
                kits.get(idx).items.put(code, x);
                save();
            }
            openEditor(m, pl, idx);
        });
    }

    static void askSlot(DonutMod m, ServerPlayer p, int idx, int code) {
        p.closeContainer();
        Gui.say(p, "§e" + slotName(code) + ": tippe §f[Anzahl] Item Verzauberungen §e(z.B. §f64 end crystal §eoder §fnetherite helm prot 4 mending§e). 'hand' nimmt das Item in deiner Hand, 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) {
                try { setSlot(m, p, idx, code, q); }
                catch (IllegalArgumentException ex) { Gui.say(p, "§c" + ex.getMessage()); }
            }
            openEditor(m, p, idx);
        });
    }

    static void setSlot(DonutMod m, ServerPlayer p, int idx, int code, String q) {
        List<Kit> kits = kitsOf(m, p);
        if (idx >= kits.size()) return;
        Kit k = kits.get(idx);
        KitItem x = new KitItem();
        String t = q.trim();
        if (t.equalsIgnoreCase("hand")) {
            ItemStack h = p.getMainHandItem();
            if (h.isEmpty()) throw new IllegalArgumentException("Du hältst nichts in der Hand.");
            Stack s = DonutMod.toStack(h);
            x.id = s.id();
            x.count = h.getCount();
            x.ench.putAll(s.enchants());
        } else {
            int count = 1;
            String[] sp = t.split("\\s+", 2);
            if (sp.length > 1 && sp[0].matches("\\d{1,4}")) { count = Integer.parseInt(sp[0]); t = sp[1]; }
            QuickBuy.Preset pr = QuickBuy.parse(m, t);
            x.id = pr.id;
            x.ench.putAll(pr.ench);
            x.count = count;
        }
        int max = Math.max(1, m.buildStack(x.id, Map.of(), 1).getMaxStackSize());
        x.count = Math.max(1, Math.min(max, x.count));
        k.items.put(code, x);
        save();
        Gui.say(p, "§aGesetzt: " + x.count + "x " + niceName(x.id) + (x.ench.isEmpty() ? "" : " (" + describe(x.ench) + ")"));
    }

    static void askCount(DonutMod m, ServerPlayer p, int idx, int code) {
        p.closeContainer();
        Gui.say(p, "§eNeue Anzahl für " + slotName(code) + " tippen ('abbrechen' bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            List<Kit> kits = kitsOf(m, p);
            if (!q.equalsIgnoreCase("abbrechen") && q.trim().matches("\\d{1,4}") && idx < kits.size()) {
                KitItem x = kits.get(idx).items.get(code);
                if (x != null) {
                    int max = Math.max(1, m.buildStack(x.id, Map.of(), 1).getMaxStackSize());
                    x.count = Math.max(1, Math.min(max, Integer.parseInt(q.trim())));
                    save();
                }
            }
            openEditor(m, p, idx);
        });
    }

    static void askRename(DonutMod m, ServerPlayer p, int idx) {
        p.closeContainer();
        Gui.say(p, "§eNeuen Namen für das Kit tippen ('abbrechen' bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            List<Kit> kits = kitsOf(m, p);
            if (!q.equalsIgnoreCase("abbrechen") && !q.isBlank() && idx < kits.size()) { kits.get(idx).name = q.trim(); save(); }
            openEditor(m, p, idx);
        });
    }

    // ---------- Befehle ----------
    static void register(DonutMod m) {
        CommandRegistrationCallback.EVENT.register((d, ctx, env) -> {
            d.register(cmd(m, "bk"));
            d.register(cmd(m, "buykit"));
        });
    }

    static LiteralArgumentBuilder<CommandSourceStack> cmd(DonutMod m, String name) {
        return Commands.literal(name)
                .executes(c -> { openMain(m, c.getSource().getPlayerOrException()); return 1; })
                .then(Commands.literal("new")
                        .then(Commands.argument("name", StringArgumentType.greedyString()).executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            int idx = newKit(m, p, StringArgumentType.getString(c, "name"));
                            if (idx >= 0) openEditor(m, p, idx);
                            return idx >= 0 ? 1 : 0;
                        })))
                .then(Commands.literal("save")
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(c -> saveFromInventory(m, c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name")))));
    }

    // ---------- Standard-Kits immer im AH vorraetig halten ----------
    static List<Kit> DEFAULT_CACHE;

    /** Haelt die Teile der vier Standard-Kits (mit genau diesen Verzauberungen) im AH vorraetig, damit /bk sofort funktioniert. */
    static void ensureStock(DonutMod m) {
        if (!Settings.D.bots || m.enchList.isEmpty() || m.ah == null) return;
        if (DEFAULT_CACHE == null) DEFAULT_CACHE = defaults(m);
        Map<String, KitItem> sample = new LinkedHashMap<>();
        Map<String, Integer> want = new HashMap<>();
        for (Kit k : DEFAULT_CACHE) {
            Map<String, Integer> per = new HashMap<>();
            for (KitItem x : k.items.values()) {
                if (x.id.startsWith("donutmod:")) continue;
                String key = keyOf(x);
                sample.putIfAbsent(key, x);
                per.merge(key, x.count, Integer::sum);
            }
            for (Map.Entry<String, Integer> e : per.entrySet()) want.merge(e.getKey(), e.getValue(), Math::max);
        }
        Map<String, List<String>> keysById = new HashMap<>();
        for (Map.Entry<String, KitItem> e : sample.entrySet()) keysById.computeIfAbsent(e.getValue().id, z -> new ArrayList<>()).add(e.getKey());
        Map<String, Integer> have = new HashMap<>();
        for (AuctionHouse.Listing l : m.ah.all()) {
            List<String> ks = keysById.get(l.stack.id());
            if (ks == null) continue;
            for (String key : ks) if (Gui.satisfies(l.stack, sample.get(key).ench)) have.merge(key, l.stack.count(), Integer::sum);
        }
        for (Map.Entry<String, KitItem> e : sample.entrySet()) {
            String key = e.getKey();
            KitItem x = e.getValue();
            int missing = want.getOrDefault(key, 1) * 2 - have.getOrDefault(key, 0);
            if (missing <= 0) continue;
            int mx = x.ench.isEmpty() ? Math.max(1, m.buildStack(x.id, Map.of(), 1).getMaxStackSize()) : 1;
            while (missing > 0) {
                int n = Math.min(mx, missing);
                m.ah.botList(new Stack(x.id, n, new HashMap<>(x.ench)), DonutMod.RND);
                if (x.ench.isEmpty()) m.market.ahCount.merge(x.id, 1, Integer::sum);
                missing -= n;
            }
        }
    }
}
