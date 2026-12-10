package de.donutmod.core;

import java.util.HashMap;
import java.util.Map;

/** Feste Preise. /sell hat KEINEN Meta-Faktor, Haltbarkeit ist egal. */
public class PriceBook {
    private final Map<String, Long> base = new HashMap<>();
    private final Map<String, Long> enchantValue = new HashMap<>();
    private final Map<String, Double> factor = new HashMap<>();
    public long defaultBase = 100;
    public long defaultEnchantPerLevel = 5_000;
    /** Globaler Preisfaktor für alle Items (1.25 = 25 % teurer). */
    public double priceMultiplier = 1.25;

    /** Anteil des Marktpreises, den /sell (und Bot-Orders) zahlen. Markt (Auktionshaus) = voller Preis. */
    public double sellFactor = 1.0;

    /** Handelsmenge je Item: positiv = gekauft, negativ = verkauft. Erst ab {@link #volumeThreshold} Items aendert sich der Preis. */
    private final Map<String, Double> volume = new HashMap<>();
    /** So viele Items muessen gehandelt werden, bevor sich der Preis ueberhaupt bewegt. */
    public long volumeThreshold = 100_000;
    /** Groesste Preisaenderung durch Handel (0.15 = maximal +-15 %). */
    public double maxShift = 0.15;
    /** Preisaenderung pro Item ueber der Schwelle (1e-7 -> 1 Mio. Items extra = 10 %). */
    public double shiftPerItem = 1.0e-7;

    /** Handel melden: items > 0 = gekauft (teurer), items < 0 = verkauft (guenstiger). */
    public void trade(String id, double items) {
        volume.merge(id, items, Double::sum);
        refresh(id);
    }

    private void refresh(String id) {
        double v = volume.getOrDefault(id, 0.0);
        double excess = Math.abs(v) - volumeThreshold;
        if (excess <= 0) { factor.remove(id); return; }
        double shift = Math.min(maxShift, excess * shiftPerItem);
        factor.put(id, v > 0 ? 1.0 + shift : 1.0 - shift);
    }

    /** Die Handelsmenge klingt langsam ab (jede Minute aufrufen), dadurch pendelt sich der Preis wieder ein. */
    public void decay() {
        volume.replaceAll((k, v) -> v * 0.995);
        volume.values().removeIf(v -> Math.abs(v) < 1.0);
        for (String id : new java.util.ArrayList<>(factor.keySet())) refresh(id);
    }

    /** Basispreis eines Items (ohne Faktor/Multiplikator), so wie in der Preisliste. */
    public long baseOf(String id) { return base.getOrDefault(id, defaultBase); }

    public double factorOf(String id) { return factor.getOrDefault(id, 1.0); }

    public void setBase(String id, long price) { base.put(id, price); }
    public void setEnchantValue(String enchantId, long perLevel) { enchantValue.put(enchantId, perLevel); }

    /** Preis für EIN Item inkl. Verzauberungen. */
    public long unitPrice(String id, Map<String, Integer> enchants) {
        long raw = rawUnitPrice(id, enchants);
        return enchants.isEmpty() ? Math.max(raw, floors.getOrDefault(id, 0L)) : raw;
    }

    /** Preisuntergrenze aus offenen Spieler-Orders (wirkt nur auf Markt/AH, nicht auf /sell). */
    private final Map<String, Long> floors = new HashMap<>();
    public void setFloors(Map<String, Long> f) { floors.clear(); floors.putAll(f); }
    public long floorOf(String id) { return floors.getOrDefault(id, 0L); }

    /** Preis ohne Order-Untergrenze. */
    public long rawUnitPrice(String id, Map<String, Integer> enchants) {
        long p = base.getOrDefault(id, defaultBase);
        for (var e : enchants.entrySet())
            p += enchantValue.getOrDefault(e.getKey(), defaultEnchantPerLevel) * e.getValue();
        return Math.round(p * priceMultiplier * factor.getOrDefault(id, 1.0));
    }

    /** Preis, den /sell pro Item zahlt (Marktpreis * sellFactor). */
    public long sellUnitPrice(String id, Map<String, Integer> enchants) {
        return Math.max(1, Math.round(rawUnitPrice(id, enchants) * sellFactor));
    }
    public long sellUnitPrice(Stack s) { return sellUnitPrice(s.id(), s.enchants()); }
    public long sellStackPrice(Stack s) { return sellUnitPrice(s) * s.count(); }

    public long unitPrice(Stack s) { return unitPrice(s.id(), s.enchants()); }
    public long stackPrice(Stack s) { return unitPrice(s) * s.count(); }
}
