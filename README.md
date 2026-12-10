# Best Server Economy – Update 1.2

## Neu in 1.2
- **`/worth` hat jetzt ein Menü** mit allen Items: Sell-Preis, AH-Preis (wenn vom Owner erlaubt), Stack-Preis und Nachfrage-Faktor.
  Suche per Klick (Name in den Chat tippen), Sortierung (Name / teuerste / günstigste), Item in der Hand wird unten angezeigt.
  `/worth <Name>` öffnet das Menü gleich mit dieser Suche, `/worth hand` zeigt den Wert des Items in der Hand wie früher im Chat.
- **Sell Orders:** im Verwalten-Menü gibt es jetzt "Hand-Item nachlegen" (gleiches Item zum gleichen Preis dazulegen, auch ohne
  das Einlege-Menü). Eine leer gewordene Sell Order zeigt nicht mehr alte Zahlen an.
- **Auktionshaus und Orders:** bereits verkaufte oder abgebrochene Einträge tauchen nach dem Neuladen nicht mehr in der Liste auf
  (die sortierte Liste wird bis zu 5 Minuten zwischengespeichert, dort konnten sie noch stehen).
- **Server-Name ändern:** In `/opsettings` (oben) lässt sich der Titel der Anzeige rechts am Bildschirm und die Unterzeile
  ändern (Klick, dann den Text in den Chat tippen, Farben mit `&`). Standard: "Best Server Economy" / "unser Server".
- Preise, Befehle und Spielregeln sind unverändert.

## Bauen (ohne etwas zu installieren)
1. Neues GitHub-Repository anlegen (dein eigenes) und ALLE Dateien aus diesem ZIP hochladen
   (inklusive des Ordners `.github`).
2. Auf GitHub: **Actions** -> "Mod bauen" laeuft automatisch. Wenn es gruen ist, unter
   **Artifacts** die Datei `donutmod` herunterladen. Darin liegt die fertige `.jar`
   (nimm die ohne `-sources`).
3. Die `.jar` in den `mods`-Ordner legen (zusammen mit Fabric API).
4. Rot? Den Fehlertext aus dem Actions-Log kopieren und mir schicken.

Lokal geht es auch: Java 21 + Gradle 9.2, dann `gradle build`; die jar liegt in `build/libs`.

## Neue Befehle
| Befehl | Wer | Was |
|---|---|---|
| `/bot on` / `/bot off` | OP | Bot-Markt an/aus. Aus = alle Bot-Angebote und Bot-Orders sofort weg. |
| `/bot create order <item> <preis> <anzahl>` | OP | Feste Bot-Order (Preis pro Stück, Anzahl Items). |
| `/bot create ah <item> <preis>` | OP | Festes Bot-Angebot im AH. |
| `/bot` | OP | Status. |
| `/settings` | alle | Nachtsicht, Monster-Spawns verhindern. |
| `/opsettings` | OP | Bots, Fake-Basen, Bot-Mengen (AH/Orders), Sell-Multi, Preis-Schwelle, Preisliste, Shop, Reset. |
| `/fakebase on/off` | OP | Neue Fake-Basen an/aus. |
| `/fakebase spawn farm/stash/bigstash` | OP | Baut eine Basis unter dir (Koordinaten kommen im Chat). |
| `/shop` | alle | Shop zum Kaufen: Item anklicken, Menge mit +1/+16/+32/+64 (passend zur Stackgröße), Kaufen. Nur ansehen und kaufen. |
| `/shop create` | OP | Shop einrichten: Kategorien, Items (auch verzaubert) und Preise. Der Shop-Preis wirkt auf Grundpreis, AH und Orders. |
| `/sellmulti` | alle | Zeigt deinen Verkaufs-Multiplikator. OP: `/sellmulti global <w>`, `/sellmulti set <Spieler> <w>`. |
| `/qb` oder `/quickbuy` | alle | Items mit Verzauberungen einspeichern (`/qb add netherite helm prot 4 unbreaking 3 mending` oder Item in der Hand) und direkt im AH kaufen. Gibt es keins: "nicht verfügbar". |
| `/bk` oder `/buykit` | alle | Kits (Rüstung, Offhand, Inventar) im AH zusammenkaufen. 4 Standard-Kits (Crystal Diamant/Netherit, Elytra + Mace, Speer + Mace). `/bk save <Name>` speichert dein Inventar als Kit, `/bk new <Name>` legt ein leeres Kit an, das du im Menü per Klick füllst; im Menü lassen sich Kits bearbeiten (auch Mod-Items). Kauf-Arten: Auffüllen / Rüstung + Auffüllen + Tools / Alles ersetzen. |
| `/killmoney on/off/<Prozent>` | OP | Kill-Geld: Killer bekommt X % vom Geld des Opfers (Standard aus, 10 %). Auch in `/opsettings`. |
| `/so`, `/sello`, `/sellorder` | alle | Sell Orders: Items mit Preis pro Stück einlegen (`/so add <Preis>` nimmt das Item aus der Hand), jederzeit nachlegen, Menge wählen und kaufen (14 Stück zu 10k = 140k). Eigene Items verwaltest du unter "Meine Sell Order". |
| `/worth` | alle | Menü mit dem Wert aller Items (Suche, Sortierung). `/worth <Name>` sucht gleich, `/worth hand` zeigt das Item in der Hand im Chat. |
| `/baltop` | alle | Top 10 Kontostände. |
| `/stats` / `/stats <Spieler>` | alle | Tode, Kills, Geld, gebaute und abgebaute Blöcke, Spielzeit. |
| `/rtp nether` / `/rtp end` / `/rtp overworld` | alle | Zufalls-Teleport in die jeweilige Dimension. |

## Was sich geändert hat
- Preise bewegen sich erst, wenn von einem Item mehr als 100.000 Stück gehandelt wurden
  (danach nur leicht, höchstens ±15 %, und es pendelt sich wieder ein). Schwelle in `/opsettings` einstellbar.
- Spawner: kein Lager-Limit mehr; Menü wie das Order-Lager (Item anklicken -> Seiten mit Stacks, Seite/Alles droppen, Inventar füllen, verkaufen).
- Alle Einstellungen, Preis-Änderungen, Shop und Sell-Multi gelten pro Welt. Neue Welt = Grundwerte.
  In `/opsettings` gibt es zusätzlich "Alles auf Grundwerte".

## Preise sehen (für alle Spieler)
- Auf dem Server sehen alle beim Halten eines Items Sell- und AH-Preis über der Hotbar (Aktionsleiste).
  Jeder kann das in `/settings` ausschalten. Der Owner schaltet in `/opsettings` ein, ob der AH-Preis mit angezeigt wird (gilt auch für `/worth`).
- Tooltips beim Drüberfahren im Inventar gibt es nur mit der Mod auf dem eigenen Client (Einzelspieler/LAN).

## Preise, Orders und AH hängen zusammen
- Setzt der Owner im Shop oder in der Preisliste einen Preis, ziehen Grundpreis, Bot-Orders, Bot-Angebote im AH und Shop-Preise nach.
- Eine offene Spieler-Order (z.B. Brot für 20k pro Stück) ist eine Preisuntergrenze: Bot-Angebote darunter werden angehoben und der AH-Marktpreis des Items steigt (höchstens auf das 5-Fache, `floorCap` in `donutmod-settings.json`). `/sell` zahlt dadurch nicht mehr.
