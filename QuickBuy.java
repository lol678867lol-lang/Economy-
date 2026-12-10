package de.donutmod.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.donutmod.core.AuctionHouse;
import de.donutmod.core.Stack;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /qb und /quickbuy: Items mit Verzauberungen einspeichern und direkt im Auktionshaus kaufen.
 * Pro Spieler bis zu 36 Eintraege, gespeichert pro Welt.
 */
public final class QuickBuy {
    private QuickBuy() {}

    static final int MAX = 36;

    static final class Preset {
        String id;
        Map<String, Integer> ench = new LinkedHashMap<>();
    }

    static final class Row {
        final Preset p; AuctionHouse.Listing best; double unit;
        Row(Preset p) { this.p = p; }
    }

    static Map<String, List<Preset>> PRE = new HashMap<>();
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static Path file() { return DonutMod.worldDir().resolve("donutmod-quickbuy.json"); }

    static void load() {
        PRE = new HashMap<>();
        try {
            if (!Files.exists(file())) return;
            Map<String, List<Preset>> m = GSON.fromJson(Files.readString(file()), new TypeToken<Map<String, List<Preset>>>() {}.getType());
            if (m != null) PRE = m;
        } catch (Exception e) { System.err.println("[DonutMod] QuickBuy laden fehlgeschlagen: " + e); }
    }

    static void save() {
        try { DonutMod.writeSafe(file(), GSON.toJson(PRE)); }
        catch (Exception e) { System.err.println("[DonutMod] QuickBuy speichern fehlgeschlagen: " + e); }
    }

    static List<Preset> listOf(ServerPlayer p) { return PRE.computeIfAbsent(p.getUUID().toString(), k -> new ArrayList<>()); }

    // ---------- Befehle ----------
    static void register(DonutMod m) {
        CommandRegistrationCallback.EVENT.register((d, ctx, env) -> {
            d.register(cmd(m, "quickbuy"));
            d.register(cmd(m, "qb"));
        });
    }

    static LiteralArgumentBuilder<CommandSourceStack> cmd(DonutMod m, String name) {
        return Commands.literal(name)
                .executes(c -> { open(m, c.getSource().getPlayerOrException()); return 1; })
                .then(Commands.literal("add")
                        .executes(c -> addHand(m, c.getSource().getPlayerOrException()))
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(c -> addText(m, c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "text")))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("nr", IntegerArgumentType.integer(1)).executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            List<Preset> l = listOf(p);
                            int nr = IntegerArgumentType.getInteger(c, "nr");
                            if (nr > l.size()) { Gui.say(p, "§cSo viele Einträge hast du nicht (" + l.size() + ")."); return 0; }
                            Preset x = l.remove(nr - 1);
                            save();
                            Gui.say(p, "§eEntfernt: " + label(m, x));
                            return 1;
                        })));
    }

    static int addHand(DonutMod m, ServerPlayer p) {
        ItemStack h = p.getMainHandItem();
        if (h.isEmpty()) { Gui.say(p, "§cNimm das Item in die Hand oder tippe: §f/qb add netherite helm prot 4 unbreaking 3 mending"); return 0; }
        Stack s = DonutMod.toStack(h);
        Preset x = new Preset();
        x.id = s.id();
        x.ench.putAll(s.enchants());
        return add(m, p, x);
    }

    static int addText(DonutMod m, ServerPlayer p, String text) {
        try { return add(m, p, parse(m, text)); }
        catch (IllegalArgumentException e) { Gui.say(p, "§c" + e.getMessage()); return 0; }
    }

    static int add(DonutMod m, ServerPlayer p, Preset x) {
        List<Preset> l = listOf(p);
        if (l.size() >= MAX) { Gui.say(p, "§cMaximal " + MAX + " Einträge. Entferne einen mit Shift-Klick im Menü."); return 0; }
        for (Preset o : l) if (o.id.equals(x.id) && o.ench.equals(x.ench)) { Gui.say(p, "§7Das ist schon gespeichert."); return 0; }
        l.add(x);
        save();
        Gui.say(p, "§aQuickBuy gespeichert: §f" + label(m, x));
        return 1;
    }

    // ---------- Text -> Eintrag ----------
    static Holder.Reference<Enchantment> findEnchant(DonutMod m, String t) {
        for (Holder.Reference<Enchantment> h : m.enchList) {
            String n = h.getRegisteredName();
            if (n.substring(n.indexOf(':') + 1).equals(t)) return h;
        }
        if (t.length() >= 3)
            for (Holder.Reference<Enchantment> h : m.enchList) {
                String n = h.getRegisteredName();
                if (n.substring(n.indexOf(':') + 1).startsWith(t)) return h;
            }
        return null;
    }

    static String findItem(DonutMod m, List<String> words) {
        String joined = String.join("_", words);
        String direct = joined.contains(":") ? joined : "minecraft:" + joined;
        if (DonutMod.ITEM_BY_ID.containsKey(direct)) return direct;
        String best = null, bestPath = null;
        List<String> ids = new ArrayList<>();
        for (Item it : m.pool) ids.add(m.idOf(it));
        ids.addAll(Custom.BASE.keySet());
        for (String id : ids) {
            String path = id.substring(id.indexOf(':') + 1);
            boolean all = true;
            for (String w : words) if (!path.contains(w)) { all = false; break; }
            if (all && (bestPath == null || path.length() < bestPath.length())) { best = id; bestPath = path; }
        }
        return best;
    }

    /** "netherite helm prot 4 unbreaking 3 mending" -> Netherite-Helm mit mindestens Protection 4, Unbreaking 3, Mending 1. */
    static Preset parse(DonutMod m, String text) {
        List<String> words = new ArrayList<>();
        Map<String, Integer> ench = new LinkedHashMap<>();
        String last = null;
        for (String raw : text.toLowerCase(Locale.ROOT).trim().split("\\s+")) {
            if (raw.isEmpty()) continue;
            String t = Gui.ALIAS.getOrDefault(raw, raw);
            Integer lvl = Gui.levelOf(t);
            if (lvl != null) { if (last != null) ench.put(last, lvl); continue; }
            Holder.Reference<Enchantment> h = findEnchant(m, t);
            if (h != null) { last = h.getRegisteredName(); ench.put(last, Math.max(1, h.value().getMaxLevel())); continue; }
            words.add(t);
        }
        if (words.isEmpty()) throw new IllegalArgumentException("Welches Item? Beispiel: /qb add netherite helm prot 4 unbreaking 3 mending");
        String id = findItem(m, words);
        if (id == null) throw new IllegalArgumentException("Item nicht gefunden: " + String.join(" ", words));
        Preset p = new Preset();
        p.id = id;
        p.ench = ench;
        return p;
    }

    // ---------- Anzeige ----------
    static String describe(Preset p) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, Integer> e : p.ench.entrySet()) l.add(Custom.pretty(e.getKey()) + " " + e.getValue());
        return String.join(", ", l);
    }

    static String label(DonutMod m, Preset p) {
        ItemStack st = m.buildStack(p.id, Map.of(), 1);
        String n = st.isEmpty() ? p.id : st.getHoverName().getString();
        return p.ench.isEmpty() ? n : n + " (" + describe(p) + ")";
    }

    /** Fuer jeden Eintrag das billigste passende AH-Angebot suchen (ein Durchlauf ueber das AH). */
    static List<Row> rows(DonutMod m, ServerPlayer p) {
        List<Row> rows = new ArrayList<>();
        Map<String, List<Row>> byId = new HashMap<>();
        for (Preset x : listOf(p)) {
            Row r = new Row(x);
            rows.add(r);
            byId.computeIfAbsent(x.id, k -> new ArrayList<>()).add(r);
        }
        if (byId.isEmpty()) return rows;
        for (AuctionHouse.Listing l : m.ah.all()) {
            List<Row> rs = byId.get(l.stack.id());
            if (rs == null || l.removed || p.getUUID().equals(l.seller)) continue;
            double unit = (double) l.price / Math.max(1, l.stack.count());
            for (Row r : rs)
                if (Gui.satisfies(l.stack, r.p.ench) && (r.best == null || unit < r.unit)) { r.best = l; r.unit = unit; }
        }
        return rows;
    }

    static ItemStack display(DonutMod m, Row r) {
        ItemStack base = m.buildStack(r.p.id, r.p.ench, 1);
        if (base.isEmpty()) return Gui.named(Items.BARRIER, "§c" + r.p.id, "§7Item gibt es nicht mehr.", "§7Shift-Klick: entfernen");
        List<String> lore = new ArrayList<>();
        if (!r.p.ench.isEmpty()) lore.add("§7Mindestens: §f" + describe(r.p));
        lore.add("");
        if (r.best != null) {
            lore.add("§aVerfügbar: §f" + r.best.stack.count() + "x");
            lore.add("§7Preis: §a$" + DonutMod.fmt(r.best.price));
            lore.add("");
            lore.add("§aKlick: sofort kaufen");
        } else {
            base.set(DataComponents.CUSTOM_NAME, Gui.t("§c" + base.getHoverName().getString() + " §8- nicht verfügbar"));
            lore.add("§c✘ Nicht verfügbar");
            lore.add("");
        }
        lore.add("§7Shift-Klick: aus der Liste entfernen");
        return Gui.withLore(base, lore.toArray(new String[0]));
    }

    static void open(DonutMod m, ServerPlayer p) {
        Gui.ListGui<Row> g = new Gui.ListGui<>(m, p, "QuickBuy", () -> rows(m, p), r -> display(m, r), (r, pl) -> click(m, pl, r));
        g.extra(47, () -> Gui.named(Items.WRITABLE_BOOK, "§aNeues Item einspeichern", "§7Item suchen und Verzauberungen per",
                "§7Klick wählen. Du musst das Item", "§7nicht besitzen."),
                () -> ItemPicker.start(m, p, "QuickBuy: Item einstellen", false, () -> open(m, p), (pl, id, ench, n) -> {
                    Preset x = new Preset();
                    x.id = id;
                    x.ench.putAll(ench);
                    add(m, pl, x);
                    open(m, pl);
                }));
        g.extra(48, () -> Gui.named(Items.HOPPER, "§aItem in der Hand speichern", "§7Speichert das Item in deiner Hand", "§7mit seinen Verzauberungen"), () -> addHand(m, p));
        g.extra(51, () -> Gui.named(Items.PAPER, "§eHilfe", "§7/qb add §8- Item in der Hand speichern",
                "§7/qb add <Text> §8- z.B. netherite helm prot 4 mending", "§7(oder per Klick: 'Neues Item einspeichern')", "§7/qb remove <Nr> §8- Eintrag löschen"), () -> { });
        g.open();
    }

    static void askAdd(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§eTippe das Item mit Verzauberungen, z.B. §fnetherite helm prot 4 unbreaking 3 mending §e('abbrechen' bricht ab).");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) addText(m, p, q);
            open(m, p);
        });
    }

    static void click(DonutMod m, ServerPlayer pl, Row r) {
        if (Gui.SHIFT) {
            if (listOf(pl).remove(r.p)) { save(); Gui.say(pl, "§eEntfernt: " + label(m, r.p)); }
            return;
        }
        AuctionHouse.Listing l = r.best;
        if (l == null || l.removed) { Gui.say(pl, "§cNicht verfügbar."); return; }
        if (!m.ah.buy(pl.getUUID(), l)) { Gui.say(pl, "§cNicht genug Geld oder schon verkauft."); return; }
        m.market.ahRemoved(l);
        m.prices.trade(l.stack.id(), l.stack.count());
        m.market.onBought(l.stack.id(), 1.0);
        ItemStack it = m.ahItems.remove(l.id);
        if (it == null) it = m.buildStack(l.stack.id(), l.stack.enchants(), l.stack.count());
        if (!it.isEmpty()) pl.getInventory().placeItemBackInInventory(it);
        DonutMod.ping(pl, SoundEvents.VILLAGER_YES, 1.0f);
        Gui.say(pl, "§aGekauft für $" + DonutMod.fmt(l.price) + ": §f" + label(m, r.p));
    }
}
