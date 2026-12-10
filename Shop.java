package de.donutmod.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * /shop: Server-Shop. NUR der Owner (OP) richtet ihn mit /shop create ein: Kategorien, Items (auch verzaubert)
 * und Preise. Normale Spieler koennen nur kaufen: Item anklicken, Menge mit +1/+16/+32/+64 waehlen (passend zur
 * Stackgroesse), "Kaufen". Der Shop-Preis wirkt auf den Grundpreis und damit auf AH und Orders.
 * Die Daten gelten pro Welt (neue Welt = Standard-Shop).
 */
public final class Shop {
    private Shop() {}

    static final class Entry {
        String id; long price;
        Map<String, Integer> ench;   // null = ohne Verzauberungen
        Map<String, Integer> en() { return ench == null ? Map.of() : ench; }
    }
    static final class Category {
        String name; String icon;
        List<Entry> items = new ArrayList<>();
    }

    static List<Category> CATS = new ArrayList<>();
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static Path file() { return DonutMod.worldDir().resolve("donutmod-shop.json"); }

    static void load() {
        CATS = new ArrayList<>();
        try {
            if (!Files.exists(file())) return;
            Category[] arr = GSON.fromJson(Files.readString(file()), Category[].class);
            if (arr != null) for (Category c : arr) if (c != null && c.name != null) { if (c.items == null) c.items = new ArrayList<>(); CATS.add(c); }
        } catch (Exception e) { System.err.println("[DonutMod] Shop laden fehlgeschlagen: " + e); }
    }

    static void save() {
        try { DonutMod.writeSafe(file(), GSON.toJson(CATS)); }
        catch (Exception e) { System.err.println("[DonutMod] Shop speichern fehlgeschlagen: " + e); }
    }

    /** Standard-Angebot (Name, Icon, Items). Kaufpreis = Shop-Verhaeltnis x Marktpreis, danach frei einstellbar. */
    static final String[][] DEFAULTS = {
            {"Essen", "cooked_beef", "cooked_beef", "bread", "golden_carrot", "cooked_porkchop", "cooked_chicken", "baked_potato", "pumpkin_pie", "golden_apple"},
            {"Blöcke", "stone", "stone", "cobblestone", "deepslate", "oak_log", "spruce_log", "birch_log", "glass", "bricks", "sand", "gravel", "dirt", "obsidian"},
            {"Erze & Barren", "diamond", "coal", "iron_ingot", "gold_ingot", "copper_ingot", "redstone", "lapis_lazuli", "diamond", "emerald", "quartz", "netherite_scrap"},
            {"Ausrüstung", "diamond_sword", "diamond_sword", "diamond_pickaxe", "diamond_axe", "diamond_shovel", "diamond_helmet", "diamond_chestplate",
                    "diamond_leggings", "diamond_boots", "shield", "bow", "crossbow", "arrow", "experience_bottle"},
            {"Nether", "netherrack", "netherrack", "soul_sand", "glowstone", "blaze_rod", "ghast_tear", "nether_wart", "magma_block", "ancient_debris"},
            {"Ende", "ender_pearl", "ender_pearl", "end_stone", "chorus_fruit", "purpur_block", "end_rod", "shulker_shell", "dragon_breath"},
            {"Farming", "wheat", "wheat", "carrot", "potato", "beetroot", "sugar_cane", "pumpkin", "melon_slice", "bone_meal", "cactus", "kelp", "sweet_berries", "wheat_seeds"}
    };

    static void seedIfEmpty(DonutMod m) {
        if (!CATS.isEmpty()) return;
        seed(m);
    }

    static void seed(DonutMod m) {
        CATS = new ArrayList<>();
        double ratio = Math.max(0.1, Settings.D.shopRatio);
        for (String[] row : DEFAULTS) {
            Category c = new Category();
            c.name = row[0];
            c.icon = "minecraft:" + row[1];
            for (int i = 2; i < row.length; i++) {
                String id = "minecraft:" + row[i];
                if (!DonutMod.ITEM_BY_ID.containsKey(id)) continue;
                Entry e = new Entry();
                e.id = id;
                e.price = Math.max(1, Math.round(m.prices.rawUnitPrice(id, Map.of()) * ratio));
                c.items.add(e);
            }
            if (!c.items.isEmpty()) CATS.add(c);
        }
        save();
    }

    static ItemStack iconOf(Category c) {
        Item it = c.icon == null ? null : DonutMod.ITEM_BY_ID.get(c.icon);
        return new ItemStack(it != null ? it : Items.CHEST);
    }

    static ItemStack build(DonutMod m, Entry e, int n) { return m.buildStack(e.id, e.en(), n); }

    // ---------- Kopplung Shop-Preis <-> Grundpreis ----------
    /** Der Owner setzt einen Shop-Preis: Der Grundpreis (und damit AH, /sell, Orders) richtet sich danach. */
    static void applyShopPrice(DonutMod m, Entry e) {
        if (!e.en().isEmpty()) return;   // verzauberte Eintraege aendern den Grundpreis nicht
        double ratio = Math.max(0.1, Settings.D.shopRatio);
        long target = Math.max(1, Math.round(e.price / ratio));
        long raw = m.prices.rawUnitPrice(e.id, Map.of());
        long base = m.prices.baseOf(e.id);
        if (raw <= 0) return;
        long nb = Math.max(1, Math.round(base * (double) target / raw));
        m.prices.setBase(e.id, nb);
        PriceFile.set(e.id, nb);
        if (m.market != null) m.market.repriceItem(e.id);
    }

    /** Der Grundpreis eines Items hat sich geaendert: Shop-Eintraege dieses Items ziehen nach. */
    static void syncFromBase(DonutMod m, String id) {
        double ratio = Math.max(0.1, Settings.D.shopRatio);
        boolean any = false;
        for (Category c : CATS)
            for (Entry e : c.items)
                if (e.id.equals(id) && e.en().isEmpty()) { e.price = Math.max(1, Math.round(m.prices.rawUnitPrice(id, Map.of()) * ratio)); any = true; }
        if (any) save();
    }

    // ---------- Spieler-Shop (nur kaufen) ----------
    static void openShop(DonutMod m, ServerPlayer p) {
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
            for (int i = 0; i < CATS.size() && i < slots.length; i++) {
                Category c = CATS.get(i);
                int idx = i;
                ItemStack ic = Gui.withLore(iconOf(c), "§7Items: §f" + c.items.size(), "", "§aKlick: öffnen");
                ic.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Gui.t("§6" + c.name));
                x.put(slots[i], ic, () -> openCategory(m, p, idx));
            }
            x.put(49, Gui.named(Items.GOLD_INGOT, "§6Dein Geld: §a$" + DonutMod.fmt(m.eco.get(p.getUUID())),
                    "§7Item anklicken, Menge wählen, kaufen.", "§7Die Preise stellt der Server-Owner ein."), null);
        };
        pn.open(p, "Shop");
    }

    static void openCategory(DonutMod m, ServerPlayer p, int idx) {
        if (idx < 0 || idx >= CATS.size()) { openShop(m, p); return; }
        Category c = CATS.get(idx);
        Gui.ListGui<Entry> g = new Gui.ListGui<>(m, p, "Shop: " + c.name,
                () -> new ArrayList<>(c.items),
                e -> {
                    ItemStack st = build(m, e, 1);
                    if (st.isEmpty()) return Gui.named(Items.BARRIER, "§c" + e.id);
                    List<String> lore = new ArrayList<>();
                    lore.add("§7Preis: §a$" + DonutMod.fmt(e.price) + " §7pro Stück");
                    if (!e.en().isEmpty()) lore.add("§7Mit: §f" + Kits.describe(e.en()));
                    lore.add("");
                    lore.add("§aKlick: Menge wählen und kaufen");
                    return Gui.withLore(st, lore.toArray(new String[0]));
                },
                (e, pl) -> openBuy(m, pl, idx, c.items.indexOf(e)));
        g.extra(48, () -> Gui.named(Items.ARROW, "§eZurück"), () -> openShop(m, p));
        g.open();
    }

    /** Passende Mengen-Schritte zur Stackgroesse: 64 -> 1/16/32/64, 16 -> 1/4/8/16, 1 -> nur 1. */
    static int[] steps(int max) {
        TreeSet<Integer> s = new TreeSet<>();
        s.add(1);
        if (max / 4 >= 1) s.add(max / 4);
        if (max / 2 >= 1) s.add(max / 2);
        s.add(Math.max(1, max));
        int[] r = new int[s.size()];
        int i = 0;
        for (int v : s) r[i++] = v;
        return r;
    }

    static void openBuy(DonutMod m, ServerPlayer p, int ci, int ei) {
        if (ci < 0 || ci >= CATS.size() || ei < 0 || ei >= CATS.get(ci).items.size()) { openShop(m, p); return; }
        int[] qty = {1};
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            if (ci >= CATS.size() || ei >= CATS.get(ci).items.size()) return;
            Entry e = CATS.get(ci).items.get(ei);
            ItemStack proto = build(m, e, 1);
            if (proto.isEmpty()) return;
            int max = Math.max(1, proto.getMaxStackSize());
            qty[0] = Math.max(1, Math.min(max, qty[0]));
            long total = e.price * qty[0];
            List<String> lore = new ArrayList<>();
            lore.add("§7Preis pro Stück: §a$" + DonutMod.fmt(e.price));
            if (!e.en().isEmpty()) lore.add("§7Mit: §f" + Kits.describe(e.en()));
            lore.add("§7Anzahl: §f" + qty[0]);
            lore.add("§7Gesamt: §a$" + DonutMod.fmt(total));
            x.put(13, Gui.withLore(build(m, e, qty[0]), lore.toArray(new String[0])), null);
            int[] st = steps(max);
            int[] plus = {20, 21, 22, 23};
            int[] minus = {29, 30, 31, 32};
            for (int i = 0; i < st.length && i < 4; i++) {
                int d = st[i];
                x.put(plus[i], Gui.named(Items.LIME_STAINED_GLASS_PANE, "§a+" + d), () -> qty[0] = Math.min(max, qty[0] + d));
                x.put(minus[i], Gui.named(Items.RED_STAINED_GLASS_PANE, "§c-" + d), () -> qty[0] = Math.max(1, qty[0] - d));
            }
            x.put(40, Gui.named(Items.LIME_CONCRETE, "§aKaufen: " + qty[0] + "x für $" + DonutMod.fmt(total), "§7Klick: kaufen"), () -> buyN(m, p, e, qty[0]));
            x.put(36, Gui.named(Items.ARROW, "§eZurück"), () -> openCategory(m, p, ci));
            x.put(44, Gui.named(Items.GOLD_INGOT, "§6Dein Geld: §a$" + DonutMod.fmt(m.eco.get(p.getUUID()))), null);
        };
        pn.open(p, "Kaufen");
    }

    static void buyN(DonutMod m, ServerPlayer p, Entry e, int n) {
        ItemStack st = build(m, e, n);
        if (st.isEmpty()) return;
        long cost = e.price * n;
        if (!m.eco.take(p.getUUID(), cost)) { Gui.say(p, "§cNicht genug Geld. Du brauchst $" + DonutMod.fmt(cost) + "."); return; }
        p.getInventory().placeItemBackInInventory(st);
        if (e.en().isEmpty()) m.prices.trade(e.id, n);
        DonutMod.ping(p, SoundEvents.VILLAGER_YES, 1.0f);
        Gui.say(p, "§aGekauft: " + n + "x " + build(m, e, 1).getHoverName().getString() + " für $" + DonutMod.fmt(cost));
    }

    // ---------- Owner-Editor (/shop create) ----------
    static void openEditor(DonutMod m, ServerPlayer p) {
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
            for (int i = 0; i < CATS.size() && i < slots.length; i++) {
                Category c = CATS.get(i);
                int idx = i;
                ItemStack ic = Gui.withLore(iconOf(c), "§7Items: §f" + c.items.size(), "", "§eKlick: bearbeiten");
                ic.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Gui.t("§6" + c.name));
                x.put(slots[i], ic, () -> openEditCategory(m, p, idx));
            }
            x.put(49, Gui.named(Items.NAME_TAG, "§aNeue Kategorie", "§7Klick, dann den Namen in den Chat tippen"), () -> askNewCategory(m, p));
            x.put(53, Gui.named(Items.BARRIER, "§cShop auf Standard zurücksetzen", "§7Klick, dann 'ja' in den Chat tippen"), () -> askResetShop(m, p));
        };
        pn.open(p, "Shop einrichten (nur Owner)");
    }

    static void askNewCategory(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§eTippe den Namen der neuen Kategorie in den Chat ('abbrechen' bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen") && !q.isBlank()) {
                Category c = new Category();
                c.name = q.trim();
                CATS.add(c);
                save();
                Gui.say(p, "§aKategorie '" + c.name + "' angelegt. Öffne sie und füge Items hinzu.");
            }
            openEditor(m, p);
        });
    }

    static void askResetShop(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§cWirklich den ganzen Shop auf das Standard-Angebot zurücksetzen? Tippe 'ja' (alles andere bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (q.equalsIgnoreCase("ja")) { seed(m); Gui.say(p, "§aShop zurückgesetzt."); }
            openEditor(m, p);
        });
    }

    static void openEditCategory(DonutMod m, ServerPlayer p, int idx) {
        if (idx < 0 || idx >= CATS.size()) { openEditor(m, p); return; }
        Category c = CATS.get(idx);
        Gui.ListGui<Entry> g = new Gui.ListGui<>(m, p, "Einrichten: " + c.name,
                () -> new ArrayList<>(c.items),
                e -> {
                    ItemStack st = build(m, e, 1);
                    if (st.isEmpty()) return Gui.named(Items.BARRIER, "§c" + e.id);
                    List<String> lore = new ArrayList<>();
                    lore.add("§7Shop-Preis: §a$" + DonutMod.fmt(e.price));
                    if (!e.en().isEmpty()) lore.add("§7Mit: §f" + Kits.describe(e.en()));
                    lore.add("§7Marktpreis (AH): §6$" + DonutMod.fmt(m.prices.unitPrice(e.id, e.en())));
                    lore.add("");
                    lore.add("§eKlick: Preis ändern");
                    lore.add("§7(im Chat 'entfernen' = aus dem Shop löschen)");
                    return Gui.withLore(st, lore.toArray(new String[0]));
                },
                (e, pl) -> askPrice(m, pl, idx, e));
        g.extra(47, () -> Gui.named(Items.EMERALD, "§aItem hinzufügen", "§7Item suchen, Verzauberungen wählen,", "§7dann den Preis eintippen."), () -> askAddItem(m, p, idx));
        g.extra(48, () -> Gui.named(Items.ARROW, "§eZurück"), () -> openEditor(m, p));
        g.extra(50, () -> Gui.named(Items.NAME_TAG, "§eUmbenennen", "§7Klick, dann neuen Namen in den Chat"), () -> askRename(m, p, idx));
        g.extra(51, () -> Gui.named(Items.TNT, "§cKategorie löschen", "§7Klick, dann 'ja' in den Chat tippen"), () -> askDelete(m, p, idx));
        g.open();
    }

    static void askPrice(DonutMod m, ServerPlayer p, int idx, Entry e) {
        p.closeContainer();
        Gui.say(p, "§eNeuer Shop-Preis pro Stück für §f" + e.id + " §e(jetzt $" + DonutMod.fmt(e.price) + "). Beispiele: 5000, 2.5k, 1m. 'entfernen' löscht das Item, 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            String ql = q.toLowerCase(Locale.ROOT);
            if (ql.equals("entfernen")) {
                if (idx < CATS.size()) CATS.get(idx).items.remove(e);
                save();
                Gui.say(p, "§aItem entfernt.");
            } else if (!ql.equals("abbrechen")) {
                long v = DonutMod.parseAmount(q);
                if (v <= 0) Gui.say(p, "§cUngültiger Preis.");
                else {
                    e.price = v;
                    applyShopPrice(m, e);
                    save();
                    Gui.say(p, "§aShop-Preis gesetzt: $" + DonutMod.fmt(v) + (e.en().isEmpty() ? " §7(Grundpreis, AH und Orders ziehen nach)" : ""));
                }
            }
            openEditCategory(m, p, idx);
        });
    }

    static void askAddItem(DonutMod m, ServerPlayer p, int idx) {
        ItemPicker.start(m, p, "Shop: Item einstellen", false, () -> openEditCategory(m, p, idx), (pl, id, ench, n) -> askNewPrice(m, pl, idx, id, ench));
    }

    static void askNewPrice(DonutMod m, ServerPlayer p, int idx, String id, Map<String, Integer> ench) {
        p.closeContainer();
        long suggest = Math.max(1, Math.round(m.prices.rawUnitPrice(id, ench) * Math.max(0.1, Settings.D.shopRatio)));
        Gui.say(p, "§eWas soll ein Stück kosten? Vorschlag: §f$" + DonutMod.fmt(suggest) + "§e. Tippe z.B. 5000, 2.5k, 1m ('abbrechen' bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen") && idx < CATS.size()) {
                long price = DonutMod.parseAmount(q);
                if (price <= 0) Gui.say(p, "§cUngültiger Preis.");
                else {
                    Category c = CATS.get(idx);
                    Entry e = null;
                    for (Entry x : c.items) if (x.id.equals(id) && x.en().equals(ench)) e = x;
                    if (e == null) {
                        e = new Entry();
                        e.id = id;
                        e.ench = ench.isEmpty() ? null : new java.util.LinkedHashMap<>(ench);
                        c.items.add(e);
                    }
                    e.price = price;
                    if (c.icon == null) c.icon = id;
                    applyShopPrice(m, e);
                    save();
                    Gui.say(p, "§aIm Shop: " + build(m, e, 1).getHoverName().getString() + " für $" + DonutMod.fmt(price));
                }
            }
            openEditCategory(m, p, idx);
        });
    }

    static void askRename(DonutMod m, ServerPlayer p, int idx) {
        p.closeContainer();
        Gui.say(p, "§eTippe den neuen Namen der Kategorie ('abbrechen' bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen") && !q.isBlank() && idx < CATS.size()) { CATS.get(idx).name = q.trim(); save(); }
            openEditCategory(m, p, idx);
        });
    }

    static void askDelete(DonutMod m, ServerPlayer p, int idx) {
        p.closeContainer();
        Gui.say(p, "§cKategorie wirklich löschen? Tippe 'ja' (alles andere bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (q.equalsIgnoreCase("ja") && idx < CATS.size()) { CATS.remove(idx); save(); Gui.say(p, "§aKategorie gelöscht."); openEditor(m, p); }
            else openEditCategory(m, p, idx);
        });
    }
}
