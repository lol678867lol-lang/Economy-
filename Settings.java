package de.donutmod.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import de.donutmod.core.AuctionHouse;
import de.donutmod.core.Orders;
import de.donutmod.core.Stack;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Einstellungen pro Welt (jede neue Welt startet mit den Grundwerten):
 * /settings (Spieler), /opsettings (OP), /bot, /fakebase, /sellmulti, /baltop, /shop.
 */
public final class Settings {
    private Settings() {}

    static final class Data {
        boolean bots = true;                 // Bot-Markt an/aus
        boolean fakeBases = true;            // neue Fake-Basen erzeugen an/aus
        long botAh = -1, botOrders = -1;     // -1 = automatisch (je nach RAM)
        boolean showAhPrice = true;          // AH-Preis in der Preis-Anzeige zeigen (OP-Einstellung)
        Set<String> noPriceBar = new HashSet<>();   // Spieler, die die Preis-Anzeige ausgeschaltet haben
        double shopRatio = 2.0;              // Shop-Preis = Marktpreis x shopRatio
        double floorCap = 5.0;               // offene Spieler-Orders heben den Marktpreis hoechstens auf das x-Fache
        boolean killMoney = false;           // Kill-Geld an/aus
        int killPercent = 10;                // so viel Prozent vom Geld des Opfers bekommt der Killer
        int gapTarget = 60;                  // so viele OP-Gap-Angebote (verzauberte goldene Aepfel) im AH
        long priceThreshold = 100_000;       // so viele Items muessen gehandelt werden, bis sich ein Preis bewegt
        double sellMulti = 1.0;              // Verkaufs-Multiplikator fuer alle
        Map<String, Double> playerMulti = new HashMap<>();   // zusaetzlich je Spieler (von OPs gesetzt)
        Set<String> nightVision = new HashSet<>();
        Set<String> noMobs = new HashSet<>();
        String serverName = "Best Server Economy";   // Titel der Anzeige rechts am Bildschirm (OP aenderbar)
        String boardFooter = "unser Server";         // Unterzeile der Anzeige (OP aenderbar)
    }

    static Data D = new Data();
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** Wartet auf die naechste Chat-Nachricht eines Spielers (Preis eintippen usw.). */
    static final Map<UUID, Consumer<String>> AWAIT = new HashMap<>();

    static Path file() { return DonutMod.worldDir().resolve("donutmod-settings.json"); }

    static void load() {
        D = new Data();
        AWAIT.clear();
        try {
            if (Files.exists(file())) {
                Data d = GSON.fromJson(Files.readString(file()), Data.class);
                if (d != null) {
                    if (d.playerMulti == null) d.playerMulti = new HashMap<>();
                    if (d.nightVision == null) d.nightVision = new HashSet<>();
                    if (d.noMobs == null) d.noMobs = new HashSet<>();
                    if (d.noPriceBar == null) d.noPriceBar = new HashSet<>();
                    D = d;
                }
            }
        } catch (Exception e) { System.err.println("[DonutMod] Einstellungen laden fehlgeschlagen: " + e); }
        if (DonutMod.INSTANCE != null) DonutMod.INSTANCE.prices.volumeThreshold = D.priceThreshold;
    }

    static void save() {
        try { DonutMod.writeSafe(file(), GSON.toJson(D)); }
        catch (Exception e) { System.err.println("[DonutMod] Einstellungen speichern fehlgeschlagen: " + e); }
    }

    /** Verkaufs-Multiplikator eines Spielers: Server-Wert mal persoenlicher Wert. */
    static double sellMulti(UUID u) {
        Double p = u == null ? null : D.playerMulti.get(u.toString());
        return D.sellMulti * (p == null ? 1.0 : p);
    }

    static String onOff(boolean b) { return b ? "§aAN" : "§cAUS"; }
    static String num(double d) { return String.format(Locale.ROOT, "%.2f", d); }

    // ---------- Menue-Grundgeruest ----------
    static final class Panel {
        final SimpleContainer box = new SimpleContainer(54);
        final Map<Integer, Runnable> acts = new HashMap<>();
        Consumer<Panel> layout;

        void put(int slot, ItemStack it, Runnable act) {
            box.setItem(slot, it);
            if (act != null) acts.put(slot, act);
        }

        void render() {
            acts.clear();
            for (int i = 0; i < 54; i++) box.setItem(i, Gui.pane());
            layout.accept(this);
        }

        void open(ServerPlayer p, String title) {
            render();
            p.openMenu(new SimpleMenuProvider((id, inv, pl) ->
                    new Gui.Menu(id, inv, box, true, Set.<Integer>of(), (slot, sp) -> {
                        Runnable a = acts.get(slot);
                        if (a != null) a.run();
                        render();
                    }, null, null),
                    Component.literal(title)));
        }
    }

    // ---------- Events ----------
    static void register(DonutMod m) {
        CommandRegistrationCallback.EVENT.register((d, ctx, env) -> registerCommands(m, d));
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // Preis-Anzeige: wer ein Item in der Hand haelt, sieht Sell- (und optional AH-)Preis in der Aktionsleiste
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 10 != 0) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) heldPrice(m, p);
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 100 != 0 || D.nightVision.isEmpty()) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers())
                if (D.nightVision.contains(p.getUUID().toString())) applyNight(p);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (D.nightVision.contains(handler.getPlayer().getUUID().toString())) applyNight(handler.getPlayer());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> AWAIT.remove(handler.getPlayer().getUUID()));

        // Spieler mit "Monster-Spawns verhindern": Monster in 48 Bloecken Umkreis werden sofort entfernt
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (D.noMobs.isEmpty() || entity.getType().getCategory() != MobCategory.MONSTER) return;
            if (entity.getType() == EntityType.ENDER_DRAGON || entity.getType() == EntityType.WITHER) return;
            if (entity instanceof Mob mob && (mob.isPersistenceRequired() || mob.hasCustomName())) return;
            for (ServerPlayer p : world.players())
                if (D.noMobs.contains(p.getUUID().toString()) && p.distanceToSqr(entity) < 48.0 * 48.0) { entity.discard(); return; }
        });

        // Chat-Eingaben fuer die Menues (Preis tippen usw.)
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) -> {
            Consumer<String> c = AWAIT.remove(sender.getUUID());
            if (c == null) return true;
            String q = message.signedContent().trim();
            m.srv.execute(() -> c.accept(q));
            return false;
        });
    }

    static final Map<UUID, String> LAST_HELD = new HashMap<>();

    static void heldPrice(DonutMod m, ServerPlayer p) {
        ItemStack h = p.getMainHandItem();
        UUID u = p.getUUID();
        if (h.isEmpty() || D.noPriceBar.contains(u.toString())) { LAST_HELD.remove(u); return; }
        Stack s = DonutMod.toStack(h);
        String key = s.id() + s.enchants() + "x" + h.getCount() + D.showAhPrice;
        if (key.equals(LAST_HELD.get(u))) return;
        LAST_HELD.put(u, key);
        long sell = m.prices.sellUnitPrice(s.id(), s.enchants());
        String msg = "§aSell: $" + DonutMod.fmt(sell) + (h.getCount() > 1 ? " §7(x" + h.getCount() + ": $" + DonutMod.fmt(sell * h.getCount()) + ")" : "");
        if (D.showAhPrice) {
            long ah = m.prices.unitPrice(s.id(), s.enchants());
            msg += " §8| §6AH: $" + DonutMod.fmt(ah) + (h.getCount() > 1 ? " §7(x" + h.getCount() + ": $" + DonutMod.fmt(ah * h.getCount()) + ")" : "");
        }
        p.sendSystemMessage(Gui.t(msg), true);
    }

    static void applyNight(ServerPlayer p) {
        p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 600, 0, true, false, false));
    }

    // ---------- /settings (Spieler) ----------
    static void openSettings(DonutMod m, ServerPlayer p) {
        Panel pn = new Panel();
        pn.layout = x -> {
            String u = p.getUUID().toString();
            boolean nv = D.nightVision.contains(u), nm = D.noMobs.contains(u);
            x.put(11, Gui.named(Items.ENDER_EYE, "§bNachtsicht: " + onOff(nv), "§7Du siehst im Dunkeln wie am Tag.", "", "§eKlick: umschalten"), () -> {
                if (D.nightVision.remove(u)) p.removeEffect(MobEffects.NIGHT_VISION);
                else { D.nightVision.add(u); applyNight(p); }
                save();
            });
            x.put(13, Gui.named(Items.ZOMBIE_HEAD, "§aMonster-Spawns verhindern: " + onOff(nm),
                    "§7Monster im Umkreis von 48 Blöcken um dich", "§7verschwinden sofort (auch in Mob-Farmen!).", "", "§eKlick: umschalten"), () -> {
                if (!D.noMobs.remove(u)) D.noMobs.add(u);
                save();
            });
            boolean pb = !D.noPriceBar.contains(u);
            x.put(22, Gui.named(Items.GOLD_NUGGET, "§6Preis-Anzeige: " + onOff(pb), "§7Zeigt beim Halten eines Items den", "§7Sell-Preis" + (D.showAhPrice ? " und den AH-Preis" : "") + " über der Hotbar.", "", "§eKlick: umschalten"), () -> {
                if (!D.noPriceBar.remove(u)) D.noPriceBar.add(u);
                LAST_HELD.remove(p.getUUID());
                save();
            });
            x.put(15, Gui.named(Items.EMERALD, "§6Sell-Multiplikator: §a" + num(sellMulti(p.getUUID())) + "x",
                    "§7Mehr Infos: §f/sellmulti"), null);
        };
        pn.open(p, "Einstellungen");
    }

    // ---------- /opsettings ----------
    static void openOp(DonutMod m, ServerPlayer p) {
        Panel pn = new Panel();
        pn.layout = x -> {
            x.put(10, Gui.named(Items.LEVER, "§eBots: " + onOff(D.bots), "§7Bot-Angebote, Bot-Orders, Bot-Käufe", "§7und Lieferungen an/aus.",
                    "§7Aus = alles Bot-Zeug wird sofort gelöscht.", "", "§eKlick: umschalten"), () -> setBots(m, !D.bots));
            x.put(12, Gui.named(Items.DEEPSLATE_BRICKS, "§eFake-Basen: " + onOff(D.fakeBases), "§7Neue Basen unter der Erde werden",
                    "§7nur gebaut, wenn das AN ist.", "", "§eKlick: umschalten"), () -> { D.fakeBases = !D.fakeBases; save(); });
            x.put(14, Gui.named(Items.GOLD_INGOT, "§6Preisliste", "§7Alle Items mit Preisen ansehen und ändern"), () -> openPrices(m, p, ""));
            x.put(16, Gui.named(Items.EMERALD, "§a/shop bearbeiten", "§7Kategorien, Items und Preise des Shops"), () -> Shop.openEditor(m, p));
            x.put(11, Gui.named(Items.DIAMOND_SWORD, "§eKill-Geld: " + onOff(D.killMoney), "§7Der Killer bekommt " + D.killPercent + " % vom Geld", "§7des getöteten Spielers.",
                    "§7(Gleiches Opfer: 5 Minuten Pause)", "", "§eKlick: umschalten"), () -> { D.killMoney = !D.killMoney; save(); });
            x.put(13, Gui.named(Items.PAPER, "§eKill-Geld Prozent: §f" + D.killPercent + " %", "", "§eKlick: +5  |  Shift-Klick: -5"), () -> {
                D.killPercent = Math.max(1, Math.min(100, D.killPercent + (Gui.SHIFT ? -5 : 5)));
                save();
            });
            x.put(15, Gui.named(Items.EMERALD_BLOCK, "§aShop-Preis = " + num(D.shopRatio) + "x Marktpreis", "§7Wenn du im /shop einen Preis setzt, richtet", "§7sich der Grundpreis danach (Shop ÷ dieser Wert).", "", "§eKlick: +0.25  |  Shift-Klick: -0.25"), () -> {
                D.shopRatio = Math.max(0.25, Math.round((D.shopRatio + (Gui.SHIFT ? -0.25 : 0.25)) * 100.0) / 100.0);
                save();
            });
            x.put(17, Gui.named(Items.GOLD_NUGGET, "§6AH-Preis in der Preis-Anzeige: " + onOff(D.showAhPrice), "§7Ob Spieler beim Halten eines Items", "§7auch den AH-Preis sehen.", "", "§eKlick: umschalten"), () -> {
                D.showAhPrice = !D.showAhPrice;
                LAST_HELD.clear();
                save();
            });
            x.put(18, Gui.named(Items.ENCHANTED_GOLDEN_APPLE, "§6OP-Gaps im AH: §f" + D.gapTarget, "§7So viele Angebote mit verzauberten goldenen",
                    "§7Äpfeln hält der Markt mindestens bereit.", "", "§eKlick: +10  |  Shift-Klick: -10"), () -> {
                D.gapTarget = Math.max(0, Math.min(5000, D.gapTarget + (Gui.SHIFT ? -10 : 10)));
                save();
                if (m.market != null) m.market.ensureGaps();
            });
            x.put(3, Gui.named(Items.OAK_SIGN, "§eServer-Name: §f" + D.serverName, "§7Titel der Anzeige rechts am Bildschirm.", "§7Farben mit & möglich, z.B. &6Gold.", "", "§eKlick, dann neuen Namen in den Chat"), () -> askText(m, p, true));
            x.put(5, Gui.named(Items.NAME_TAG, "§eUnterzeile: §f" + D.boardFooter, "§7Kleiner Text unter dem Geld in der Anzeige.", "", "§eKlick, dann neuen Text in den Chat"), () -> askText(m, p, false));
            x.put(8, Gui.named(Items.TNT, "§cAlles auf Grundwerte", "§7Setzt Einstellungen, Preise und Shop", "§7dieser Welt zurück.", "", "§eKlick, dann 'ja' im Chat"), () -> askReset(m, p));

            // Sell-Multiplikator (Zeile 2)
            double[] ms = {-1.0, -0.1, 0.1, 1.0};
            int[] mslots = {19, 20, 24, 25};
            for (int i = 0; i < 4; i++) {
                double dl = ms[i];
                x.put(mslots[i], Gui.named(dl < 0 ? Items.RED_CONCRETE : Items.LIME_CONCRETE, (dl < 0 ? "§c" : "§a") + (dl > 0 ? "+" : "") + num(dl)), () -> {
                    D.sellMulti = Math.max(0.1, Math.min(100.0, Math.round((D.sellMulti + dl) * 10.0) / 10.0));
                    save();
                });
            }
            x.put(22, Gui.named(Items.EXPERIENCE_BOTTLE, "§aSell-Multiplikator (alle): §f" + num(D.sellMulti) + "x",
                    "§7Wirkt auf /sell und Spawner-Verkauf.", "§7Pro Spieler: §f/sellmulti set <Spieler> <Wert>"), null);
            x.put(26, Gui.named(Items.BARRIER, "§7Zurück auf 1.0x"), () -> { D.sellMulti = 1.0; save(); });

            botRow(m, x, 27, true);
            botRow(m, x, 36, false);

            // Preis-Schwelle (Zeile 5)
            long[] ts = {-50_000, -10_000, 10_000, 50_000};
            int[] tslots = {46, 47, 51, 52};
            for (int i = 0; i < 4; i++) {
                long dl = ts[i];
                x.put(tslots[i], Gui.named(dl < 0 ? Items.RED_CONCRETE : Items.LIME_CONCRETE, (dl < 0 ? "§c-" : "§a+") + DonutMod.fmtShort(Math.abs(dl))), () -> {
                    D.priceThreshold = Math.max(10_000L, Math.min(10_000_000L, D.priceThreshold + dl));
                    m.prices.volumeThreshold = D.priceThreshold;
                    save();
                });
            }
            x.put(49, Gui.named(Items.CLOCK, "§ePreis-Schwelle: §f" + DonutMod.fmt(D.priceThreshold) + " Items",
                    "§7So viele Items eines Typs müssen gehandelt", "§7werden, bevor sich sein Preis leicht bewegt", "§7(max. ±15 %, klingt wieder ab)."), null);
            x.put(53, Gui.named(Items.BARRIER, "§7Zurück auf 100k"), () -> { D.priceThreshold = 100_000; m.prices.volumeThreshold = D.priceThreshold; save(); });
        };
        pn.open(p, "OP-Einstellungen");
    }

    static void askText(DonutMod m, ServerPlayer p, boolean title) {
        p.closeContainer();
        Gui.say(p, "§eTippe " + (title ? "den neuen Server-Namen (z.B. Best Server Economy)" : "den neuen Text der Unterzeile")
                + " in den Chat. Farben mit &, z.B. &6Gold. 'abbrechen' bricht ab.");
        AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) {
                String v = q.trim().replace('&', '§');
                if (v.isEmpty() || v.length() > 40) Gui.say(p, "§cUngültig: 1 bis 40 Zeichen.");
                else {
                    if (title) D.serverName = v; else D.boardFooter = v;
                    save();
                    m.refreshBoards();
                    Gui.say(p, "§aGespeichert: §f" + v);
                }
            }
            openOp(m, p);
        });
    }

    static void botRow(DonutMod m, Panel x, int start, boolean ah) {
        long auto = ah ? m.market.autoAh : m.market.autoOrders;
        boolean fixed = ah ? D.botAh >= 0 : D.botOrders >= 0;
        long cur = fixed ? (ah ? D.botAh : D.botOrders) : auto;
        long[] steps = {-100_000, -10_000, 10_000, 100_000};
        int[] slots = {start + 1, start + 2, start + 6, start + 7};
        for (int i = 0; i < 4; i++) {
            long dl = steps[i];
            x.put(slots[i], Gui.named(dl < 0 ? Items.RED_CONCRETE : Items.LIME_CONCRETE, (dl < 0 ? "§c-" : "§a+") + DonutMod.fmtShort(Math.abs(dl))),
                    () -> setBotTarget(m, ah, Math.max(0, cur + dl)));
        }
        x.put(start + 4, Gui.named(ah ? Items.CHEST : Items.WRITABLE_BOOK,
                "§e" + (ah ? "Bot-Angebote im AH" : "Bot-Orders") + ": §f" + DonutMod.fmt(cur) + (fixed ? "" : " §7(Auto)"),
                "§7Aktuell vorhanden (gesamt): §f" + DonutMod.fmt(ah ? m.ah.size() : m.orders.size()), "§7Maximal 5.000.000 (braucht viel RAM!)"), null);
        x.put(start + 8, Gui.named(Items.BARRIER, "§7Automatisch (nach RAM)"), () -> setBotTarget(m, ah, -1));
    }

    static void setBotTarget(DonutMod m, boolean ah, long value) {
        long v = value < 0 ? -1 : Math.min(5_000_000L, value);
        if (ah) D.botAh = v; else D.botOrders = v;
        m.market.applyTargets();
        save();
    }

    static void setBots(DonutMod m, boolean on) {
        D.bots = on;
        save();
        if (!on) m.clearBots();
        else {
            m.seedCustom();
            if (m.market != null) { m.market.applyTargets(); m.market.ensureCustomOrders(); m.market.ensureGaps(); }
        }
    }

    static void askReset(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§cWirklich ALLE Einstellungen, Preis-Änderungen und den Shop dieser Welt auf die Grundwerte setzen? Tippe 'ja' (alles andere bricht ab).");
        AWAIT.put(p.getUUID(), q -> {
            if (q.equalsIgnoreCase("ja")) { resetAll(m); Gui.say(p, "§aAlles auf Grundwerte gesetzt."); }
            openOp(m, p);
        });
    }

    /** Alles dieser Welt auf die Grundwerte (so wie in einer neuen Welt). */
    static void resetAll(DonutMod m) {
        boolean wasBots = D.bots;
        PriceFile.clearOverrides();
        D = new Data();
        m.prices.volumeThreshold = D.priceThreshold;
        for (Object[] row : DonutMod.KNOWN) m.prices.setBase("minecraft:" + row[0], ((Number) row[1]).longValue());
        PriceFile.loadInto(m.prices);
        Custom.registerPrices(m.prices);
        Shop.seed(m);
        for (ServerPlayer sp : m.srv.getPlayerList().getPlayers()) sp.removeEffect(MobEffects.NIGHT_VISION);
        if (m.market != null) m.market.applyTargets();
        if (!wasBots) {
            m.seedCustom();
            if (m.market != null) m.market.ensureCustomOrders();
        }
        save();
    }

    // ---------- Preisliste ----------
    static void openPrices(DonutMod m, ServerPlayer p, String query) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        List<String> ids = new ArrayList<>();
        for (Item it : m.pool) {
            String id = m.idOf(it);
            if (q.isEmpty() || Gui.matches(q, id, Map.of(), it)) ids.add(id);
        }
        Collections.sort(ids);
        Gui.ListGui<String> g = new Gui.ListGui<>(m, p, q.isEmpty() ? "Preisliste" : "Preisliste: " + q,
                () -> ids,
                id -> Gui.withLore(m.buildStack(id, Map.of(), 1),
                        "§7Basispreis: §a$" + DonutMod.fmt(m.prices.baseOf(id)),
                        "§7AH-Preis jetzt: §6$" + DonutMod.fmt(m.prices.unitPrice(id, Map.of())),
                        "§7/sell zahlt: §a$" + DonutMod.fmt(m.prices.sellUnitPrice(id, Map.of())),
                        "", "§eKlick: Basispreis ändern"),
                (id, pl) -> askPrice(m, pl, id, q));
        g.extra(47, () -> Gui.named(Items.NAME_TAG, "§eSuche", "§7Klick, dann Item im Chat eintippen"), () -> askSearch(m, p));
        g.extra(48, () -> Gui.named(Items.ARROW, "§eZurück"), () -> openOp(m, p));
        g.extra(50, () -> q.isEmpty() ? Gui.pane() : Gui.named(Items.BARRIER, "§cSuche löschen: §f" + q), () -> openPrices(m, p, ""));
        g.open();
    }

    static void askPrice(DonutMod m, ServerPlayer p, String id, String query) {
        p.closeContainer();
        Gui.say(p, "§eNeuer Basispreis für §f" + id + " §e(jetzt $" + DonutMod.fmt(m.prices.baseOf(id)) + "). Beispiele: 5000, 2.5k, 1m. 'abbrechen' bricht ab.");
        AWAIT.put(p.getUUID(), q -> {
            if (!q.equalsIgnoreCase("abbrechen")) {
                long v = DonutMod.parseAmount(q);
                if (v <= 0) Gui.say(p, "§cUngültiger Preis.");
                else {
                    m.prices.setBase(id, v);
                    PriceFile.set(id, v);
                    m.market.repriceItem(id);
                    Shop.syncFromBase(m, id);
                    Gui.say(p, "§aPreis gesetzt: " + id + " = $" + DonutMod.fmt(v) + " §7(AH, Orders und Shop ziehen nach)");
                }
            }
            openPrices(m, p, query);
        });
    }

    static void askSearch(DonutMod m, ServerPlayer p) {
        p.closeContainer();
        Gui.say(p, "§eTippe den Namen des Items in den Chat (z.B. diamond). 'abbrechen' bricht ab.");
        AWAIT.put(p.getUUID(), q -> openPrices(m, p, q.equalsIgnoreCase("abbrechen") ? "" : q));
    }

    // ---------- Befehle ----------
    static String resolveItem(String raw) {
        String id = raw.toLowerCase(Locale.ROOT);
        if (!id.contains(":")) id = "minecraft:" + id;
        return DonutMod.ITEM_BY_ID.containsKey(id) ? id : null;
    }

    static SuggestionProvider<CommandSourceStack> itemSuggest(DonutMod m) {
        return (ctx, sb) -> {
            List<String> l = new ArrayList<>();
            for (Item it : m.pool) { String id = m.idOf(it); l.add(id.startsWith("minecraft:") ? id.substring(10) : id); }
            return SharedSuggestionProvider.suggest(l, sb);
        };
    }

    static void registerCommands(DonutMod m, CommandDispatcher<CommandSourceStack> d) {
        var gm = d.getRoot().getChild("gamemode");
        Predicate<CommandSourceStack> isOp = gm != null ? gm.getRequirement() : (src -> false);

        d.register(Commands.literal("settings").executes(c -> { openSettings(m, c.getSource().getPlayerOrException()); return 1; }));
        d.register(Commands.literal("opsettings").requires(isOp).executes(c -> { openOp(m, c.getSource().getPlayerOrException()); return 1; }));
        d.register(Commands.literal("shop")
                .executes(c -> { Shop.openShop(m, c.getSource().getPlayerOrException()); return 1; })
                .then(Commands.literal("create").requires(isOp).executes(c -> { Shop.openEditor(m, c.getSource().getPlayerOrException()); return 1; })));

        // /fakebase on|off|spawn farm|stash|bigstash
        d.register(Commands.literal("fakebase").requires(isOp)
                .executes(c -> DonutMod.msg(c, "§6Fake-Basen: " + onOff(D.fakeBases) + " §7(/fakebase on|off|spawn farm|stash|bigstash)"))
                .then(Commands.literal("on").executes(c -> { D.fakeBases = true; save(); return DonutMod.msg(c, "§aFake-Basen: AN"); }))
                .then(Commands.literal("off").executes(c -> { D.fakeBases = false; save(); return DonutMod.msg(c, "§cFake-Basen: AUS (es werden keine neuen gebaut)"); }))
                .then(Commands.literal("spawn")
                        .then(Commands.literal("farm").executes(c -> spawnBase(m, c, "farm")))
                        .then(Commands.literal("stash").executes(c -> spawnBase(m, c, "stash")))
                        .then(Commands.literal("bigstash").executes(c -> spawnBase(m, c, "bigstash")))));

        // /bot on|off|create order|create ah
        d.register(Commands.literal("bot").requires(isOp)
                .executes(c -> botStatus(m, c))
                .then(Commands.literal("on").executes(c -> { setBots(m, true); return DonutMod.msg(c, "§aBots: AN §7(der Markt füllt sich in den nächsten Minuten)"); }))
                .then(Commands.literal("off").executes(c -> { setBots(m, false); return DonutMod.msg(c, "§cBots: AUS §7- alle Bot-Angebote und Bot-Orders wurden entfernt."); }))
                .then(Commands.literal("create")
                        .then(Commands.literal("order")
                                .then(Commands.argument("item", StringArgumentType.word()).suggests(itemSuggest(m))
                                        .then(Commands.argument("preis", StringArgumentType.word())
                                                .then(Commands.argument("anzahl", StringArgumentType.word()).executes(c -> createBotOrder(m, c))))))
                        .then(Commands.literal("ah")
                                .then(Commands.argument("item", StringArgumentType.word()).suggests(itemSuggest(m))
                                        .then(Commands.argument("preis", StringArgumentType.word()).executes(c -> createBotAh(m, c)))))));

        // /sellmulti, /sellmulti global <wert>, /sellmulti set <spieler> <wert>
        d.register(Commands.literal("sellmulti")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    Double pm = D.playerMulti.get(p.getUUID().toString());
                    return DonutMod.msg(c, "§6Dein Sell-Multiplikator\n§7Server: §f" + num(D.sellMulti) + "x\n§7Persönlich: §f" + num(pm == null ? 1.0 : pm)
                            + "x\n§7Gesamt: §a" + num(sellMulti(p.getUUID())) + "x\n§7Gilt für /sell und den Spawner-Verkauf.");
                })
                .then(Commands.literal("global").requires(isOp)
                        .then(Commands.argument("wert", DoubleArgumentType.doubleArg(0.1, 100.0)).executes(c -> {
                            D.sellMulti = DoubleArgumentType.getDouble(c, "wert");
                            save();
                            return DonutMod.msg(c, "§aServer-Sell-Multiplikator: " + num(D.sellMulti) + "x");
                        })))
                .then(Commands.literal("set").requires(isOp)
                        .then(Commands.argument("spieler", StringArgumentType.word())
                                .suggests((ctx, sb) -> SharedSuggestionProvider.suggest(m.names.values(), sb))
                                .then(Commands.argument("wert", DoubleArgumentType.doubleArg(0.1, 100.0)).executes(c -> {
                                    String n = StringArgumentType.getString(c, "spieler");
                                    UUID u = m.uuidOfName(n);
                                    if (u == null) return DonutMod.msg(c, "§cSpieler unbekannt: " + n);
                                    double v = DoubleArgumentType.getDouble(c, "wert");
                                    if (v == 1.0) D.playerMulti.remove(u.toString()); else D.playerMulti.put(u.toString(), v);
                                    save();
                                    return DonutMod.msg(c, "§a" + m.playerName(u) + ": persönlicher Multiplikator " + num(v) + "x (gesamt " + num(sellMulti(u)) + "x)");
                                })))));

        // /killmoney [on|off|<prozent>]
        d.register(Commands.literal("killmoney").requires(isOp)
                .executes(c -> DonutMod.msg(c, "§6Kill-Geld: " + onOff(D.killMoney) + " §7(" + D.killPercent + " %) - /killmoney on|off|<Prozent>"))
                .then(Commands.literal("on").executes(c -> { D.killMoney = true; save(); return DonutMod.msg(c, "§aKill-Geld: AN (" + D.killPercent + " %)"); }))
                .then(Commands.literal("off").executes(c -> { D.killMoney = false; save(); return DonutMod.msg(c, "§cKill-Geld: AUS"); }))
                .then(Commands.argument("prozent", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 100)).executes(c -> {
                    D.killPercent = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "prozent");
                    save();
                    return DonutMod.msg(c, "§aKill-Geld: " + D.killPercent + " % (" + onOff(D.killMoney) + "§a)");
                })));

        // /baltop
        d.register(Commands.literal("baltop").executes(c -> {
            List<Map.Entry<UUID, Long>> l = new ArrayList<>(m.eco.snapshot().entrySet());
            l.removeIf(e -> e.getValue() <= 0);
            l.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
            StringBuilder sb = new StringBuilder("§6§lTop 10 Kontostände");
            for (int i = 0; i < Math.min(10, l.size()); i++) {
                Map.Entry<UUID, Long> e = l.get(i);
                sb.append("\n§e").append(i + 1).append(". §f").append(m.playerName(e.getKey()))
                        .append(" §7- §a$").append(DonutMod.fmtShort(e.getValue())).append(" §8($").append(DonutMod.fmt(e.getValue())).append(")");
            }
            if (l.isEmpty()) sb.append("\n§7Noch niemand hat Geld.");
            if (c.getSource().getEntity() instanceof ServerPlayer p) {
                int rank = 0;
                for (int i = 0; i < l.size(); i++) if (l.get(i).getKey().equals(p.getUUID())) { rank = i + 1; break; }
                if (rank > 0) sb.append("\n§7Dein Platz: §e#").append(rank);
            }
            return DonutMod.msg(c, sb.toString());
        }));
    }

    static int spawnBase(DonutMod m, CommandContext<CommandSourceStack> c, String kind) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (m.enchList.isEmpty()) return DonutMod.msg(c, "§cDer Server ist noch nicht fertig geladen.");
        int[] pos;
        try { pos = Bases.spawnAt(m, p, kind); }
        catch (Exception e) { return DonutMod.msg(c, "§cBasis konnte nicht gebaut werden: " + e); }
        return DonutMod.msg(c, "§aBasis (" + kind + ") gebaut bei §f" + pos[0] + " " + pos[1] + " " + pos[2] + " §7(unter dir, ein Stück weg)");
    }

    static int botStatus(DonutMod m, CommandContext<CommandSourceStack> c) {
        int pa = 0, po = 0;
        for (AuctionHouse.Listing l : m.ah.all()) if (l.seller == null && l.pinned) pa++;
        for (Orders.Order o : m.orders.all()) if (o.owner == null && o.pinned) po++;
        return DonutMod.msg(c, "§6Bots: " + onOff(D.bots) + "\n§7AH-Angebote gesamt: §f" + DonutMod.fmt(m.ah.size()) + " §7(Ziel " + DonutMod.fmt(m.market.minAh)
                + ")\n§7Orders gesamt: §f" + DonutMod.fmt(m.orders.size()) + " §7(Ziel " + DonutMod.fmt(m.market.minOrders)
                + ")\n§7Feste Bot-Einträge (/bot create): §f" + pa + " AH, " + po + " Orders");
    }

    static int createBotOrder(DonutMod m, CommandContext<CommandSourceStack> c) {
        if (!D.bots) return DonutMod.msg(c, "§cBots sind aus. Erst /bot on.");
        String id = resolveItem(StringArgumentType.getString(c, "item"));
        if (id == null) return DonutMod.msg(c, "§cItem unbekannt: " + StringArgumentType.getString(c, "item"));
        long ppi = DonutMod.parseAmount(StringArgumentType.getString(c, "preis"));
        long am = DonutMod.parseAmount(StringArgumentType.getString(c, "anzahl"));
        if (ppi <= 0) return DonutMod.msg(c, "§cUngültiger Preis. Beispiele: 500, 1.5k, 2m");
        if (am <= 0 || am > 1_000_000_000L) return DonutMod.msg(c, "§cUngültige Anzahl (1 bis 1b).");
        Orders.Order o = m.orders.botOrderFixed(id, Map.of(), (int) am, ppi);
        m.market.orderCount.merge(id, 1, Integer::sum);
        m.market.clearCaches();
        return DonutMod.msg(c, "§aBot-Order #" + o.id + ": " + DonutMod.fmt(am) + "x " + id + " für je $" + DonutMod.fmt(ppi));
    }

    static int createBotAh(DonutMod m, CommandContext<CommandSourceStack> c) {
        if (!D.bots) return DonutMod.msg(c, "§cBots sind aus. Erst /bot on.");
        String id = resolveItem(StringArgumentType.getString(c, "item"));
        if (id == null) return DonutMod.msg(c, "§cItem unbekannt: " + StringArgumentType.getString(c, "item"));
        long price = DonutMod.parseAmount(StringArgumentType.getString(c, "preis"));
        if (price <= 0) return DonutMod.msg(c, "§cUngültiger Preis. Beispiele: 500, 1.5k, 2m");
        AuctionHouse.Listing l = m.ah.botListFixed(new Stack(id, 1, Map.of()), price);
        m.market.ahCount.merge(id, 1, Integer::sum);
        m.market.clearCaches();
        return DonutMod.msg(c, "§aBot-Angebot #" + l.id + ": 1x " + id + " für $" + DonutMod.fmt(price));
    }
}
