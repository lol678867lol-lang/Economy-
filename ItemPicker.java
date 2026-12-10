package de.donutmod.fabric;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Item-Auswahl wie beim Order-Erstellen: Item im Chat suchen, aus der Liste waehlen, Verzauberungen
 * (und optional die Anzahl) per Klick einstellen. Das Item muss man nicht besitzen.
 * Wird von /qb und vom Kit-Editor in /bk benutzt.
 */
public final class ItemPicker {
    private ItemPicker() {}

    interface Done { void accept(ServerPlayer p, String id, Map<String, Integer> ench, int amount); }

    static final class Draft {
        final String id; int amount = 1; int epage = 0; final int maxAmount;
        final Map<String, Integer> ench = new LinkedHashMap<>();
        final List<Holder.Reference<Enchantment>> avail = new ArrayList<>();
        Draft(String id, int maxAmount) { this.id = id; this.maxAmount = maxAmount; }
    }

    static void start(DonutMod m, ServerPlayer p, String title, boolean withAmount, Runnable cancel, Done done) {
        p.closeContainer();
        Gui.say(p, "§eTippe jetzt den Namen des Items in den Chat (z.B. netherite helmet, totem, end crystal). 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> results(m, p, title, withAmount, cancel, done, q));
    }

    static void results(DonutMod m, ServerPlayer p, String title, boolean withAmount, Runnable cancel, Done done, String q) {
        String ql = q.toLowerCase(Locale.ROOT).trim();
        if (ql.equals("abbrechen") || ql.isEmpty()) { cancel.run(); return; }
        List<String> ids = new ArrayList<>();
        for (Item it : m.pool) {
            String id = m.idOf(it);
            if (Gui.matches(ql, id, Map.of(), it)) ids.add(id);
        }
        for (String cid : Custom.BASE.keySet()) if (Gui.matches(ql, cid, Map.of(), null)) ids.add(cid);
        if (ids.isEmpty()) { Gui.say(p, "§cKein Item gefunden für: " + q); cancel.run(); return; }
        Gui.ListGui<String> g = new Gui.ListGui<>(m, p, "Item wählen: " + q,
                () -> ids,
                id -> Gui.withLore(m.buildStack(id, Map.of(), 1), "§aKlick: auswählen"),
                (id, pl) -> builder(m, pl, title, withAmount, cancel, done, id));
        g.extra(52, () -> Gui.named(Items.BARRIER, "§cAbbrechen"), cancel);
        g.open();
    }

    static void builder(DonutMod m, ServerPlayer p, String title, boolean withAmount, Runnable cancel, Done done, String id) {
        ItemStack proto = m.buildStack(id, Map.of(), 1);
        Draft d = new Draft(id, withAmount ? Math.max(1, proto.isEmpty() ? 1 : proto.getMaxStackSize()) : 1);
        boolean book = id.equals("minecraft:enchanted_book");
        if (!proto.isEmpty())
            for (Holder.Reference<Enchantment> h : m.enchList)
                if (book || (proto.isEnchantable() && h.value().isSupportedItem(proto))) d.avail.add(h);
        SimpleContainer box = new SimpleContainer(54);
        render(m, d, box, withAmount);
        p.openMenu(new SimpleMenuProvider((cid, inv, pl) ->
                new Gui.Menu(cid, inv, box, true, Set.<Integer>of(), (slot, sp) -> {
                    click(m, d, sp, slot, withAmount, cancel, done);
                    render(m, d, box, withAmount);
                }, null, null),
                Component.literal(title)));
    }

    static String conflict(Draft d, Holder.Reference<Enchantment> h) {
        for (String sel : d.ench.keySet()) {
            if (sel.equals(h.getRegisteredName())) continue;
            for (Holder.Reference<Enchantment> o : d.avail)
                if (o.getRegisteredName().equals(sel) && !Enchantment.areCompatible(h, o)) return sel;
        }
        return null;
    }

    static void render(DonutMod m, Draft d, SimpleContainer box, boolean withAmount) {
        for (int i = 0; i < 54; i++) box.setItem(i, Gui.pane());
        List<String> el = new ArrayList<>();
        for (Map.Entry<String, Integer> e : d.ench.entrySet()) el.add("§7" + Custom.pretty(e.getKey()) + " " + e.getValue());
        box.setItem(4, Gui.withLore(m.buildStack(d.id, d.ench, withAmount ? d.amount : 1), el.isEmpty() ? new String[]{"§7Keine Verzauberungen"} : el.toArray(new String[0])));
        if (withAmount) {
            box.setItem(10, Gui.named(Items.RED_STAINED_GLASS_PANE, "§eAnzahl -10"));
            box.setItem(11, Gui.named(Items.RED_STAINED_GLASS_PANE, "§eAnzahl -1"));
            box.setItem(12, Gui.named(Items.CLOCK, "§eAnzahl 1"));
            box.setItem(13, Gui.named(Items.PAPER, "§fAnzahl: §a" + d.amount, "§7Maximal " + d.maxAmount + " (ein Stack)"));
            box.setItem(14, Gui.named(Items.NETHER_STAR, "§eAnzahl Maximum (" + d.maxAmount + ")"));
            box.setItem(15, Gui.named(Items.LIME_STAINED_GLASS_PANE, "§eAnzahl +1"));
            box.setItem(16, Gui.named(Items.LIME_STAINED_GLASS_PANE, "§eAnzahl +10"));
        }
        for (int i = 0; i < 17; i++) {
            int idx = d.epage * 17 + i;
            if (idx >= d.avail.size()) break;
            Holder.Reference<Enchantment> h = d.avail.get(idx);
            int lvl = d.ench.getOrDefault(h.getRegisteredName(), 0);
            ItemStack b = Gui.named(Items.ENCHANTED_BOOK, (lvl > 0 ? "§a" : "§7") + Custom.pretty(h.getRegisteredName()) + (lvl > 0 ? " " + lvl : ""),
                    "§7Max. Stufe: " + h.value().getMaxLevel(), "§eKlick: Stufe erhöhen");
            if (lvl > 0) b.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            String cf = lvl == 0 ? conflict(d, h) : null;
            if (cf != null)
                b = Gui.named(Items.BARRIER, "§c" + Custom.pretty(h.getRegisteredName()) + " (gesperrt)", "§7Passt nicht zu " + Custom.pretty(cf));
            box.setItem(27 + i, b);
        }
        if (d.avail.size() > 17) box.setItem(44, Gui.named(Items.ARROW, "§eWeitere Verzauberungen", "§7Seite " + (d.epage + 1) + "/" + ((d.avail.size() + 16) / 17)));
        box.setItem(45, Gui.named(Items.BARRIER, "§cAbbrechen"));
        box.setItem(53, Gui.named(Items.LIME_CONCRETE, "§aSo einspeichern"));
    }

    static void click(DonutMod m, Draft d, ServerPlayer p, int slot, boolean withAmount, Runnable cancel, Done done) {
        if (withAmount) {
            if (slot == 10) d.amount -= 10;
            if (slot == 11) d.amount -= 1;
            if (slot == 12) d.amount = 1;
            if (slot == 14) d.amount = d.maxAmount;
            if (slot == 15) d.amount += 1;
            if (slot == 16) d.amount += 10;
            d.amount = Math.max(1, Math.min(d.maxAmount, d.amount));
        }
        if (slot >= 27 && slot <= 43) {
            int idx = d.epage * 17 + (slot - 27);
            if (idx < d.avail.size()) {
                Holder.Reference<Enchantment> h = d.avail.get(idx);
                String name = h.getRegisteredName();
                if (!d.ench.containsKey(name)) {
                    String cf = conflict(d, h);
                    if (cf != null) { Gui.say(p, "§c" + Custom.pretty(name) + " passt nicht zu " + Custom.pretty(cf) + "."); return; }
                }
                int next = d.ench.getOrDefault(name, 0) + 1;
                if (next > Math.max(1, h.value().getMaxLevel())) d.ench.remove(name);
                else {
                    for (String other : new ArrayList<>(d.ench.keySet())) {
                        if (other.equals(name)) continue;
                        for (Holder.Reference<Enchantment> oh : m.enchList)
                            if (oh.getRegisteredName().equals(other) && !Enchantment.areCompatible(h, oh)) {
                                d.ench.remove(other);
                                Gui.say(p, "§7" + Custom.pretty(name) + " und " + Custom.pretty(other) + " schließen sich aus: " + Custom.pretty(other) + " entfernt.");
                            }
                    }
                    d.ench.put(name, next);
                }
            }
        }
        if (slot == 44 && d.avail.size() > 17) d.epage = (d.epage + 1) % ((d.avail.size() + 16) / 17);
        if (slot == 45) cancel.run();
        if (slot == 53) done.accept(p, d.id, new LinkedHashMap<>(d.ench), d.amount);
    }
}
