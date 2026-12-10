package de.donutmod.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * /so, /sello, /sellorder: Sell Orders. Ein Spieler legt Items mit einem Preis pro Stueck ein (z.B. Diamantbloecke
 * zu 10k). Er kann jederzeit mehr vom gleichen Item nachlegen, es landet in der gleichen Sell Order.
 * Andere Spieler waehlen die Menge und zahlen Menge x Preis (14 Stueck zu 10k = 140k).
 * Die Items bleiben mit allen Daten (Verzauberungen, Haltbarkeit, Shulker-Inhalt) erhalten. Gespeichert pro Welt.
 */
public final class SellOrders {
    private SellOrders() {}

    static final long MAX_PRICE = 1_000_000_000_000L;

    static final class Offer {
        String proto;          // ein Stueck des Items (serialisiert)
        long amount;           // Lagerbestand
        long price;            // Preis pro Stueck
        transient ItemStack cache;
        ItemStack proto(DonutMod m) {
            if (cache == null) cache = m.decodeStack(proto);
            return cache == null ? ItemStack.EMPTY : cache;
        }
    }

    static final class Row {
        final UUID owner; final Offer o;
        Row(UUID owner, Offer o) { this.owner = owner; this.o = o; }
    }

    static Map<String, List<Offer>> OFFERS = new HashMap<>();
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static Path file() { return DonutMod.worldDir().resolve("donutmod-sellorders.json"); }

    static void load() {
        OFFERS = new HashMap<>();
        try {
            if (!Files.exists(file())) return;
            Map<String, List<Offer>> m = GSON.fromJson(Files.readString(file()), new TypeToken<Map<String, List<Offer>>>() {}.getType());
            if (m != null) OFFERS = m;
        } catch (Exception e) { System.err.println("[DonutMod] Sell Orders laden fehlgeschlagen: " + e); }
    }

    static void save() {
        try { DonutMod.writeSafe(file(), GSON.toJson(OFFERS)); }
        catch (Exception e) { System.err.println("[DonutMod] Sell Orders speichern fehlgeschlagen: " + e); }
    }

    static List<Offer> mine(UUID u) { return OFFERS.computeIfAbsent(u.toString(), k -> new ArrayList<>()); }

    static long safeMul(long price, long n) {
        if (price <= 0 || n <= 0) return 0;
        if (n > (Long.MAX_VALUE / 4) / price) return Long.MAX_VALUE / 4;
        return price * n;
    }

    // ---------- Befehle ----------
    static void register(DonutMod m) {
        CommandRegistrationCallback.EVENT.register((d, ctx, env) -> {
            d.register(cmd(m, "so"));
            d.register(cmd(m, "sello"));
            d.register(cmd(m, "sellorder"));
        });
    }

    static LiteralArgumentBuilder<CommandSourceStack> cmd(DonutMod m, String name) {
        return Commands.literal(name)
                .executes(c -> { openMain(m, c.getSource().getPlayerOrException(), ""); return 1; })
                .then(Commands.literal("add")
                        .executes(c -> addHand(m, c.getSource().getPlayerOrException(), -1))
                        .then(Commands.argument("preis", StringArgumentType.word()).executes(c -> {
                            long price = DonutMod.parseAmount(StringArgumentType.getString(c, "preis"));
                            return addHand(m, c.getSource().getPlayerOrException(), price <= 0 ? 0 : price);
                        })));
    }

    /** Item aus der Hand einlegen. price -1 = Preis der vorhandenen Sell Order behalten, 0 = ungueltig. */
    static int addHand(DonutMod m, ServerPlayer p, long price) {
        ItemStack h = p.getMainHandItem();
        if (h.isEmpty()) { Gui.say(p, "§cNimm das Item in die Hand. Beispiel: /so add 10k"); return 0; }
        if (price == 0) { Gui.say(p, "§cUngültiger Preis. Beispiele: 500, 1.5k, 10k, 2m"); return 0; }
        ItemStack proto = h.copyWithCount(1);
        if (m.encodeStack(proto) == null) { Gui.say(p, "§cDieses Item kann nicht eingelegt werden."); return 0; }
        Offer ex = find(m, p.getUUID(), proto);
        if (price < 0) {
            if (ex == null) { Gui.say(p, "§cWie viel soll ein Stück kosten? Beispiel: /so add 10k"); return 0; }
            price = ex.price;
        }
        long n = h.getCount();
        addToOffer(m, p, proto, n, Math.min(MAX_PRICE, price));
        h.shrink(h.getCount());
        return 1;
    }

    static Offer find(DonutMod m, UUID owner, ItemStack proto) {
        for (Offer o : mine(owner)) if (ItemStack.isSameItemSameComponents(o.proto(m), proto)) return o;
        return null;
    }

    static void addToOffer(DonutMod m, ServerPlayer p, ItemStack proto, long n, long price) {
        Offer o = find(m, p.getUUID(), proto);
        if (o == null) {
            o = new Offer();
            o.proto = m.encodeStack(proto.copyWithCount(1));
            o.cache = proto.copyWithCount(1);
            mine(p.getUUID()).add(o);
        }
        o.amount += n;
        o.price = price;
        save();
        DonutMod.ping(p, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f);
        Gui.say(p, "§aSell Order: §f" + o.amount + "x " + proto.getHoverName().getString() + " §azu $" + DonutMod.fmt(price) + " pro Stück §7(+" + n + ")");
    }

    // ---------- Alle Sell Orders ansehen und kaufen ----------
    static void openMain(DonutMod m, ServerPlayer p, String query) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        Gui.ListGui<Row> g = new Gui.ListGui<>(m, p, q.isEmpty() ? "Sell Orders" : "Sell Orders: " + q,
                () -> {
                    List<Row> rows = new ArrayList<>();
                    for (Map.Entry<String, List<Offer>> e : OFFERS.entrySet()) {
                        UUID owner = UUID.fromString(e.getKey());
                        for (Offer o : e.getValue()) {
                            if (o.amount <= 0) continue;
                            ItemStack pr = o.proto(m);
                            if (pr.isEmpty()) continue;
                            if (!q.isEmpty() && !pr.getHoverName().getString().toLowerCase(Locale.ROOT).contains(q)
                                    && !m.idOf(pr.getItem()).contains(q.replace(' ', '_'))) continue;
                            rows.add(new Row(owner, o));
                        }
                    }
                    rows.sort(Comparator.comparing((Row r) -> r.o.proto(m).getHoverName().getString()).thenComparingLong(r -> r.o.price));
                    return rows;
                },
                r -> display(m, r, false),
                (r, pl) -> openBuy(m, pl, r.owner, r.o, 1));
        g.extra(47, () -> Gui.named(Items.CHEST, "§aMeine Sell Order", "§7Deine Items, Preise und Lager"), () -> openMine(m, p));
        g.extra(48, () -> Gui.named(Items.HOPPER, "§aItems einlegen", "§7Lege Items rein und stelle den Preis", "§7pro Stück ein. Später kannst du", "§7jederzeit mehr nachlegen."), () -> openDeposit(m, p, new Draft()));
        g.extra(50, () -> Gui.named(Items.NAME_TAG, "§eSuche", "§7Klick, dann Item im Chat eintippen"), () -> askSearch(m, p));
        g.extra(51, () -> q.isEmpty() ? Gui.pane() : Gui.named(Items.BARRIER, "§cSuche löschen: §f" + q), () -> openMain(m, p, ""));
        g.open();
    }

    static ItemStack display(DonutMod m, Row r, boolean own) {
        ItemStack pr = r.o.proto(m);
        if (pr.isEmpty()) return Gui.named(Items.BARRIER, "§cdefektes Item");
        int max = Math.max(1, pr.getMaxStackSize());
        ItemStack st = pr.copyWithCount((int) Math.max(1, Math.min(max, r.o.amount)));
        List<String> lore = new ArrayList<>();
        if (!own) lore.add("§7Verkäufer: §f" + m.playerName(r.owner));
        lore.add("§7Preis: §a$" + DonutMod.fmt(r.o.price) + " §7pro Stück");
        lore.add("§7Auf Lager: §f" + DonutMod.fmt(r.o.amount));
        lore.add("");
        lore.add(own ? "§eKlick: verwalten" : "§aKlick: Menge wählen und kaufen");
        return Gui.withLore(st, lore.toArray(new String[0]));
    }

    static void askSearch(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§eTippe den Namen des Items in den Chat (z.B. diamond). 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> openMain(m, p, q.equalsIgnoreCase("abbrechen") ? "" : q));
    }

    static void openBuy(DonutMod m, ServerPlayer p, UUID owner, Offer o, long startQty) {
        long[] qty = {Math.max(1, startQty)};
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            ItemStack proto = o.proto(m);
            x.put(36, Gui.named(Items.ARROW, "§eZurück"), () -> openMain(m, p, ""));
            if (proto.isEmpty() || o.amount <= 0) { x.put(22, Gui.named(Items.BARRIER, "§cAusverkauft"), null); return; }
            int max = Math.max(1, proto.getMaxStackSize());
            long cap = Math.min(o.amount, (long) max * 64);
            qty[0] = Math.max(1, Math.min(cap, qty[0]));
            long cost = safeMul(o.price, qty[0]);
            List<String> lore = new ArrayList<>();
            lore.add("§7Verkäufer: §f" + m.playerName(owner));
            lore.add("§7Preis pro Stück: §a$" + DonutMod.fmt(o.price));
            lore.add("§7Auf Lager: §f" + DonutMod.fmt(o.amount));
            lore.add("§7Anzahl: §f" + DonutMod.fmt(qty[0]));
            lore.add("§7Gesamt: §a$" + DonutMod.fmt(cost));
            x.put(13, Gui.withLore(proto.copyWithCount((int) Math.min(max, qty[0])), lore.toArray(new String[0])), null);
            int[] st = Shop.steps(max);
            int[] plus = {20, 21, 22, 23};
            int[] minus = {29, 30, 31, 32};
            for (int i = 0; i < st.length && i < 4; i++) {
                long d = st[i];
                x.put(plus[i], Gui.named(Items.LIME_STAINED_GLASS_PANE, "§a+" + d), () -> qty[0] = Math.min(cap, qty[0] + d));
                x.put(minus[i], Gui.named(Items.RED_STAINED_GLASS_PANE, "§c-" + d), () -> qty[0] = Math.max(1, qty[0] - d));
            }
            x.put(24, Gui.named(Items.NETHER_STAR, "§aMaximum: " + DonutMod.fmt(cap), "§7Alles, was auf einmal geht"), () -> qty[0] = cap);
            x.put(25, Gui.named(Items.NAME_TAG, "§eMenge eintippen", "§7Klick, dann die Anzahl in den Chat"), () -> askQty(m, p, owner, o));
            x.put(40, Gui.named(Items.LIME_CONCRETE, "§aKaufen: " + DonutMod.fmt(qty[0]) + "x für $" + DonutMod.fmt(cost), "§7Klick: kaufen"), () -> buy(m, p, owner, o, qty[0]));
            x.put(44, Gui.named(Items.GOLD_INGOT, "§6Dein Geld: §a$" + DonutMod.fmt(m.eco.get(p.getUUID()))), null);
        };
        pn.open(p, "Sell Order kaufen");
    }

    static void askQty(DonutMod m, ServerPlayer p, UUID owner, Offer o) {
        p.closeContainer();
        Gui.say(p, "§eWie viele Stück willst du? Tippe die Anzahl (z.B. 14). 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            long n = q.equalsIgnoreCase("abbrechen") ? 1 : DonutMod.parseAmount(q);
            openBuy(m, p, owner, o, n <= 0 ? 1 : n);
        });
    }

    static void buy(DonutMod m, ServerPlayer p, UUID owner, Offer o, long n) {
        if (owner.equals(p.getUUID())) { Gui.say(p, "§cDas ist deine eigene Sell Order. Unter 'Meine Sell Order' kannst du die Items zurücknehmen."); return; }
        ItemStack proto = o.proto(m);
        if (proto.isEmpty() || o.amount <= 0) { Gui.say(p, "§cAusverkauft."); return; }
        int max = Math.max(1, proto.getMaxStackSize());
        n = Math.min(n, Math.min(o.amount, (long) max * 64));
        long cost = safeMul(o.price, n);
        if (!m.eco.take(p.getUUID(), cost)) { Gui.say(p, "§cNicht genug Geld. Du brauchst $" + DonutMod.fmt(cost) + "."); return; }
        m.eco.add(owner, cost);
        o.amount -= n;
        if (o.amount <= 0) mine(owner).remove(o);
        save();
        long left = n;
        while (left > 0) {
            int k = (int) Math.min(left, max);
            p.getInventory().placeItemBackInInventory(proto.copyWithCount(k));
            left -= k;
        }
        String name = proto.getHoverName().getString();
        DonutMod.ping(p, SoundEvents.VILLAGER_YES, 1.0f);
        Gui.say(p, "§aGekauft: " + DonutMod.fmt(n) + "x " + name + " für $" + DonutMod.fmt(cost));
        ServerPlayer seller = m.srv.getPlayerList().getPlayer(owner);
        if (seller != null) Gui.say(seller, "§a[Sell Order] " + p.getName().getString() + " hat " + DonutMod.fmt(n) + "x " + name + " gekauft: +$" + DonutMod.fmt(cost));
    }

    // ---------- Meine Sell Order ----------
    static void openMine(DonutMod m, ServerPlayer p) {
        Gui.ListGui<Row> g = new Gui.ListGui<>(m, p, "Meine Sell Order",
                () -> {
                    List<Row> rows = new ArrayList<>();
                    for (Offer o : mine(p.getUUID())) rows.add(new Row(p.getUUID(), o));
                    return rows;
                },
                r -> display(m, r, true),
                (r, pl) -> openManage(m, pl, r.o));
        g.extra(47, () -> Gui.named(Items.HOPPER, "§aItems einlegen", "§7Mehr Items einlegen (auch zu einem", "§7vorhandenen Item - gleiche Sell Order)."), () -> openDeposit(m, p, new Draft()));
        g.extra(48, () -> Gui.named(Items.ARROW, "§eZurück"), () -> openMain(m, p, ""));
        g.open();
    }

    static void openManage(DonutMod m, ServerPlayer p, Offer o) {
        Settings.Panel pn = new Settings.Panel();
        pn.layout = x -> {
            ItemStack proto = o.proto(m);
            x.put(36, Gui.named(Items.ARROW, "§eZurück"), () -> openMine(m, p));
            if (proto.isEmpty()) return;
            if (o.amount <= 0 || !mine(p.getUUID()).contains(o)) {
                x.put(22, Gui.named(Items.BARRIER, "§7Diese Sell Order ist leer", "§7Lege über 'Items einlegen' neue Items ein."), null);
                return;
            }
            int max = Math.max(1, proto.getMaxStackSize());
            x.put(13, Gui.withLore(proto.copyWithCount((int) Math.max(1, Math.min(max, o.amount))),
                    "§7Preis: §a$" + DonutMod.fmt(o.price) + " §7pro Stück", "§7Auf Lager: §f" + DonutMod.fmt(o.amount)), null);
            x.put(20, Gui.named(Items.NAME_TAG, "§eStückpreis ändern", "§7Klick, dann neuen Preis in den Chat"), () -> askPrice(m, p, o));
            x.put(22, Gui.named(Items.HOPPER, "§aMehr einlegen", "§7Lege weitere Items dazu"), () -> openDeposit(m, p, depositFor(o)));
            x.put(29, Gui.named(Items.DROPPER, "§aHand-Item nachlegen", "§7Legt das Item aus deiner Hand (gleiches", "§7Item) zum gleichen Preis dazu.", "§7Geht auch per §f/so add"), () -> {
                ItemStack h = p.getMainHandItem();
                if (h.isEmpty() || !ItemStack.isSameItemSameComponents(h, proto)) { Gui.say(p, "§cHalte dasselbe Item in der Hand."); return; }
                addToOffer(m, p, proto.copyWithCount(1), h.getCount(), o.price);
                h.shrink(h.getCount());
            });
            x.put(24, Gui.named(Items.CHEST, "§cAlles zurücknehmen", "§7Bis zu 36 Stacks pro Klick,", "§7solange dein Inventar Platz hat."), () -> withdraw(m, p, o, Long.MAX_VALUE));
            x.put(31, Gui.named(Items.PAPER, "§cTeil zurücknehmen", "§7Klick, dann die Anzahl in den Chat"), () -> askWithdraw(m, p, o));
        };
        pn.open(p, "Sell Order verwalten");
    }

    static void askPrice(DonutMod m, ServerPlayer p, Offer o) {
        p.closeContainer();
        Gui.say(p, "§eNeuer Preis pro Stück (jetzt $" + DonutMod.fmt(o.price) + "). Beispiele: 5000, 10k, 2.5m. 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) {
                long v = DonutMod.parseAmount(q);
                if (v <= 0) Gui.say(p, "§cUngültiger Preis.");
                else { o.price = Math.min(MAX_PRICE, v); save(); Gui.say(p, "§aPreis gesetzt: $" + DonutMod.fmt(o.price) + " pro Stück"); }
            }
            openManage(m, p, o);
        });
    }

    static void askWithdraw(DonutMod m, ServerPlayer p, Offer o) {
        p.closeContainer();
        Gui.say(p, "§eWie viele Stück willst du zurücknehmen? Tippe die Anzahl. 'abbrechen' bricht ab.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) {
                long n = DonutMod.parseAmount(q);
                if (n <= 0) Gui.say(p, "§cUngültige Anzahl."); else withdraw(m, p, o, n);
            }
            if (mine(p.getUUID()).contains(o)) openManage(m, p, o); else openMine(m, p);
        });
    }

    static void withdraw(DonutMod m, ServerPlayer p, Offer o, long want) {
        ItemStack proto = o.proto(m);
        if (proto.isEmpty()) return;
        int max = Math.max(1, proto.getMaxStackSize());
        long left = Math.min(want, o.amount);
        long moved = 0;
        for (int i = 0; i < 36 && left > 0; i++) {
            int n = (int) Math.min(left, max);
            ItemStack c = proto.copyWithCount(n);
            p.getInventory().add(c);
            int took = n - c.getCount();
            if (took <= 0) break;
            left -= took;
            moved += took;
            o.amount -= took;
            if (c.getCount() > 0) break;
        }
        if (o.amount <= 0) mine(p.getUUID()).remove(o);
        save();
        Gui.say(p, moved > 0 ? "§a" + DonutMod.fmt(moved) + " Stück zurückgenommen." : "§cDein Inventar ist voll.");
    }

    // ---------- Items einlegen ----------
    static final class Draft {
        long price = 0; boolean userSet = false;
    }

    static Draft depositFor(Offer o) {
        Draft d = new Draft();
        d.price = o.price;
        d.userSet = true;
        return d;
    }

    static ItemStack firstItem(SimpleContainer box) {
        for (int i = 0; i < 36; i++) if (!box.getItem(i).isEmpty()) return box.getItem(i);
        return ItemStack.EMPTY;
    }

    static void openDeposit(DonutMod m, ServerPlayer p, Draft d) {
        SimpleContainer box = new SimpleContainer(54);
        Runnable refresh = () -> renderDeposit(m, p, box, d);
        refresh.run();
        Set<Integer> special = new HashSet<>();
        for (int i = 36; i < 54; i++) special.add(i);
        p.openMenu(new SimpleMenuProvider((id, inv, pl) ->
                new Gui.Menu(id, inv, box, false, special,
                        (slot, sp) -> { clickDeposit(m, sp, box, d, slot); refresh.run(); },
                        refresh,
                        sp -> { for (int i = 0; i < 36; i++) { ItemStack st = box.getItem(i); if (!st.isEmpty()) { sp.getInventory().placeItemBackInInventory(st); box.setItem(i, ItemStack.EMPTY); } } }),
                Component.literal("Sell Order - Items einlegen")));
    }

    static void renderDeposit(DonutMod m, ServerPlayer p, SimpleContainer box, Draft d) {
        for (int i = 36; i < 54; i++) box.setItem(i, Gui.pane());
        ItemStack first = firstItem(box);
        Offer ex = first.isEmpty() ? null : find(m, p.getUUID(), first.copyWithCount(1));
        if (!first.isEmpty() && !d.userSet) {
            d.price = ex != null ? ex.price : Math.max(1, m.prices.unitPrice(DonutMod.toStack(first)));
        }
        long total = 0;
        if (!first.isEmpty())
            for (int i = 0; i < 36; i++) { ItemStack st = box.getItem(i); if (!st.isEmpty() && ItemStack.isSameItemSameComponents(st, first)) total += st.getCount(); }
        box.setItem(45, Gui.named(Items.ARROW, "§eZurück", "§7Items kommen zurück in dein Inventar."));
        box.setItem(46, Gui.named(Items.RED_STAINED_GLASS_PANE, "§cPreis ÷ 10"));
        box.setItem(47, Gui.named(Items.RED_STAINED_GLASS_PANE, "§cPreis -10 %"));
        box.setItem(48, Gui.named(Items.NAME_TAG, "§ePreis eintippen", "§7Klick, dann den Preis in den Chat", "§7(deine Items kommen zurück ins Inventar)"));
        box.setItem(49, Gui.named(Items.GOLD_INGOT, "§fPreis pro Stück: §a$" + DonutMod.fmt(d.price),
                first.isEmpty() ? "§7Lege oben Items ein." : "§7Zum Einlegen: §f" + DonutMod.fmt(total) + "x " + first.getHoverName().getString(),
                ex != null ? "§7Schon in deiner Sell Order: §f" + DonutMod.fmt(ex.amount) : "§7Neue Sell Order für dieses Item"));
        box.setItem(50, Gui.named(Items.CLOCK, "§eMarktpreis setzen", "§7Setzt den Preis auf den AH-Wert"));
        box.setItem(51, Gui.named(Items.LIME_STAINED_GLASS_PANE, "§aPreis +10 %"));
        box.setItem(52, Gui.named(Items.LIME_STAINED_GLASS_PANE, "§aPreis × 10"));
        box.setItem(53, Gui.named(Items.LIME_CONCRETE, "§aEinlegen bestätigen", "§7Legt alle gleichen Items oben in", "§7deine Sell Order. Andere Items", "§7bleiben liegen."));
    }

    static void clickDeposit(DonutMod m, ServerPlayer p, SimpleContainer box, Draft d, int slot) {
        if (slot < 45) return;
        ItemStack first = firstItem(box);
        long step = Math.max(1, d.price / 10);
        switch (slot) {
            case 45 -> { p.closeContainer(); openMain(m, p, ""); }
            case 46 -> { d.price = Math.max(1, d.price / 10); d.userSet = true; }
            case 47 -> { d.price = Math.max(1, d.price - step); d.userSet = true; }
            case 48 -> askDepositPrice(m, p, d);
            case 50 -> { if (!first.isEmpty()) { d.price = Math.max(1, m.prices.unitPrice(DonutMod.toStack(first))); d.userSet = true; } }
            case 51 -> { d.price = Math.min(MAX_PRICE, d.price + step); d.userSet = true; }
            case 52 -> { d.price = Math.min(MAX_PRICE, Math.max(1, d.price) * 10); d.userSet = true; }
            case 53 -> confirmDeposit(m, p, box, d);
            default -> { }
        }
    }

    static void askDepositPrice(DonutMod m, ServerPlayer p, Draft d) {
        p.closeContainer();   // Items im Menue kommen automatisch zurueck
        Gui.say(p, "§eWie viel soll ein Stück kosten? Tippe z.B. 10k, 2.5m. 'abbrechen' behält den Preis.");
        Settings.AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) {
                long v = DonutMod.parseAmount(q);
                if (v <= 0) Gui.say(p, "§cUngültiger Preis.");
                else { d.price = Math.min(MAX_PRICE, v); d.userSet = true; }
            }
            openDeposit(m, p, d);
        });
    }

    static void confirmDeposit(DonutMod m, ServerPlayer p, SimpleContainer box, Draft d) {
        ItemStack first = firstItem(box);
        if (first.isEmpty()) { Gui.say(p, "§cLege zuerst Items oben ein."); return; }
        ItemStack proto = first.copyWithCount(1);
        if (m.encodeStack(proto) == null) { Gui.say(p, "§cDieses Item kann nicht eingelegt werden."); return; }
        long total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = box.getItem(i);
            if (!st.isEmpty() && ItemStack.isSameItemSameComponents(st, proto)) { total += st.getCount(); box.setItem(i, ItemStack.EMPTY); }
        }
        if (total <= 0) return;
        long price = Math.max(1, Math.min(MAX_PRICE, d.price));
        addToOffer(m, p, proto, total, price);
        d.userSet = false;
    }
}
