package de.donutmod.fabric;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /worth: Menue mit allen Items und ihrem Wert (Sell-Preis, optional AH-Preis). Mit Suche und Sortierung.
 * Nur ansehen, nichts davon veraendert Preise. /worth hand zeigt weiterhin den Wert des Items in der Hand im Chat.
 */
public final class Worth {
    private Worth() {}

    static final String[] SORT_NAMES = {"Name (A-Z)", "Teuerste zuerst", "Günstigste zuerst"};

    static void open(DonutMod m, ServerPlayer p, String query) { open(m, p, query, 0); }

    static void open(DonutMod m, ServerPlayer p, String query, int sortMode) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        int[] sort = {Math.floorMod(sortMode, SORT_NAMES.length)};

        Gui.ListGui<String> g = new Gui.ListGui<>(m, p, q.isEmpty() ? "Wert aller Items" : "Wert: " + q,
                () -> {
                    List<String> ids = new ArrayList<>();
                    for (Item it : m.pool) {
                        String id = m.idOf(it);
                        if (q.isEmpty() || Gui.matches(q, id, Map.of(), it)) ids.add(id);
                    }
                    Collections.sort(ids);
                    if (sort[0] == 1) ids.sort(Comparator.comparingLong((String id) -> m.prices.sellUnitPrice(id, Map.of())).reversed());
                    else if (sort[0] == 2) ids.sort(Comparator.comparingLong((String id) -> m.prices.sellUnitPrice(id, Map.of())));
                    return ids;
                },
                id -> icon(m, id),
                (id, pl) -> details(m, pl, id));

        g.extra(47, () -> Gui.named(Items.NAME_TAG, "§eSuche", "§7Klick, dann Item im Chat eintippen", "§7z.B. diamond, netherite, tnt"),
                () -> askSearch(m, p, sort[0]));
        g.extra(48, () -> handIcon(m, p), () -> { });
        g.extra(50, () -> Gui.named(Items.HOPPER, "§eSortierung", "§7Aktuell: §f" + SORT_NAMES[sort[0]], "§7Klick: nächste Sortierung"),
                () -> { sort[0] = (sort[0] + 1) % SORT_NAMES.length; g.page = 0; });
        g.extra(51, () -> q.isEmpty() ? Gui.pane() : Gui.named(Items.BARRIER, "§cSuche löschen: §f" + q, "§7Klick: alle Items zeigen"),
                () -> { if (!q.isEmpty()) open(m, p, "", sort[0]); });
        g.open();
    }

    static ItemStack icon(DonutMod m, String id) {
        ItemStack base = m.buildStack(id, Map.of(), 1);
        if (base.isEmpty()) return Gui.named(Items.BARRIER, "§cUnbekanntes Item");
        List<String> lore = new ArrayList<>();
        lore.add("§7Sell (/sell): §a$" + DonutMod.fmt(m.prices.sellUnitPrice(id, Map.of())) + " §7pro Stück");
        if (Settings.D.showAhPrice) lore.add("§7AH-Markt: §6$" + DonutMod.fmt(m.prices.unitPrice(id, Map.of())) + " §7pro Stück");
        int max = Math.max(1, base.getMaxStackSize());
        if (max > 1) lore.add("§7Ein Stack (" + max + "): §a$" + DonutMod.fmt(m.prices.sellUnitPrice(id, Map.of()) * max));
        double f = m.prices.factorOf(id);
        if (Math.abs(f - 1.0) > 0.0001) lore.add("§7Nachfrage-Faktor: §f" + String.format(Locale.ROOT, "%.2f", f) + "x");
        lore.add("");
        lore.add("§eKlick: Details im Chat");
        return Gui.withLore(base, lore.toArray(new String[0]));
    }

    static ItemStack handIcon(DonutMod m, ServerPlayer p) {
        ItemStack h = p.getMainHandItem();
        if (h.isEmpty()) return Gui.named(Items.BARRIER, "§7Item in der Hand", "§7Nimm ein Item in die Hand und", "§7öffne /worth neu, um es zu sehen.");
        var s = DonutMod.toStack(h);
        long sell = m.prices.sellUnitPrice(s.id(), s.enchants());
        List<String> lore = new ArrayList<>();
        lore.add("§7Sell (/sell): §a$" + DonutMod.fmt(sell) + " §7pro Stück");
        if (h.getCount() > 1) lore.add("§7x" + h.getCount() + ": §a$" + DonutMod.fmt(sell * h.getCount()));
        if (Settings.D.showAhPrice) lore.add("§7AH-Markt: §6$" + DonutMod.fmt(m.prices.unitPrice(s.id(), s.enchants())) + " §7pro Stück");
        return Gui.withLore(h.copyWithCount(1), lore.toArray(new String[0]));
    }

    static void details(DonutMod m, ServerPlayer p, String id) {
        ItemStack base = m.buildStack(id, Map.of(), 1);
        String name = base.isEmpty() ? id : base.getHoverName().getString();
        String msg = "§6Wert von §f" + name + "\n§7Sell (/sell): §a$" + DonutMod.fmt(m.prices.sellUnitPrice(id, Map.of()));
        if (Settings.D.showAhPrice) msg += "\n§7AH-Markt: §6$" + DonutMod.fmt(m.prices.unitPrice(id, Map.of()));
        msg += "\n§7Nachfrage-Faktor: §f" + String.format(Locale.ROOT, "%.2f", m.prices.factorOf(id)) + "x";
        Gui.say(p, msg);
    }

    static void askSearch(DonutMod m, ServerPlayer p, int sortMode) {
        p.closeContainer();
        Gui.say(p, "§eTippe den Namen des Items in den Chat (z.B. diamond). 'abbrechen' zeigt alle Items.");
        Settings.AWAIT.put(p.getUUID(), q -> open(m, p, q.equalsIgnoreCase("abbrechen") ? "" : q, sortMode));
    }
}
