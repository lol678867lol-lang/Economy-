package de.donutmod.core;

import java.util.*;

public class AuctionHouse {
    public static final class Listing {
        public final int id; public final UUID seller; // null -> Bot
        public final Stack stack; public long price;
        public boolean pinned;    // von einem OP per /bot create angelegt: wird nicht zufaellig entfernt
        public boolean removed;   // schneller "gibt es noch"-Check statt Listensuche
        Listing(int id, UUID seller, Stack stack, long price) { this.id = id; this.seller = seller; this.stack = stack; this.price = price; }
    }

    private final PriceBook prices; private final MetaManager meta; private final Economy eco;
    private final List<Listing> listings = new ArrayList<>();
    private final List<Listing> playerListings = new ArrayList<>();
    private int nextId = 1;

    public AuctionHouse(PriceBook p, MetaManager m, Economy e) { prices = p; meta = m; eco = e; }
    public List<Listing> all() { return Collections.unmodifiableList(listings); }

    public Listing list(UUID seller, Stack s, long price) {
        Listing l = new Listing(nextId++, seller, s, price);
        listings.add(l);
        if (seller != null) playerListings.add(l);
        return l;
    }

    public Listing botList(Stack s, Random rnd) {
        double f = 0.6 + rnd.nextDouble() * 0.7;
        f *= 1.0 + meta.bonus(s.id());
        return list(null, s, Math.round(prices.stackPrice(s) * f));
    }

    /** Kaufchance pro Zyklus: günstig = hoch, teuer = fast 0, Meta = Boost. */
    public double buyChance(Listing l) {
        double market = prices.stackPrice(l.stack);
        double ratio = l.price / Math.max(1.0, market);
        double bonus = meta.bonus(l.stack.id());
        double demand = 1.0 + 2.0 * bonus;   // mehr Nachfrage bei Meta
        ratio /= 1.0 + bonus;                // Meta-Items vertragen höhere Preise
        return Math.min(0.9, 0.05 * demand * Math.pow(1.0 / ratio, 4));
    }

    public int size() { return listings.size(); }

    /**
     * Chance pro Minute, dass Bots ein Spieler-Angebot kaufen. Zum Marktwert: ca. 13 % -> im Schnitt nach 5-10 Minuten.
     * Guenstiger = schneller, teurer = deutlich langsamer.
     */
    private double playerChance(Listing l) {
        double market = prices.stackPrice(l.stack);
        double ratio = market / Math.max(1.0, (double) l.price);
        return Math.max(0.0, Math.min(0.9, 0.30 * ratio * ratio * ratio));
    }

    private boolean removeListing(Listing l) {
        l.removed = true;
        boolean r = listings.remove(l);
        if (l.seller != null) playerListings.remove(l);
        return r;
    }

    /** Bots kaufen nur Spieler-Angebote (schnell, auch bei Millionen Eintraegen); der Verkaeufer wird bezahlt. */
    public List<Listing> botBuyPlayerListings(Random rnd) {
        List<Listing> sold = new ArrayList<>();
        for (Listing l : new ArrayList<>(playerListings))
            if (rnd.nextDouble() < playerChance(l)) {
                eco.add(l.seller, l.price);
                removeListing(l);
                sold.add(l);
            }
        return sold;
    }

    /** Entfernt bis zu n zufaellige Bot-Angebote (Bots kaufen sie). */
    public List<Listing> removeRandomBots(int n, Random rnd) {
        List<Listing> out = new ArrayList<>();
        int tries = 0;
        while (out.size() < n && !listings.isEmpty() && tries++ < n * 20) {
            int i = rnd.nextInt(listings.size());
            Listing l = listings.get(i);
            if (l.seller == null && !l.pinned) { l.removed = true; listings.remove(i); out.add(l); }
        }
        return out;
    }

    /** Entfernt bis zu `limit` Bot-Angebote auf einmal (schnell, auch bei Millionen Eintraegen). */
    public List<Listing> removeBots(long limit, boolean includePinned) {
        List<Listing> removed = new ArrayList<>();
        if (limit <= 0) return removed;
        List<Listing> keep = new ArrayList<>(listings.size());
        for (Listing l : listings) {
            if (l.seller == null && (includePinned || !l.pinned) && removed.size() < limit) { l.removed = true; removed.add(l); }
            else keep.add(l);
        }
        if (!removed.isEmpty()) { listings.clear(); listings.addAll(keep); }
        return removed;
    }

    /** Bot-Angebot mit festem Preis (von einem OP angelegt). */
    public Listing botListFixed(Stack s, long price) {
        Listing l = list(null, s, price);
        l.pinned = true;
        return l;
    }

    /** Ein Bot-Kauf-Zyklus (alt, langsam bei vielen Eintraegen); Spieler-Angebote zahlen den Verkäufer aus. */
    public List<Listing> tickBotBuyers(Random rnd) {
        List<Listing> sold = new ArrayList<>();
        for (Listing l : new ArrayList<>(listings))
            if (rnd.nextDouble() < buyChance(l)) {
                if (l.seller != null) eco.add(l.seller, l.price);
                listings.remove(l);
                sold.add(l);
            }
        return sold;
    }

    /** Spieler kauft. */
    public boolean buy(UUID buyer, Listing l) {
        if (l.removed || !eco.take(buyer, l.price)) return false;
        if (l.seller != null) eco.add(l.seller, l.price);
        removeListing(l);
        return true;
    }
    /** Angebot zurueckziehen (Verkaeufer holt sein Item zurueck). */
    public boolean cancel(Listing l) { return removeListing(l); }
}
